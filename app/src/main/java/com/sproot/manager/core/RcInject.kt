package com.sproot.manager.core

import android.content.Context
import java.io.File

object RcInject {

    private const val TAG = "RcInject"
    private const val RCFILE = "init.sproot.rc"
    private const val IMPORT_LINE = "import /init.sproot.rc"

    data class Result(
        val injected: Boolean,
        val target: String,
        val reason: String,
        val idempotentHit: Boolean,
        val source: String,
    )

    const val TEMPLATE_ASSET = "init.sproot.rc"
    const val TEMPLATE_SOURCE = "apd/assets/init.sproot.rc"

    fun readTemplate(context: Context): Pair<String, String> {
        val fromAsset = runCatching {
            context.assets.open(TEMPLATE_ASSET).bufferedReader().use { it.readText() }
        }.getOrNull()
        if (fromAsset.isNullOrBlank()) {
            AppLog.error(TAG, "APK 内缺少 assets/$TEMPLATE_ASSET（CI 应从 $TEMPLATE_SOURCE 复制），自启将降级为内置最小模板")
            return fallbackTemplate() to "builtin-fallback（assets/$TEMPLATE_ASSET 缺失）"
        }
        val missing = when {
            !fromAsset.contains("service sproot-apd") -> "service sproot-apd"
            !fromAsset.contains("sys.boot_completed") -> "property:sys.boot_completed"
            !fromAsset.contains("oneshot") -> "oneshot"
            !fromAsset.contains("disabled") -> "disabled"
            else -> null
        }
        if (missing != null) {
            AppLog.error(TAG, "rc 模板缺少关键声明确认失败：$missing（仍按原文注入，请核对模板）")
        }
        return fromAsset to TEMPLATE_SOURCE
    }

    private fun fallbackTemplate(): String = """
        # SPRoot AP daemon — builtin fallback（权威模板缺失，需修 CI 打包）
        on post-fs-data
            mkdir /data/adb/sproot 0700 root root
        service sproot-apd /data/adb/apd --superkey-file /data/adb/sproot/key daemon
            class late_start
            user root
            group root
            oneshot
            disabled
            override
        on property:sys.boot_completed=1
            start sproot-apd
    """.trimIndent() + "\n"

    fun inject(
        context: Context,
        workDir: File,
        ramdisk: File?,
        target: String,
    ): Result {
        if (ramdisk == null || !ramdisk.isFile || ramdisk.length() == 0L) {
            AppLog.warn(TAG, "无可注入 ramdisk（target=$target）→ 跳过自启注入，不视为失败")
            return Result(false, target, "no_ramdisk", false, TEMPLATE_SOURCE)
        }
        val (templateContent, templateSource) = readTemplate(context)

        val backup = File(workDir, "ramdisk.cpio.orig")
        if (!backup.isFile) {
            ramdisk.copyTo(backup, overwrite = true)
            AppLog.info(TAG, "ramdisk 回滚备份：${backup.name}（${ramdisk.length()} B）")
        }

        val rcLocal = File(workDir, RCFILE)
        rcLocal.writeText(templateContent)
        AppLog.info(TAG, "rc 模板来源=$templateSource，字节数=${templateContent.toByteArray().size}")

        val exists = MagiskBoot.exec(
            context,
            listOf("cpio", ramdisk.name, "exists init.rc"),
            workDir,
            timeoutMs = 60_000,
        ) { AppLog.debug("cpio", it) }
        val hasInitRc = exists.exitCode == 0

        if (!hasInitRc) {
            AppLog.warn(TAG, "ramdisk 无 init.rc（target=$target）→ 跳过，不视为失败")
            return Result(false, target, "no_init_rc", false, templateSource)
        }

        val extract = MagiskBoot.exec(
            context,
            listOf("cpio", ramdisk.name, "extract init.rc init.rc"),
            workDir,
            timeoutMs = 60_000,
        ) { AppLog.debug("cpio", it) }
        val initRc = File(workDir, "init.rc")
        if (extract.exitCode != 0 || !initRc.isFile) {
            AppLog.error(TAG, "extract init.rc 失败 exit=${extract.exitCode}（保留原 ramdisk，不自启）")
            return Result(false, target, "extract_failed", false, templateSource)
        }

        val text = initRc.readText()
        val alreadyImported = text.lineSequence().any { it.trim() == IMPORT_LINE }
        if (!alreadyImported) {
            val newText = if (text.endsWith("\n")) text + IMPORT_LINE + "\n" else text + "\n" + IMPORT_LINE + "\n"
            initRc.writeText(newText)
            AppLog.info(TAG, "init.rc 追加 \"$IMPORT_LINE\"")
        } else {
            AppLog.info(TAG, "init.rc 已含 \"$IMPORT_LINE\"（幂等，不重复追加）")
        }

        val addInit = MagiskBoot.exec(
            context,
            listOf("cpio", ramdisk.name, "add 0750 init.rc init.rc"),
            workDir,
            timeoutMs = 60_000,
        ) { AppLog.debug("cpio", it) }
        if (addInit.exitCode != 0) {
            AppLog.error(TAG, "add init.rc 失败 exit=${addInit.exitCode}")
            return Result(false, target, "add_init_rc_failed", false, templateSource)
        }
        val addRc = MagiskBoot.exec(
            context,
            listOf("cpio", ramdisk.name, "add 0644 $RCFILE $RCFILE"),
            workDir,
            timeoutMs = 60_000,
        ) { AppLog.debug("cpio", it) }
        if (addRc.exitCode != 0) {
            AppLog.error(TAG, "add $RCFILE 失败 exit=${addRc.exitCode}")
            return Result(false, target, "add_rc_failed", false, templateSource)
        }

        val verify = MagiskBoot.exec(
            context,
            listOf("cpio", ramdisk.name, "exists $RCFILE"),
            workDir,
            timeoutMs = 60_000,
        ) { AppLog.debug("cpio", it) }
        val ok = verify.exitCode == 0
        AppLog.info(TAG, "自启注入 target=$target ok=$ok idempotent=$alreadyImported")
        return Result(ok, target, if (ok) "injected" else "verify_failed", alreadyImported, templateSource)
    }

    data class VerifyResult(val ok: Boolean, val detail: String)

    fun verifyProduct(context: Context, image: File, workDir: File): VerifyResult {
        val dir = File(workDir, "verify_rc").apply { mkdirs() }
        image.copyTo(File(dir, image.name), overwrite = true)
        val unpack = MagiskBoot.exec(context, listOf("unpack", image.name), dir, 180_000) { line ->
            AppLog.debug("cpio", line)
        }
        if (unpack.timedOut || unpack.exitCode != 0) {
            return VerifyResult(false, "产物 unpack 失败（magiskboot exit=${unpack.exitCode}）")
        }
        val ramdisk = File(dir, "ramdisk.cpio")
        if (!ramdisk.isFile || ramdisk.length() == 0L) {
            return VerifyResult(false, "产物里没有 ramdisk.cpio（rc 注入无从生效）")
        }
        val exists = MagiskBoot.exec(
            context,
            listOf("cpio", ramdisk.name, "exists $RCFILE"),
            dir,
            timeoutMs = 60_000,
        ) { AppLog.debug("cpio", it) }
        if (exists.exitCode != 0) {
            return VerifyResult(false, "产物 ramdisk 里不存在 $RCFILE（注入未进最终镜像）")
        }
        val extract = MagiskBoot.exec(
            context,
            listOf("cpio", ramdisk.name, "extract init.rc init.rc.verify"),
            dir,
            timeoutMs = 60_000,
        ) { AppLog.debug("cpio", it) }
        if (extract.exitCode != 0) {
            return VerifyResult(false, "无法从产物 ramdisk 取出 init.rc（exit=${extract.exitCode}）")
        }
        val initRc = File(dir, "init.rc.verify")
        if (!initRc.isFile) {
            return VerifyResult(false, "产物 ramdisk 的 init.rc 未落地到校验目录")
        }
        val hasImport = initRc.readText().lineSequence().any { it.trim() == IMPORT_LINE }
        return if (hasImport) {
            VerifyResult(true, "$RCFILE 与 $IMPORT_LINE 均在最终产物 ramdisk 中")
        } else {
            VerifyResult(false, "产物 init.rc 缺少 $IMPORT_LINE（import 未生效）")
        }
    }

    fun rollback(workDir: File, ramdisk: File): Boolean {
        val backup = File(workDir, "ramdisk.cpio.orig")
        if (!backup.isFile) {
            AppLog.warn(TAG, "无 ramdisk 备份，无法回滚")
            return false
        }
        backup.copyTo(ramdisk, overwrite = true)
        AppLog.warn(TAG, "已回滚 ramdisk 到注入前状态（rc_injected=false, reason=avb_length_conflict）")
        return true
    }
}
