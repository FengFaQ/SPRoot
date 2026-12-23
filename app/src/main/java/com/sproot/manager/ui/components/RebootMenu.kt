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

@Composable
fun RebootMenuButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val appContext = context.applicationContext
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
                    val key = runCatching { SecretStore.get(appContext).getOrCreateRootKey() }.getOrNull()
                    val outcome = if (key == null) {
                        Reboot.Outcome(
                            ok = false,
                            message = "管理器自动认证初始化失败：请重新打开管理器后重试",
                            attempts = emptyList(),
                        )
                    } else {
                        runCatching { Reboot.reboot(appContext, key, option.reason) }.getOrElse { e ->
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
                        val message = outcome.message
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            com.sproot.manager.ui.util.showToast(appContext, message)
                        }
                    }
                }, "reboot").start()
            }
        },
        onDismiss = { pending = null },
    )
}

private fun warningFor(option: Reboot.Option): String = when (option.reason) {
    "" -> "设备将立即重启。未完成的模块安装/更新会被中断，已开始写入的文件由 apd 自行清理。"
    "userspace" -> "仅重启用户空间（system_server 与应用全部重启，内核不重载）。模块变更通常需要这样生效，比整机重启快。"
    "recovery" -> "设备将重启进入 Recovery 模式。退出需手动操作，期间无法使用本应用。"
    "bootloader" -> "设备将重启进入 Bootloader（fastboot）模式。退出需手动操作或连接电脑。"
    "download" -> "设备将重启进入 Download 模式（三星/部分机型专用）。不支持该模式的机型可能停在黑屏。"
    "edl" -> "设备将重启进入 EDL（紧急下载）模式，通常需要高通工具才能退出。除非你明确知道在做什么，不要继续。"
    else -> "设备将立即重启。"
}
