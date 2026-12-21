package com.sproot.manager.ui.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sproot.manager.core.AppLog
import com.sproot.manager.core.AuthRepository
import com.sproot.manager.core.PendingAuthRequest
import com.sproot.manager.core.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * KernelSU 风格 Root 授权询问 —— SPRoot 的全局前台提示。
 *
 * 数据路径：第三方应用连接 daemon 授权 socket → `ask` 状态在 root-only 卷生成
 * `<id>.json` → 本组件仅在 Activity `RESUMED` 时每秒 `apd auth pending --json` →
 * 用户点允许/拒绝 → `apd auth respond` 原子写 `<id>.decision` → daemon 放行或拒绝。
 *
 * 安全约束：
 *  - 只有前台可见时才轮询，退到后台立刻停止；无人应答由 daemon 60 秒超时拒绝；
 *  - 返回/点外部等同「拒绝本次」，绝不默认允许；
 *  - 「记住选择」才把持久授权态写成 allow/deny，否则只影响这一条请求。
 */
@Composable
fun RootRequestPrompt() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var key by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<List<PendingAuthRequest>>(emptyList()) }
    var rememberChoice by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var lastPollError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (key == null) {
                key = withContext(Dispatchers.IO) {
                    runCatching { SecretStore.get(context).getOrCreateRootKey() }.getOrNull()
                }
            }
            while (key != null) {
                val loadedKey = key ?: break
                val result = withContext(Dispatchers.IO) {
                    runCatching { AuthRepository.pending(context, loadedKey) }.getOrElse {
                        AuthRepository.PendingResult(
                            ok = false,
                            message = "读取待确认请求异常：${it.javaClass.simpleName}: ${it.message}",
                        )
                    }
                }
                if (result.ok) {
                    pending = result.requests
                    lastPollError = null
                } else if (lastPollError != result.message) {
                    lastPollError = result.message
                    AppLog.warn("RootPrompt", "轮询待确认 Root 请求失败：${result.message}")
                }
                delay(1000)
            }
        }
    }

    val current = pending.firstOrNull()
    LaunchedEffect(current?.id) {
        rememberChoice = false
        busy = false
        error = null
    }

    val answer: (Boolean) -> Unit = answer@{ allow ->
        val request = current ?: return@answer
        if (busy) return@answer
        val loadedKey = key
        if (loadedKey.isNullOrBlank()) {
            error = "Root 密钥不可用，无法回答该请求"
            return@answer
        }
        busy = true
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                AuthRepository.respond(context, loadedKey, request.id, allow, rememberChoice)
            }
            busy = false
            if (result.ok) {
                pending = pending.filterNot { it.id == request.id }
            } else {
                error = result.message
            }
        }
    }

    val label = remember(current) { current?.let { requestLabel(context, it) }.orEmpty() }

    WindowDialog(
        show = current != null,
        title = "Root 请求",
        onDismissRequest = { if (!busy) answer(false) },
        content = {
            val request = current
            if (request != null) {
                Column {
                    Text(
                        text = "应用「$label」请求以 root 身份执行命令：",
                        style = MiuixTheme.textStyles.main,
                    )
                    Text(
                        text = request.command.ifBlank { "（空命令）" },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colorScheme.surfaceContainer)
                            .padding(12.dp),
                    )
                    Text(
                        text = "UID ${request.uid} · 60 秒内未应答将自动拒绝 · 编号 ${request.id.take(16)}",
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    error?.let { message ->
                        Text(
                            text = message,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    SwitchPreference(
                        title = "记住选择",
                        summary = "下次不再询问，写入该应用的持久授权状态",
                        checked = rememberChoice,
                        onCheckedChange = { if (!busy) rememberChoice = it },
                        enabled = !busy,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            text = if (rememberChoice) "记住并拒绝" else "拒绝",
                            onClick = { answer(false) },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(20.dp))
                        TextButton(
                            text = if (rememberChoice) "记住并允许" else "允许",
                            onClick = { answer(true) },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
            }
        },
    )
}

/** 应用名优先用 PackageManager 解析；包不在时退回包名或 uid，不显示空白。 */
private fun requestLabel(context: Context, request: PendingAuthRequest): String {
    val pm = context.packageManager
    val pkg = request.packageName?.takeIf { it.isNotBlank() }
        ?: runCatching { pm.getPackagesForUid(request.uid)?.firstOrNull() }.getOrNull()
    if (pkg.isNullOrBlank()) return "uid ${request.uid}"
    return runCatching {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
}
