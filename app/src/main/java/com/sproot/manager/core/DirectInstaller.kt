package com.sproot.manager.core

import android.content.Context

object DirectInstaller {
    private const val BUSYBOX = "/data/adb/ap/bin/busybox"
    private val installing = java.util.concurrent.atomic.AtomicBoolean(false)
    data class Outcome(val ok: Boolean, val message: String)

    fun hasRoot(context: Context, superKey: String): Boolean = runCatching {
        val r = ApdClient.rootExec(
            context = context,
            superKey = superKey,
            command = listOf("/system/bin/id", "-u"),
            timeoutSec = 10,
        )
        r.ok && r.stdout.trim() == "0"
    }.getOrDefault(false)

    fun install(context: Context, superKey: String, imagePath: String): Outcome {
        if (!installing.compareAndSet(false, true)) {
            return Outcome(false, "已有直接安装正在进行，请等待当前写入完成")
        }
        try {
            return installLocked(context, superKey, imagePath)
        } finally {
            installing.set(false)
        }
    }

    private fun installLocked(context: Context, superKey: String, imagePath: String): Outcome {
        val image = java.io.File(imagePath)
        if (!image.isFile || image.length() <= 0L) return Outcome(false, "修补产物不存在，无法直接安装")
        if (!hasRoot(context, superKey)) return Outcome(false, "未获得 root，无法直接安装")
        val slot = ApdClient.rootExec(
            context, superKey, listOf("/system/bin/getprop", "ro.boot.slot_suffix"), timeoutSec = 10,
        ).stdout.trim()
        val candidates = buildList {
            if (slot == "_a" || slot == "_b") {
                add("/dev/block/by-name/boot$slot")
                add("/dev/block/bootdevice/by-name/boot$slot")
            } else {
                add("/dev/block/by-name/boot")
                add("/dev/block/bootdevice/by-name/boot")
            }
        }
        val target = candidates.firstOrNull { path ->
            val probe = ApdClient.rootExec(
                context = context,
                superKey = superKey,
                command = listOf(BUSYBOX, "test", "-e", path),
                timeoutSec = 10,
            )
            probe.ok
        } ?: return Outcome(false, "找不到当前 boot 分区（该设备可能使用非标准分区布局）")
        val sizeProbe = ApdClient.rootExec(
            context, superKey, listOf(BUSYBOX, "blockdev", "--getsize64", target), timeoutSec = 10,
        )
        val partBytes = sizeProbe.stdout.trim().toLongOrNull()
            ?: return Outcome(false, "无法读取 $target 分区大小，已拒绝写入")
        val originalLen = image.length()
        val snapshot = java.io.File(context.cacheDir, "direct-install-${java.util.UUID.randomUUID()}.img")
        try {
            java.io.FileOutputStream(snapshot).use { out ->
                image.inputStream().use { input -> input.copyTo(out) }
                out.flush()
                out.fd.sync()
            }
            val bytes = snapshot.length()
            if (bytes <= 0L || bytes != originalLen) {
                return Outcome(false, "产物在读取期间发生变化（原 ${originalLen} B，快照 ${bytes} B），已取消写入")
            }
            if (bytes > partBytes) return Outcome(false, "产物 $bytes B 超过分区 $target 容量 $partBytes B")
            val expectedSha = PatchPipeline.sha256(snapshot)
            val result = ApdClient.rootExec(
                context = context,
                superKey = superKey,
                command = listOf(BUSYBOX, "dd", "if=${snapshot.absolutePath}", "of=$target", "bs=1048576", "conv=fsync"),
                timeoutSec = 180,
            )
            if (!result.ok) {
                return Outcome(
                    false,
                    "写入 $target 失败：${result.describe()} ${result.stderr.take(200)}。boot 分区可能已被部分写入，" +
                        "请立即重试，或用 fastboot 刷回原厂 boot 镜像后再重启",
                )
            }
            // 不可预测的临时名，避免 /data/local/tmp 下被预先放置同名文件/符号链接导致 root dd 覆盖任意文件。
            val verifyFile = "/data/local/tmp/sproot-verify-${java.util.UUID.randomUUID()}.bin"
            val blocks = (bytes + 4095) / 4096
            val copy = ApdClient.rootExec(
                context, superKey, listOf(BUSYBOX, "dd", "if=$target", "of=$verifyFile", "bs=4096", "count=$blocks"), timeoutSec = 120,
            )
            val trunc = if (copy.ok) {
                ApdClient.rootExec(context, superKey, listOf(BUSYBOX, "truncate", "-s", bytes.toString(), verifyFile), timeoutSec = 30)
            } else copy
            val hash = if (trunc.ok) {
                ApdClient.rootExec(context, superKey, listOf(BUSYBOX, "sha256sum", verifyFile), timeoutSec = 120)
            } else trunc
            ApdClient.rootExec(context, superKey, listOf(BUSYBOX, "rm", "-f", verifyFile), timeoutSec = 30)
            if (hash.ok) {
                val actual = hash.stdout.trim().substringBefore(' ')
                if (!actual.equals(expectedSha, ignoreCase = true)) {
                    AppLog.error("DirectInstall", "回读校验不一致：expected=$expectedSha actual=$actual")
                    return Outcome(false, "写入后回读校验不一致：$target 的内容与产物不符，boot 分区可能已损坏，请立即重新写入或用 fastboot 刷回原厂镜像")
                }
            } else {
                AppLog.warn("DirectInstall", "回读校验未能执行：${hash.describe()}")
                return Outcome(false, "已尝试写入 $target，但回读校验未能执行（${hash.describe()}），无法确认写入完整；请勿直接重启，先核对或用 fastboot 重刷")
            }
            InstallState.save(
                context,
                InstallState.load(context).copy(
                    status = InstallState.Status.FLASHED_PENDING_REBOOT,
                    note = "已直接写入 $target，重启后生效",
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            AppLog.info("DirectInstall", "已写入 $target（$bytes B）回读校验通过")
            return Outcome(true, "已写入 $target 并回读校验一致，重启后生效")
        } finally {
            if (snapshot.exists()) snapshot.delete()
        }
    }
}
