package com.sproot.manager.core

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object InstallState {

    private const val TAG = "InstallState"
    private const val PREFS = "sproot_install_state"

    enum class Status(val label: String, val hint: String) {
        UNPATCHED("未修补", "还没有可刷入的产物，请到「修补」页选择 boot.img 开始"),
        PATCHING("修补中", "修补进行中，请保持 App 在前台"),
        PATCHED_PENDING_FLASH("已修补 · 待刷入", "产物已导出，尚未刷入设备"),
        FLASHED_PENDING_REBOOT("已刷入 · 待重启", "镜像已刷入，重启后生效"),
        ACTIVE("已激活", "设备已运行修补后的内核"),
        EXPORT_FAILED("导出失败", "产物已生成并保留在应用目录；请授权存储或清理空间后重新修补导出"),
        ERROR("错误", "上次修补失败，详情见修补页（错误常驻可复读）"),
    }

    data class Artifact(
        val label: String,
        val displayPath: String,
        val sha256: String,
        val bytes: Long,
    )

    data class Snapshot(
        val status: Status = Status.UNPATCHED,
        val artifactDisplayPath: String? = null,
        val artifactSha256: String? = null,
        val artifactBytes: Long = 0L,
        val kernelEqualLength: Boolean? = null,
        val updatedAt: Long = 0L,
        val note: String? = null,
        val artifacts: List<Artifact> = emptyList(),
        val keyFingerprint: String? = null,
    ) {
        val updatedAtText: String
            get() = if (updatedAt <= 0L) "—" else
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(updatedAt))
    }

    fun load(context: Context): Snapshot {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val status = runCatching {
            Status.valueOf(prefs.getString("status", Status.UNPATCHED.name)!!)
        }.getOrDefault(Status.UNPATCHED)
        val equalLengthRaw = prefs.getString("kernel_equal_length", null)
        return Snapshot(
            status = status,
            artifactDisplayPath = prefs.getString("artifact_path", null),
            artifactSha256 = prefs.getString("artifact_sha256", null),
            artifactBytes = prefs.getLong("artifact_bytes", 0L),
            kernelEqualLength = when (equalLengthRaw) {
                null -> null
                "true" -> true
                else -> false
            },
            updatedAt = prefs.getLong("updated_at", 0L),
            note = prefs.getString("note", null),
            artifacts = prefs.getString("artifacts", null)?.lineSequence()
                ?.mapNotNull { line ->
                    val p = line.split('\t')
                    if (p.size >= 4) {
                        Artifact(
                            label = p[0],
                            displayPath = p[1],
                            sha256 = p[2],
                            bytes = p[3].toLongOrNull() ?: 0L,
                        )
                    } else null
                }?.toList().orEmpty(),
            keyFingerprint = prefs.getString("key_fingerprint", null),
        )
    }

    fun save(context: Context, snapshot: Snapshot) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("status", snapshot.status.name)
            .putString("artifact_path", snapshot.artifactDisplayPath)
            .putString("artifact_sha256", snapshot.artifactSha256)
            .putLong("artifact_bytes", snapshot.artifactBytes)
            .putString("kernel_equal_length", snapshot.kernelEqualLength?.toString())
            .putLong("updated_at", snapshot.updatedAt)
            .putString("note", snapshot.note)
            .putString(
                "artifacts",
                snapshot.artifacts.joinToString("\n") { "${it.label}\t${it.displayPath}\t${it.sha256}\t${it.bytes}" },
            )
            .putString("key_fingerprint", snapshot.keyFingerprint)
            .apply()
        AppLog.info(TAG, "状态 → ${snapshot.status.label}（${snapshot.note ?: "无备注"}）")
    }

    @Synchronized
    fun markPatching(context: Context, keyFingerprint: String? = null) {
        val fp = keyFingerprint ?: load(context).keyFingerprint
        save(
            context,
            load(context).copy(
                status = Status.PATCHING,
                updatedAt = System.currentTimeMillis(),
                note = "修补开始",
                keyFingerprint = fp,
            ),
        )
    }

    @Synchronized
    fun markPatchedPendingFlash(
        context: Context,
        artifactDisplayPath: String,
        artifactSha256: String,
        artifactBytes: Long,
        kernelEqualLength: Boolean,
        audit: String? = null,
        artifacts: List<Artifact> = emptyList(),
        keyFingerprint: String? = null,
    ) {
        val note = buildString {
            append("导出成功，等待刷入")
            if (!audit.isNullOrBlank()) append("；").append(audit)
        }.take(400)
        save(
            context,
            load(context).copy(
                status = Status.PATCHED_PENDING_FLASH,
                artifactDisplayPath = artifactDisplayPath,
                artifactSha256 = artifactSha256,
                artifactBytes = artifactBytes,
                kernelEqualLength = kernelEqualLength,
                updatedAt = System.currentTimeMillis(),
                note = note,
                artifacts = artifacts,
                keyFingerprint = keyFingerprint ?: load(context).keyFingerprint,
            ),
        )
    }

    @Synchronized
    fun markActiveDetected(context: Context, evidence: String) {
        val current = load(context)
        if (current.status == Status.PATCHING) {
            AppLog.warn(TAG, "当前处于修补中（PATCHING），忽略并发 ACTIVE 写入")
            return
        }
        if ((current.status == Status.PATCHED_PENDING_FLASH || current.status == Status.FLASHED_PENDING_REBOOT) &&
            current.updatedAt > 0L
        ) {
            val bootAtWallMs = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
            if (current.updatedAt > bootAtWallMs) {
                AppLog.info(TAG, "本次开机内刚导出/写入的镜像尚未刷入重启，保持 ${current.status} 不标记为 ACTIVE")
                return
            }
        }
        save(
            context,
            current.copy(
                status = Status.ACTIVE,
                updatedAt = System.currentTimeMillis(),
                note = evidence.take(200),
            ),
        )
    }

    @Synchronized
    fun markUnpatchedDetected(context: Context, evidence: String) {
        val current = load(context)
        if (current.status == Status.PATCHING) return
        save(
            context,
            current.copy(
                status = Status.UNPATCHED,
                updatedAt = System.currentTimeMillis(),
                note = evidence.take(200),
            ),
        )
    }

    @Synchronized
    fun markExportFailed(context: Context, reason: String) {
        save(
            context,
            load(context).copy(
                status = Status.EXPORT_FAILED,
                updatedAt = System.currentTimeMillis(),
                note = reason.take(200),
            ),
        )
    }

    @Synchronized
    fun reconcileStalePatching(context: Context, staleThresholdMs: Long = 30 * 60 * 1000L): Boolean {
        val snap = load(context)
        if (snap.status != Status.PATCHING || snap.updatedAt <= 0L) return false
        if (System.currentTimeMillis() - snap.updatedAt <= staleThresholdMs) return false
        save(
            context,
            snap.copy(
                status = Status.UNPATCHED,
                updatedAt = System.currentTimeMillis(),
                note = "上次修补中断（进程被杀且超过 30 分钟未更新），已重置；请重新修补",
            ),
        )
        AppLog.warn(TAG, "PATCHING 过期调和：updatedAt=${snap.updatedAt} 超过阈值，已降级 UNPATCHED")
        return true
    }

    @Synchronized
    fun reconcileOrphanedPatching(context: Context, processAlive: Boolean, staleThresholdMs: Long = 2 * 60 * 1000L): Boolean {
        val snap = load(context)
        if (snap.status != Status.PATCHING || snap.updatedAt <= 0L) return false
        val ageMs = System.currentTimeMillis() - snap.updatedAt
        if (processAlive && ageMs <= staleThresholdMs) return false
        save(
            context,
            snap.copy(
                status = Status.ERROR,
                updatedAt = System.currentTimeMillis(),
                note = if (processAlive) "修补状态长时间未更新（超过 2 分钟无进度，可能已中断）" else "上次修补进程已退出，状态已调和",
            ),
        )
        AppLog.warn(TAG, "PATCHING 状态调和：processAlive=$processAlive ageMs=$ageMs → ERROR")
        return true
    }

    @Synchronized
    fun markError(context: Context, reason: String) {
        save(
            context,
            load(context).copy(status = Status.ERROR, updatedAt = System.currentTimeMillis(), note = reason.take(200)),
        )
    }
}
