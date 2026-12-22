package com.sproot.manager.ui.pages

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproot.manager.core.AppLog
import com.sproot.manager.core.Capabilities
import com.sproot.manager.core.EnginePhase
import com.sproot.manager.core.Exporter
import com.sproot.manager.core.DirectInstaller
import com.sproot.manager.core.SecretStore
import com.sproot.manager.core.PatchPipeline
import com.sproot.manager.core.PatchStage
import com.sproot.manager.core.PatchUiState
import com.sproot.manager.ui.component.bottombar.miuixPageHorizontalInsets
import com.sproot.manager.ui.components.ConfirmDialog
import com.sproot.manager.ui.util.copyToClipboard
import com.sproot.manager.ui.theme.LocalEnableBlur
import com.sproot.manager.ui.util.overScrollTopAppBar
import com.sproot.manager.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.icon.symbol.SystemUpdate
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import kotlin.text.Regex

/**
 * 修补页（主页触发的二级页）—— 人类指令 2026-11-10 C「大幅精简」后的形态：
 *
 * ```
 * Scaffold(GlassTopAppBar("修补内核" + 返回，滚动才显底色))
 *  └─ LazyColumn(focusRestorer, 12dp 横距, 顶部 12dp)
 *      ├─ 选择 boot.img（必选）/ init_boot.img（可选·高级）/ 重置
 *      ├─ 进度（百分比 + 进度条 + 当前阶段 + 引擎阶段）
 *      ├─ AnimatedVisibility → 错误卡（失败时展开，可收起详情/复制）
 *      ├─ AnimatedVisibility → 结果卡（完成时展开：产物路径/sha256/等长/AVB/密钥）
 *      ├─ 一行小字：点导出 TXT 日志到 Downloads/SPRoot/
 *      └─ 全宽主操作 TextButton（开始修补 / 修补中… / 重新修补）
 * ```
 *
 * 版式对齐 KernelSU `ui/screen/install/InstallMiuix.kt`：
 *  - 条件卡一律 `AnimatedVisibility(expandVertically + fadeIn)`，不做 if 直接插入/删除，
 *    否则出错或出结果时列表会「突然长出一块」把下面的按钮顶走；
 *  - 主操作是列表末尾一条全宽 `TextButton(fillMaxWidth().padding(top = 12.dp))`，
 *    而不是塞进进度卡内部（同 `InstallMiuix.kt:278`）；
 *  - 收尾 `Spacer(navigationBars + captionBar + bottomInnerPadding)`，把最后一项从手势条上推开；
 *  - `LazyColumn` 带 `focusRestorer()`，键盘/手柄焦点在列表重建后能落回原处。
 *
 * 已删除：所有说明性小字、修补模式选择（导出并给出刷入指引）、日志面板、
 * 已修补产物区块、刷入指引、两级状态标记（刷入状态改由主页「未安装/已安装」表达）。
 */
@Composable
fun PatchPager(
    bottomInnerPadding: Dp = 0.dp,
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    val state = PatchPipeline.uiState.value
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val listState = rememberLazyListState()

    var showErrorDetail by remember { mutableStateOf(true) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var linkBusy by remember { mutableStateOf(false) }
    var linkStatus by remember { mutableStateOf<String?>(null) }
    var rootAvailable by remember { mutableStateOf(false) }
    var directRequested by remember { mutableStateOf(false) }
    var directInstalling by remember { mutableStateOf(false) }
    var directMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        Thread {
            val k = runCatching { SecretStore.get(context).getOrCreateRootKey() }.getOrNull() ?: return@Thread
            rootAvailable = DirectInstaller.hasRoot(context, k)
        }.start()
    }
    LaunchedEffect(state.stage, directRequested) {
        if (directRequested && state.stage == PatchStage.DONE && !state.running && !directInstalling) {
            directRequested = false
            directInstalling = true
            directMsg = "正在写入 boot 分区…"
            val path = state.outputInternalPath
            Thread {
                val k = runCatching { SecretStore.get(context).getOrCreateRootKey() }.getOrNull()
                val out = if (k == null || path == null) {
                    DirectInstaller.Outcome(false, "自动认证不可用或产物路径缺失")
                } else {
                    DirectInstaller.install(context, k, path)
                }
                directMsg = out.message
                directInstalling = false
                if (!out.ok) AppLog.error("PatchUI", "直接安装失败：${out.message}")
            }.start()
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) {
            AppLog.warn("PatchUI", "用户取消了文件选择")
            return@rememberLauncherForActivityResult
        }
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        // DISPLAY_NAME 要从 DocumentsProvider 取（跨进程 IPC，慢 provider 可达数秒 → 主线程会 ANR）。
        // 用后台线程（与本文件其它异步动作一致），保证用户选完文件立刻返回也不会丢选择。
        Thread {
            val name = queryDisplayName(context, uri)
            PatchPipeline.selectInput(uri, name)
        }.start()
    }
    val initBootPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) {
            AppLog.warn("PatchUI", "用户取消了 init_boot 文件选择")
            return@rememberLauncherForActivityResult
        }
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        Thread {
            val name = queryDisplayName(context, uri)
            PatchPipeline.selectInitBootInput(uri, name)
        }.start()
    }

    ConfirmDialog(
        show = showResetConfirm,
        title = "重置修补页状态",
        message = null,
        confirmText = "重置",
        onConfirm = {
            PatchPipeline.reset()
            showResetConfirm = false
        },
        onDismiss = { showResetConfirm = false },
    )

    Scaffold(
        topBar = {
            GlassTopAppBar(
                defaultWindowInsetsPadding = false,
                expandable = false,
                backdrop = backdrop,
                progressiveBlur = true,
                title = "修补内核",
                navigationIcon = {
                    GlassIconButton(onClick = onBack) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                            contentDescription = "返回主页",
                            tint = colorScheme.onSurface,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                isContentScrolled = listState.canScrollBackward,
                backgroundAlpha = { if (listState.canScrollBackward) 1f else 0f },
            )
        },
        popupHost = { },
        contentWindowInsets = miuixPageHorizontalInsets(),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .focusRestorer()
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(top = 12.dp)
                    .padding(horizontal = 12.dp),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                item {
                    Column {
                        SelectImageCard(
                            state = state,
                            onPick = { picker.launch(arrayOf("*/*")) },
                            onPickInitBoot = { initBootPicker.launch(arrayOf("*/*")) },
                            linkBusy = linkBusy,
                            linkStatus = linkStatus,
                            rootAvailable = rootAvailable,
                            directInstalling = directInstalling,
                            directMsg = directMsg,
                            onDirectInstall = {
                                if (state.running || directInstalling) return@SelectImageCard
                                directRequested = true
                                if (state.stage == PatchStage.DONE) {
                                    directMsg = "准备直接安装…"
                                } else {
                                    directMsg = "先修补，完成后自动写入 boot 分区…"
                                    PatchPipeline.start(context)
                                }
                            },
                            onLinkPatch = {
                                val input = android.widget.EditText(context).apply {
                                    hint = "https://…/boot.img"
                                    inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
                                }
                                android.app.AlertDialog.Builder(context)
                                    .setTitle("链接修补")
                                    .setMessage("输入 boot.img / init_boot.img 的直接下载链接（仅 https/http）")
                                    .setView(input)
                                    .setNegativeButton("取消", null)
                                    .setPositiveButton("下载并选择") { _, _ ->
                                        val url = input.text.toString().trim()
                                        if (url.isEmpty() || linkBusy) return@setPositiveButton
                                        linkBusy = true
                                        linkStatus = "正在下载…"
                                        Thread {
                                            val result = runCatching {
                                                val parsed = java.net.URI(url).toURL()
                                                require(parsed.protocol == "https" || parsed.protocol == "http") { "仅支持 http/https" }
                                                val conn = parsed.openConnection()
                                                conn.connectTimeout = 15_000
                                                conn.readTimeout = 60_000
                                                val dir = java.io.File(context.cacheDir, "link-patch").apply { mkdirs() }
                                                val name = (parsed.path.substringAfterLast('/').ifBlank { "boot.img" }).replace(Regex("[^A-Za-z0-9._-]"), "_")
                                                val part = java.io.File(dir, "$name.part")
                                                val file = java.io.File(dir, name)
                                                conn.getInputStream().use { inputStream ->
                                                    part.outputStream().use { out ->
                                                        val buf = ByteArray(1 shl 16)
                                                        var total = 0L
                                                        while (true) {
                                                            val n = inputStream.read(buf)
                                                            if (n <= 0) break
                                                            total += n
                                                            require(total <= 512L * 1024 * 1024) { "文件超过 512MB 上限" }
                                                            out.write(buf, 0, n)
                                                        }
                                                    }
                                                }
                                                if (file.exists()) file.delete()
                                                require(part.renameTo(file)) { "下载临时文件重命名失败" }
                                                PatchPipeline.selectInput(Uri.fromFile(file), name)
                                                name
                                            }
                                            result.onSuccess {
                                                linkStatus = "已下载并选择：$it"
                                                AppLog.info("PatchUI", "链接修补下载完成：$it")
                                            }.onFailure {
                                                runCatching {
                                                    java.io.File(context.cacheDir, "link-patch").listFiles()
                                                        ?.filter { it.name.endsWith(".part") }
                                                        ?.forEach { it.delete() }
                                                }
                                                linkStatus = "下载失败：${it.message ?: it.javaClass.simpleName}"
                                                AppLog.error("PatchUI", "链接修补下载失败", it)
                                            }
                                            linkBusy = false
                                        }.start()
                                    }
                                    .show()
                            },
                            onReset = { showResetConfirm = true },
                        )
                        ProgressCard(state = state)
                        // KSU InstallMiuix 的条件卡一律用 AnimatedVisibility 展开，
                        // 避免出错/出结果时列表「突然长出一块」把按钮顶走。
                        AnimatedVisibility(
                            visible = state.hasError,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            ErrorCard(
                                state = state,
                                showDetail = showErrorDetail,
                                onToggleDetail = { showErrorDetail = !showErrorDetail },
                                onCopyAll = {
                                    context.copyToClipboard(
                                        "错误详情",
                                        (state.errorTitle ?: "") + "\n\n" + (state.errorDetail ?: ""),
                                    )
                                },
                            )
                        }
                        AnimatedVisibility(
                            visible = state.stage == PatchStage.DONE && state.outputPath != null,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            SuccessCard(
                                state = state,
                            )
                        }
                        LogExportLine()
                        // KSU `InstallMiuix.kt:278` 的形态：主操作是列表末尾一条**全宽** TextButton，
                        // 不塞在进度卡里 —— 卡片会随状态换色/伸缩，按钮留在固定的相对位置更稳。
                        TextButton(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            text = when {
                                state.running -> "修补中…"
                                state.stage == PatchStage.DONE -> "重新修补"
                                else -> "开始修补"
                            },
                            onClick = {
                                directRequested = false
                                directMsg = null
                                PatchPipeline.start(context)
                            },
                            enabled = !state.running && !directInstalling && state.sourceUri != null,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                        Spacer(
                            Modifier.height(
                                WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
                                    WindowInsets.captionBar.asPaddingValues().calculateBottomPadding() +
                                    bottomInnerPadding,
                            ),
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 选择镜像

@Composable
private fun SelectImageCard(
    state: PatchUiState,
    onPick: () -> Unit,
    onPickInitBoot: () -> Unit,
    linkBusy: Boolean,
    linkStatus: String?,
    rootAvailable: Boolean,
    directInstalling: Boolean,
    directMsg: String?,
    onDirectInstall: () -> Unit,
    onLinkPatch: () -> Unit,
    onReset: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        BasicComponent(
            title = "boot.img",
            summary = state.sourceName ?: "未选择",
            onClick = onPick,
            startAction = {
                Icon(
                    imageVector = MiuixIcons.Symbol.Folder.toImageVector(),
                    contentDescription = null,
                    tint = colorScheme.onSurface,
                    modifier = Modifier.padding(end = 12.dp),
                )
            },
        )
        BasicComponent(
            title = "init_boot.img（可选 · 高级）",
            summary = state.initBootSourceName ?: "未选择",
            onClick = onPickInitBoot,
            startAction = {
                Icon(
                    imageVector = MiuixIcons.Symbol.Folder.toImageVector(),
                    contentDescription = null,
                    tint = colorScheme.onSurface,
                    modifier = Modifier.padding(end = 12.dp),
                )
            },
        )
        BasicComponent(
            title = if (linkBusy) "链接修补（下载中…）" else "链接修补",
            summary = linkStatus ?: "从 http/https 链接下载 boot.img 后修补",
            onClick = { if (!linkBusy) onLinkPatch() },
            startAction = {
                Icon(
                    imageVector = MiuixIcons.Symbol.Link.toImageVector(),
                    contentDescription = null,
                    tint = colorScheme.onSurface,
                    modifier = Modifier.padding(end = 12.dp),
                )
            },
        )
        BasicComponent(
            title = if (rootAvailable) "直接安装" else "直接安装（未获得 root）",
            summary = directMsg ?: if (rootAvailable) "修补完成后直接写入当前 boot 分区（重启生效）" else "仅在管理器具备 root 权限时可用",
                            enabled = rootAvailable && !state.running && !directInstalling,
            onClick = onDirectInstall,
            startAction = {
                Icon(
                    imageVector = MiuixIcons.Symbol.SystemUpdate.toImageVector(),
                    contentDescription = null,
                    tint = colorScheme.onSurface,
                    modifier = Modifier.padding(end = 12.dp),
                )
            },
        )
        BasicComponent(
            title = "重置",
            summary = "",
            onClick = onReset,
        )
    }
}

// ---------------------------------------------------------------- 进度

@Composable
private fun ProgressCard(state: PatchUiState) {
    Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "进度",
                    fontSize = MiuixTheme.textStyles.headline1.fontSize,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${(state.progress * 100).toInt()}%",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.primary,
                )
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = state.progress.coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = state.stage.title,
                fontSize = 14.sp,
                color = colorScheme.onSurface,
            )
            if (state.enginePct >= 0) {
                Text(
                    text = EnginePhase.label(state.enginePhase) + "（" + state.enginePct + "%）",
                    fontSize = 13.sp,
                    color = colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

// ---------------------------------------------------------------- 错误

@Composable
private fun ErrorCard(
    state: PatchUiState,
    showDetail: Boolean,
    onToggleDetail: () -> Unit,
    onCopyAll: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        colors = CardDefaults.defaultColors(
            color = colorScheme.errorContainer,
            contentColor = colorScheme.onErrorContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Info.toImageVector(),
                    contentDescription = null,
                    tint = colorScheme.onErrorContainer,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Text(
                    text = state.errorTitle ?: "未知错误",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onErrorContainer,
                )
            }
            state.errorCode?.let {
                Text(
                    text = it,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colorScheme.onErrorContainer,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    text = if (showDetail) "收起" else "详情",
                    onClick = onToggleDetail,
                )
                TextButton(text = "复制", onClick = onCopyAll)
            }
            if (showDetail) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = state.errorDetail ?: "（无详情）",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 结果

@Composable
private fun SuccessCard(
    state: PatchUiState,
) {
    Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "完成（产物已导出）",
                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            KeyValueRow("boot.img", state.outputPath!!, monospace = true)
            KeyValueRow("size", Capabilities.formatBytes(state.outputBytes), monospace = true)
            KeyValueRow("sha256", state.outputSha256 ?: "—", monospace = true)
            KeyValueRow(
                label = "内核等长",
                value = if (state.kernelEqualLength) "通过" else "未通过",
                valueColor = if (state.kernelEqualLength) colorScheme.onSurface else colorScheme.error,
            )
            if (state.avbStatus.isNotBlank()) {
                KeyValueRow("AVB", state.avbStatus)
            }
            if (state.rcTarget.isNotBlank()) {
                KeyValueRow(
                    label = "自启脚本",
                    value = if (state.rcInjected) {
                        "已注入（" + state.rcTarget + "）"
                    } else {
                        "未注入（" + state.rcReason + "）"
                    },
                )
            }
            state.initBootOutputPath?.let { initPath ->
                KeyValueRow("init_boot.img", initPath, monospace = true)
                KeyValueRow("size", Capabilities.formatBytes(state.initBootBytes), monospace = true)
                KeyValueRow("sha256", state.initBootOutputSha256 ?: "—", monospace = true)
            }
        }
    }
}

/** 键值行（值用等宽字体；不再带说明性小字）。 */
@Composable
private fun KeyValueRow(
    label: String,
    value: String,
    monospace: Boolean = false,
    valueColor: Color = colorScheme.onSurface,
) {
    Column(modifier = Modifier.padding(vertical = 3.dp)) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = value,
            fontSize = 13.sp,
            color = valueColor,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
        )
    }
}

// ---------------------------------------------------------------- 日志导出（页面最下方一行）

/** 人类指令（C）：页面最下方一行小字，点击导出 TXT 日志到 Downloads/SPRoot/；失败必须有提示。 */
@Composable
private fun LogExportLine() {
    val context = LocalContext.current
    Text(
        text = "导出 TXT 日志到 Downloads/SPRoot/",
        fontSize = 12.sp,
        color = colorScheme.primary,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .clickable {
                Thread {
                    val outcome = runCatching {
                        val file = AppLog.currentLogFile() ?: error("日志文件尚未初始化")
                        // EXPORT-2：Android 8~9 写公共 Downloads 需运行时权限；
                        // 缺权限时给出可操作文案（引导授权），而不是裸 SecurityException。
                        if (Exporter.needsLegacyStoragePermission(context)) {
                            error("缺少存储权限：请到系统设置为本应用授予「写入存储」后重试")
                        }
                        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                            .format(java.util.Date())
                        Exporter.exportToDownloads(context, file, "sproot-log-$stamp.txt")
                    }
                    // ⚠️ Toast 必须在**有 Looper 的线程**上构造。这里是后台 Thread，
                    // 直接 makeText 会抛 NullPointerException：
                    //   Can't toast on a thread that has not called Looper.prepare()
                    // 2026-11-11 真机崩溃依据：crash-20261111-065108-576.txt。
                    // 文案在后台先拼好（不跨线程持有 Throwable），再 post 到主线程显示。
                    val message = outcome.fold(
                        onSuccess = { "日志已导出到 Downloads/SPRoot/" },
                        onFailure = { "日志导出失败：${it.message ?: it.javaClass.simpleName}" },
                    )
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }.start()
            },
    )
}

/**
 * 读取 DocumentsProvider 的 DISPLAY_NAME。
 *
 * ⚠️ **必须在后台线程调用**：`contentResolver.query` 是跨进程 IPC，慢 provider（云盘/网盘
 * 的 DocumentsProvider）响应可长达数秒，在主线程调用会直接 ANR。两个 picker 回调里都用
 * `Thread { … }.start()` 调用它。
 */
private fun queryDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else null
        }
    }.onFailure {
        AppLog.warn("PatchUI", "读取文件名失败：${it.message}")
    }.getOrNull()
}
