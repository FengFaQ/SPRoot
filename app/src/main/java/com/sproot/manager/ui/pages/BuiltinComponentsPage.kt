package com.sproot.manager.ui.pages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproot.manager.core.ApdClient
import com.sproot.manager.core.AppLog
import com.sproot.manager.core.BuiltinComponents
import com.sproot.manager.core.Capabilities
import com.sproot.manager.core.ModuleInfo
import com.sproot.manager.core.ModuleRepository
import com.sproot.manager.core.SecretStore
import com.sproot.manager.ui.component.bottombar.miuixPageHorizontalInsets
import com.sproot.manager.ui.component.bottombar.miuixPageTopBarInsets
import com.sproot.manager.ui.theme.LocalEnableBlur
import com.sproot.manager.ui.util.overScrollTopAppBar
import com.sproot.manager.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

@Composable
fun BuiltinComponentsPager(onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    var key by remember { mutableStateOf<String?>(null) }
    var modules by remember { mutableStateOf<Map<String, ModuleInfo>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun reload() {
        loading = true
        Thread {
            val k = key ?: runCatching { SecretStore.get(appContext).getOrCreateRootKey() }.getOrNull().also { key = it }
            val r = if (k != null) ModuleRepository.list(appContext, k) else null
            if (r?.ok == true) {
                modules = r.modules.associateBy { it.id }
            } else {
                message = r?.message ?: "读取模块状态失败：自动认证不可用"
            }
            loading = false
        }.start()
    }

    LaunchedEffect(Unit) { reload() }

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = "内置组件",
                expandable = false,
                titleAlpha = { 1f },
                backgroundAlpha = { 1f },
                isContentScrolled = true,
                contentModifier = Modifier.miuixPageTopBarInsets(),
                defaultWindowInsetsPadding = false,
                backdrop = backdrop,
                progressiveBlur = true,
                navigationIcon = {
                    GlassIconButton(onClick = onBack) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                            contentDescription = "返回设置",
                            modifier = Modifier.size(28.dp),
                            tint = colorScheme.onSurface,
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        popupHost = {},
        contentWindowInsets = miuixPageHorizontalInsets(),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .overScrollTopAppBar(scrollBehavior)
                    .padding(horizontal = 12.dp),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                item {
                    BuiltinComponents.COMPONENTS.forEach { component ->
                        val installed = modules[component.moduleId]
                        val busy = busyId == component.id
                        Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${component.name} ${component.version}",
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colorScheme.onSurface,
                                            maxLines = 1,
                                        )
                                        Text(
                                            text = if (installed != null) "已安装 · ${installed.version}" else "未安装",
                                            fontSize = 13.sp,
                                            color = if (installed?.enabled == true) colorScheme.primary else colorScheme.onSurfaceVariantSummary,
                                        )
                                    }
                                    Switch(
                                        checked = installed?.enabled == true,
                                        enabled = installed != null && busyId == null && !loading,
                                        onCheckedChange = { enable ->
                                            val k = key ?: return@Switch
                                            if (installed == null || busyId != null) return@Switch
                                            busyId = component.id
                                            modules = modules + (installed.id to installed.copy(enabled = enable))
                                            Thread {
                                                val r = ModuleRepository.setEnabled(appContext, k, installed.id, enable)
                                                message = r.message
                                                busyId = null
                                                if (!r.ok) AppLog.error("Builtin", r.message)
                                                reload()
                                            }.start()
                                        },
                                        modifier = Modifier.padding(start = 12.dp),
                                    )
                                }
                                ComponentDetailRow("模块 ID", component.moduleId, mono = true)
                                ComponentDetailRow("版本", "${component.version}（${component.versionCode}）")
                                ComponentDetailRow("作者/许可", component.license)
                                ComponentDetailRow("包大小", Capabilities.formatBytes(component.size))
                                ComponentDetailRow("SHA-256", component.sha256, mono = true)
                                ComponentDetailRow("来源", component.sourceUrl, mono = true)
                                Text(
                                    text = component.notes,
                                    fontSize = 13.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                                TextButton(
                                    text = when {
                                        busy -> "安装中…"
                                        installed == null -> "安装"
                                        else -> "重新安装 / 更新"
                                    },
                                    enabled = !busy && busyId == null && !loading,
                                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary(),
                                    onClick = {
                                        if (busyId != null) return@TextButton
                                        busyId = component.id
                                        message = "正在安装 ${component.name}…"
                                        Thread {
                                            val k = runCatching { SecretStore.get(appContext).getOrCreateRootKey() }.getOrNull()
                                            val outcome = if (k == null) null else runCatching {
                                                BuiltinComponents.install(appContext, k, component)
                                            }.getOrNull()
                                            message = outcome?.let { (if (it.ok) "成功：" else "失败：") + it.message }
                                                ?: "安装失败：自动认证不可用"
                                            busyId = null
                                            reload()
                                        }.start()
                                    },
                                )
                            }
                        }
                    }
                    message?.let { msg ->
                        Text(
                            text = msg,
                            fontSize = 13.sp,
                            color = colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                        )
                    }
                    if (loading) {
                        Text(
                            text = "正在读取模块状态…",
                            fontSize = 13.sp,
                            color = colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun ComponentDetailRow(label: String, value: String, mono: Boolean = false) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Text(text = label, fontSize = 12.sp, color = colorScheme.onSurfaceVariantSummary)
        Text(
            text = value,
            fontSize = 13.sp,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            color = colorScheme.onSurface,
        )
    }
}
