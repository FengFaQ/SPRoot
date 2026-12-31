package com.sproot.manager.ui.pages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sproot.manager.BuildConfig
import com.sproot.manager.core.ApdClient
import com.sproot.manager.core.AppLog
import com.sproot.manager.core.Capabilities
import com.sproot.manager.core.InstallState
import com.sproot.manager.core.PatchEngine
import com.sproot.manager.core.SecretStore
import com.sproot.manager.ui.component.bottombar.LocalRailCenterObstructionStart
import com.sproot.manager.ui.component.bottombar.LocalRailTitleAlpha
import com.sproot.manager.ui.component.bottombar.miuixPageHorizontalInsets
import com.sproot.manager.ui.component.bottombar.miuixPageTopBarInsets
import com.sproot.manager.ui.components.ConfirmDialog
import com.sproot.manager.ui.theme.LocalEnableBlur
import com.sproot.manager.ui.util.copyToClipboard
import com.sproot.manager.ui.util.overScrollTopAppBar
import com.sproot.manager.ui.util.rememberBlurBackdrop
import com.sproot.manager.ui.util.shouldShowSplitPane
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun SettingsPager(
    bottomInnerPadding: Dp = 0.dp,
    isCurrentPage: Boolean = true,
    onOpenAbout: () -> Unit = {},
    onOpenColorPalette: () -> Unit = {},
    onOpenBuiltinComponents: () -> Unit = {},
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    var cleanMsg by remember { mutableStateOf<String?>(null) }
    var patchDirBytes by remember { mutableStateOf(0L) }
    var showUndeployConfirm by remember { mutableStateOf(false) }
    var undeploying by remember { mutableStateOf(false) }
    var undeployResult by remember { mutableStateOf<String?>(null) }
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) return@LaunchedEffect
        Thread {
            patchDirBytes = dirSize(java.io.File(appContext.cacheDir, "patch"))
        }.start()
    }

    ConfirmDialog(
        show = showUndeployConfirm,
        title = "卸载 SPRoot",
        message = "将删除 /data/adb/apd、SPRoot 工作目录与自动认证配置，已安装模块的数据会保留。" +
            "卸载后需要重新修补并刷入才能恢复 SPRoot。确定卸载？",
        confirmText = "卸载",
        onConfirm = {
            showUndeployConfirm = false
            if (undeploying) return@ConfirmDialog
            undeploying = true
            undeployResult = "卸载中…"
            Thread {
                val k = runCatching { SecretStore.get(appContext).getOrCreateRootKey() }.getOrNull()
                if (k == null) {
                    undeployResult = "卸载失败：自动认证不可用"
                    undeploying = false
                    return@Thread
                }
                val r = ApdClient.undeployApd(appContext, k, keepModules = true)
                undeployResult = buildString {
                    append("exit=").append(r.exitCode).append("（").append(r.describe()).append("）")
                    if (r.stdout.isNotBlank()) append("\n").append(r.stdout.trim())
                    if (r.stderr.isNotBlank()) append("\nstderr: ").append(r.stderr.trim())
                }
                if (r.ok) {
                    runCatching { InstallState.save(appContext, InstallState.Snapshot()) }
                    AppLog.warn("Settings", "已卸载 SPRoot（保留模块数据），安装状态已重置")
                }
                else AppLog.error("Settings", "卸载 SPRoot 失败：exit=${r.exitCode}")
                undeploying = false
            }.start()
        },
        onDismiss = { showUndeployConfirm = false },
    )

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = "设置",
                expandable = !shouldShowSplitPane(),
                titleAlpha = LocalRailTitleAlpha.current,
                centerObstructionStart = LocalRailCenterObstructionStart.current(),
                contentModifier = Modifier.miuixPageTopBarInsets(),
                defaultWindowInsetsPadding = false,
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
            )
        },
        popupHost = {},
        contentWindowInsets = miuixPageHorizontalInsets(),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .focusRestorer()
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(horizontal = 12.dp),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                item {
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = "主题",
                            summary = "选择界面风格、强调色与模糊效果",
                            onClick = onOpenColorPalette,
                        )
                        ArrowPreference(
                            title = "内置组件",
                            summary = "NeoZygisk 与 Mountify 的详情、安装与开关",
                            onClick = onOpenBuiltinComponents,
                        )
                    }

                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = "复制全部日志",
                            summary = "共 ${AppLog.entries.value.size} 条（上限 4000，滚动淘汰）",
                            onClick = { context.copyToClipboard("全部日志", AppLog.dumpText()) },
                        )
                        ArrowPreference(
                            title = "清空内存日志",
                            summary = AppLog.currentLogFile()?.absolutePath ?: "磁盘日志未初始化",
                            onClick = { AppLog.clearMemory() },
                        )
                    }

                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = "清理工作目录",
                            summary = cleanMsg ?: "cache/patch 与 cache/link-patch：${Capabilities.formatBytes(patchDirBytes)}",
                            onClick = {
                                if (com.sproot.manager.core.PatchPipeline.uiState.value.running) {
                                    cleanMsg = "修补进行中，暂不能清理工作目录"
                                    return@ArrowPreference
                                }
                                Thread {
                                    val dirs = listOf(
                                        java.io.File(appContext.cacheDir, "patch"),
                                        java.io.File(appContext.cacheDir, "link-patch"),
                                    )
                                    val freed = dirs.sumOf { dirSize(it) }
                                    dirs.forEach { it.deleteRecursively() }
                                    patchDirBytes = dirs.sumOf { dirSize(it) }
                                    cleanMsg = "已清理 ${Capabilities.formatBytes(freed)}"
                                    AppLog.info("Settings", "工作目录清理：释放 ${Capabilities.formatBytes(freed)}")
                                }.start()
                            },
                        )
                    }

                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = if (undeploying) "卸载中…" else "卸载 SPRoot",
                            titleColor = BasicComponentDefaults.titleColor(colorScheme.error),
                            summary = undeployResult ?: "移除 SPRoot 的守护、工作目录与自动配置；模块数据保留",
                            enabled = !undeploying,
                            onClick = { if (!undeploying) showUndeployConfirm = true },
                        )
                    }

                    Card(
                        modifier = Modifier
                            .padding(top = 12.dp, bottom = 12.dp)
                            .fillMaxWidth(),
                    ) {
                        ArrowPreference(
                            title = "关于与许可",
                            summary = "版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.BUILD_TYPE}）· " +
                                "引擎 JNI v${PatchEngine.JNI_BINDING_VERSION} · AGPL-3.0",
                            onClick = onOpenAbout,
                        )
                    }
                    Spacer(Modifier.height(bottomInnerPadding))
                }
            }
        }
    }
}

private fun dirSize(dir: java.io.File): Long =
    if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
