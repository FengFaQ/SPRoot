package com.sproot.manager.ui.components

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.sproot.manager.core.AppLog
import com.sproot.manager.core.Reboot
import com.sproot.manager.core.SecretStore
import com.sproot.manager.ui.component.miuix.GlassMenuButton
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close2
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

/**
 * 顶栏重启菜单 —— 版式照抄 KernelSU
 * `ui/component/rebootlistpopup/RebootListPopupMiuix.kt`：`Close2` 玻璃按钮 + 锚定弹层，
 * 每项一个 [GlassPopupItem]。
 *
 * 与 KSU 的三处差异，都是后端能力决定的，不是省事：
 *  1. **没有「软重启」**：KSU 的 `soft_reboot` 走 `ksud soft-reboot`（Waitsys 守护进程 +
 *     `resetprop` 等 `sys.boot_completed` 回 0 + 重跑阶段脚本），SPRoot 无等价物。
 *     把它降级成普通重启会变成假入口，用户会以为变更以软重启方式生效 —— 所以整项不出现。
 *  2. **「用户空间重启」按 `PowerManager.isRebootingUserspaceSupported` 决定是否出现**，
 *     与 KSU 完全一致（系统不支持时出现了也只会失败）。
 *  3. **每一项都先过确认框**：KSU 只在越狱模式对普通重启确认；SPRoot 没有越狱/晚加载模式，
 *     但重启是会中断一切正在进行的模块安装动作的破坏性操作，所以一律二次确认。
 *
 * 执行通道见 [Reboot]：`ApdClient.rootExec` 直接 exec `/system/bin/svc`（argv 数组，不经 shell）。
 */
@Composable
fun RebootMenuButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // 选项表只算一次：userspace 支持性在一次会话内不会变，重建菜单没必要重新问系统
    val options = remember(context) { Reboot.options(context) }

    var pending by remember { mutableStateOf<Reboot.Option?>(null) }
    var busy by remember { mutableStateOf(false) }

    GlassMenuButton(
        icon = MiuixIcons.Symbol.Close2.toImageVector(),
        contentDescription = "重启",
        modifier = modifier,
        tint = colorScheme.onBackground,
    ) { dismiss ->
        options.forEach { option ->
            GlassPopupItem(
                text = option.label,
                onClick = {
                    dismiss()
                    pending = option
                },
            )
        }
    }

    val target = pending
    ConfirmDialog(
        show = target != null,
        title = target?.label ?: "重启",
        message = target?.let { warningFor(it) },
        confirmText = "重启",
        onConfirm = {
            val option = target
            pending = null
            if (option != null && !busy) {
                busy = true
                Thread({
                    val key = runCatching { SecretStore.get(context).getOrCreateRootKey() }.getOrNull()
                    val outcome = if (key == null) {
                        Reboot.Outcome(
                            ok = false,
                            message = "Root 密钥不可用：请到「设置 → Root 密钥」重新生成",
                            attempts = emptyList(),
                        )
                    } else {
                        runCatching { Reboot.reboot(context, key, option.reason) }.getOrElse { e ->
                            AppLog.error("Reboot", "重启 ${option.label} 异常", e)
                            Reboot.Outcome(
                                ok = false,
                                message = "重启异常：${e.javaClass.simpleName}: ${e.message}",
                                attempts = emptyList(),
                            )
                        }
                    }
                    busy = false
                    if (!outcome.ok) {
                        // Toast 必须在有 Looper 的线程上构造（2026-11-11 真机崩溃
                        // crash-20261111-065108-576.txt：Can't toast on a thread that has
                        // not called Looper.prepare()）。文案先在后台拼好，再 post 到主线程。
                        val message = outcome.message
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }, "reboot").start()
            }
        },
        onDismiss = { pending = null },
    )
}

/** 每个选项的确认文案：写清"会发生什么"，不含糊。 */
private fun warningFor(option: Reboot.Option): String = when (option.reason) {
    "" -> "设备将立即重启。未完成的模块安装/更新会被中断，已开始写入的文件由 apd 自行清理。"
    "userspace" -> "仅重启用户空间（system_server 与应用全部重启，内核不重载）。模块变更通常需要这样生效，比整机重启快。"
    "recovery" -> "设备将重启进入 Recovery 模式。退出需手动操作，期间无法使用本应用。"
    "bootloader" -> "设备将重启进入 Bootloader（fastboot）模式。退出需手动操作或连接电脑。"
    "download" -> "设备将重启进入 Download 模式（三星/部分机型专用）。不支持该模式的机型可能停在黑屏。"
    "edl" -> "设备将重启进入 EDL（紧急下载）模式，通常需要高通工具才能退出。除非你明确知道在做什么，不要继续。"
    else -> "设备将立即重启。"
}
