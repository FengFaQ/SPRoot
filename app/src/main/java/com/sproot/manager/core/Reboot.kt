package com.sproot.manager.core

import android.content.Context
import android.os.PowerManager

object Reboot {
    private const val TAG = "Reboot"

    private const val SVC = "/system/bin/svc"
    private const val REBOOT_BIN = "/system/bin/reboot"
    private const val INPUT_BIN = "/system/bin/input"

    data class Option(val label: String, val reason: String)

    fun supportsUserspace(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        @Suppress("DEPRECATION")
        return pm.isRebootingUserspaceSupported
    }

    fun options(context: Context): List<Option> = buildList {
        add(Option("重启", ""))
        if (supportsUserspace(context)) add(Option("用户空间重启", "userspace"))
        add(Option("重启到 Recovery", "recovery"))
        add(Option("重启到 Bootloader", "bootloader"))
        add(Option("重启到 Download", "download"))
        add(Option("重启到 EDL", "edl"))
    }

    fun commandFor(reason: String): List<String> =
        if (reason.isEmpty()) listOf(SVC, "power", "reboot") else listOf(SVC, "power", "reboot", reason)

    fun fallbackCommandFor(reason: String): List<String> =
        if (reason.isEmpty()) listOf(REBOOT_BIN) else listOf(REBOOT_BIN, reason)

    data class Outcome(
        val ok: Boolean,
        val message: String,
        val attempts: List<String>,
    )

    fun reboot(context: Context, superKey: String, reason: String): Outcome {
        val attempts = mutableListOf<String>()

        if (reason == "recovery") {
            val key = ApdClient.rootExec(
                context = context,
                superKey = superKey,
                command = listOf(INPUT_BIN, "keyevent", "26"),
                timeoutSec = 10,
            )
            attempts += "input keyevent 26 → ${if (key.ok) "ok" else key.describe()}"
            if (!key.ok) AppLog.warn(TAG, "input keyevent 26 失败（不阻断重启）：${key.describe()}")
        }

        val primary = ApdClient.rootExec(
            context = context,
            superKey = superKey,
            command = commandFor(reason),
            timeoutSec = 20,
        )
        attempts += "${commandFor(reason).joinToString(" ")} → ${if (primary.ok) "ok" else primary.describe()}"
        if (primary.ok) return Outcome(ok = true, message = "已发送重启请求", attempts = attempts)

        val fallback = ApdClient.rootExec(
            context = context,
            superKey = superKey,
            command = fallbackCommandFor(reason),
            timeoutSec = 20,
        )
        attempts += "${fallbackCommandFor(reason).joinToString(" ")} → ${if (fallback.ok) "ok" else fallback.describe()}"
        if (fallback.ok) return Outcome(ok = true, message = "已发送重启请求（svc 不可用，已退回 reboot）", attempts = attempts)

        AppLog.error(TAG, "重启失败（reason=${reason.ifEmpty { "normal" }}）：${attempts.joinToString("；")}")
        return Outcome(
            ok = false,
            message = "重启失败：" + fallback.describe() + "（" + fallback.stderr.trim().ifEmpty { "无错误输出" } + "）",
            attempts = attempts,
        )
    }
}
