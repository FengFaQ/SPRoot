package com.sproot.manager.core

import android.content.Context
import android.os.PowerManager

/**
 * 重启能力 —— 照抄 KernelSU `ui/component/rebootlistpopup/RebootListPopup.kt` 的选项表
 * 与 `ui/util/KsuCli.kt::reboot(reason)` 的执行方式，但换成 SPRoot 的执行通道。
 *
 * 为什么不是 apd 子命令：`apd/src/cli.rs` 的 `enum Commands` 里没有 reboot，
 * 整个 apd 目录源码扫 `soft-reboot|powerctl|svc power|/system/bin/reboot` 也是零命中。
 * 重启是 Android 自身的能力（`svc` / `reboot` 需要 `android.permission.REBOOT`，
 * 本 App 不申请该权限），所以只能借 root 通道执行系统二进制 —— 这正是
 * [ApdClient.rootExec] 的用途（argv 数组，不经 shell，不拼字符串）。
 *
 * 刻意**不提供「软重启」**：KSU 的 `soft_reboot` 走 `ksud soft-reboot`，依赖
 * Waitsys 守护进程 + `resetprop` 等待 `sys.boot_completed` 回 0 + 阶段脚本重跑，
 * SPRoot 没有等价物。把它降级成普通重启是「假入口」—— 用户会以为模块变更以
 * 软重启方式生效，实际是整机重启；所以宁可不出现在菜单里。
 */
object Reboot {
    private const val TAG = "Reboot"

    /** Android 自带的重启/输入工具（系统分区，一定存在）。 */
    private const val SVC = "/system/bin/svc"
    private const val REBOOT_BIN = "/system/bin/reboot"
    private const val INPUT_BIN = "/system/bin/input"

    /**
     * 一个重启选项。
     *
     * @param label 菜单文案（与 KSU 的 `reboot_*` 中文串一致）
     * @param reason 传给 `svc power reboot <reason>` 的原因；空串表示普通重启
     */
    data class Option(val label: String, val reason: String)

    /**
     * `userspace` 是否可用 —— 与 KSU 同样用 `PowerManager.isRebootingUserspaceSupported` 判定，
     * 不可用时**不显示**该项（而不是显示了再失败）。
     */
    fun supportsUserspace(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        @Suppress("DEPRECATION")
        return pm.isRebootingUserspaceSupported
    }

    /** 菜单项，顺序与 KSU `getRebootListOption()` 一致。 */
    fun options(context: Context): List<Option> = buildList {
        add(Option("重启", ""))
        if (supportsUserspace(context)) add(Option("用户空间重启", "userspace"))
        add(Option("重启到 Recovery", "recovery"))
        add(Option("重启到 Bootloader", "bootloader"))
        add(Option("重启到 Download", "download"))
        add(Option("重启到 EDL", "edl"))
    }

    /**
     * 主命令 argv。空 reason 时**不能**多传一个空串 —— `svc power reboot ""` 会被
     * `svc` 当成一个空的原因参数传下去，行为随版本而异；KSU 用 shell 时
     * `svc power reboot $reason` 空串会自然塌陷成一个参数都没有。
     */
    fun commandFor(reason: String): List<String> =
        if (reason.isEmpty()) listOf(SVC, "power", "reboot") else listOf(SVC, "power", "reboot", reason)

    /** 兜底命令：`svc` 在某些 ROM 上被裁掉或拒绝时退回 `reboot <reason>`。 */
    fun fallbackCommandFor(reason: String): List<String> =
        if (reason.isEmpty()) listOf(REBOOT_BIN) else listOf(REBOOT_BIN, reason)

    /** 一次重启尝试的结论（重启成功后设备会立刻断电，通常拿不到返回值）。 */
    data class Outcome(
        val ok: Boolean,
        val message: String,
        val attempts: List<String>,
    )

    /**
     * 执行重启。**阻塞**，必须在后台线程调用。
     *
     * @param reason 见 [Option.reason]；必须是 [options] 里出现过的值
     * @return 结论。设备真重启了的话调用方多半来不及读，UI 只把它当"失败了才有内容"的信号。
     */
    fun reboot(context: Context, superKey: String, reason: String): Outcome {
        val attempts = mutableListOf<String>()

        // KSU 对 recovery 会先按一次电源键（KEYCODE_POWER = 26）掩盖「恢复出厂设置」提示文案，
        // 这是 MIUI 的既成行为；这里照抄，但**失败不阻断**（只是文案差异）。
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
