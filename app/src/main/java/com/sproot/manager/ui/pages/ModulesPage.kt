package com.sproot.manager.ui.pages

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints as LayoutConstraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproot.manager.core.ApdClient
import com.sproot.manager.core.AppLog
import com.sproot.manager.core.Capabilities
import com.sproot.manager.core.ModuleInfo
import com.sproot.manager.core.ModuleRepository
import com.sproot.manager.core.ModulesResult
import com.sproot.manager.core.SecretStore
import com.sproot.manager.ui.component.ScrollToTopOnChange
import com.sproot.manager.ui.component.SearchStatus
import com.sproot.manager.ui.component.Status
import com.sproot.manager.ui.component.bottombar.LocalNavigationBadgeReporter
import com.sproot.manager.ui.component.bottombar.LocalRailCenterObstructionStart
import com.sproot.manager.ui.component.bottombar.LocalRailTitleAlpha
import com.sproot.manager.ui.component.bottombar.miuixPageHorizontalInsets
import com.sproot.manager.ui.component.bottombar.miuixPageTopBarInsets
import com.sproot.manager.ui.component.miuix.GlassMenuButton
import com.sproot.manager.ui.component.miuix.GlassSearchButton
import com.sproot.manager.ui.component.miuix.SearchPager
import com.sproot.manager.ui.component.miuix.searchPageModifier
import com.sproot.manager.ui.components.ConfirmDialog
import com.sproot.manager.ui.components.StatusTag
import com.sproot.manager.ui.components.WarningCard
import com.sproot.manager.ui.components.WarningLevel
import com.sproot.manager.ui.theme.LocalEnableBlur
import com.sproot.manager.ui.theme.LocalModuleDescriptionMaxLines
import com.sproot.manager.ui.theme.isInDarkTheme
import com.sproot.manager.ui.util.UiPrefs
import com.sproot.manager.ui.util.copyToClipboard
import com.sproot.manager.ui.util.horizontalOnly
import com.sproot.manager.ui.util.overScrollTopAppBar
import com.sproot.manager.ui.util.rememberBlurBackdrop
import com.sproot.manager.ui.util.rememberTopBarOverlap
import com.sproot.manager.ui.util.shouldShowSplitPane
import com.sproot.manager.ui.util.verticalOnly
import com.sproot.manager.ui.util.withContentPadding
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.rememberPullToRefreshState
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingActionButton
import top.yukonga.miuix.kmp.glass.GlassFloatingActionButtonDefaults
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.glassSearchBarTransition
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.MoreCircle
import top.yukonga.miuix.kmp.icon.symbol.OuterScreenApps
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.icon.symbol.SystemUpdate
import top.yukonga.miuix.kmp.icon.symbol.Undo
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import java.text.Collator
import java.util.Locale
import kotlin.Comparator
import kotlin.math.roundToInt

/**
 * 模块页 —— 版式逐层照抄 KernelSU `ui/screen/module/ModuleMiuix.kt`：
 *
 * ```
 * Box
 *  ├─ Scaffold(GlassTopAppBar ← 左：手动刷新；右：搜索 / 排序)
 *  │   ├─ floatingActionButton = GlassFloatingActionButton(+)    ← 选 zip 安装
 *  │   └─ PullToRefresh → LazyColumn
 *  │        └─ ModuleItem 卡 × N（名称+META 徽章 / 版本·作者 / 可展开描述
 *  │                              / 分隔线 / 底部动作行：卸载·撤销）
 *  └─ searchStatus.SearchPager                                   ← 搜索层
 * ```
 *
 * 与 KernelSU 的差异（后端能力决定，非版式差异）：
 *  - KSU 顶栏左侧是「模块仓库」（`Symbol.Download`），SPRoot 无网络权限 → 换成手动刷新；
 *  - KSU 的 WebUI 按钮 / 检查更新按钮 / 长按建快捷方式 → SPRoot 后端无对应字段（清单里没有
 *    `webui` 与 `update_url`），整块不渲染（不留禁用假按钮）；
 *  - `metamodule` / `remove` / `action` 三键是 apd v1.1 增补的（`docs/NEW-DOC-05` §3.1.1），
 *    由 `quality/static/check_module_json_schema.py` 锁定三方键集，故徽章与动作按钮可用；
 *  - KSU 的 `magiskInstalled` 冲突分支 → SPRoot 用 apd 单后端，无 Magisk 共存场景，删除。
 */
@Composable
fun ModulePager(
    bottomInnerPadding: Dp = 0.dp,
    isCurrentPage: Boolean = true,
) {
    val context = LocalContext.current

    // 分层铁律（NEW-DOC-01 §3.1）：组合期不碰 Keystore、不起进程。
    var key by remember { mutableStateOf<String?>(null) }
    var apdReady by remember { mutableStateOf(false) }
    var probed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        Thread {
            val loadedKey = runCatching { SecretStore.get(context).getOrCreateRootKey() }.getOrNull()
            val ready = runCatching { ApdClient.status(context).ok }.getOrDefault(false)
            key = loadedKey
            apdReady = ready
            probed = true
        }.start()
    }

    var result by remember { mutableStateOf<ModulesResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }

    var zipName by remember { mutableStateOf<String?>(null) }
    var installing by remember { mutableStateOf(false) }
    var installRaw by remember { mutableStateOf<String?>(null) }
    var installError by remember { mutableStateOf<String?>(null) }

    var searchStatus by remember { mutableStateOf(SearchStatus(label = "搜索模块")) }
    // KSU `ModuleViewModel` 的两个独立排序开关：默认均为 false；落盘由 UiPrefs 承接。
    var sortEnabledFirst by remember { mutableStateOf(UiPrefs.loadModuleSortEnabledFirst(context)) }
    var sortActionFirst by remember { mutableStateOf(UiPrefs.loadModuleSortActionFirst(context)) }
    var detailModule by remember { mutableStateOf<ModuleInfo?>(null) }
    var confirmUninstall by remember { mutableStateOf<ModuleInfo?>(null) }
    // 撤销卸载结果：一行卡片即可（输出只有一个布尔结论），留在列表顶部直到下次操作。
    var actionMsg by remember { mutableStateOf<String?>(null) }
    var actionFailed by remember { mutableStateOf(false) }
    // action 脚本输出可能上千行、不保证 JSON → 进整屏日志页（见 ModuleActionPage.kt），
    // 不再塞进列表卡片截断显示。四个状态非空即表示日志页处于打开状态。
    var actionLogTitle by remember { mutableStateOf<String?>(null) }
    var actionLogText by remember { mutableStateOf("") }
    var actionLogRunning by remember { mutableStateOf(false) }
    var actionLogFailed by remember { mutableStateOf(false) }

    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)

    fun refresh() {
        val k = key ?: return
        if (loading) return
        loading = true
        Thread {
            val r = ModuleRepository.list(context, k)
            result = r
            loading = false
            if (!r.ok) AppLog.error("Modules", "模块列表失败：${r.message}")
        }.start()
    }

    /** 选 zip → 复制到私有 cache → 校验 PK 头/大小 → apd module install。 */
    fun installFromUri(uri: Uri) {
        val k = key ?: run {
            installError = "Root 密钥不可用：请到「设置 → Root 密钥」重新生成"
            return
        }
        installing = true
        installRaw = null
        installError = null
        Thread {
            runCatching {
                val name = queryDisplayName(context, uri) ?: "module.zip"
                val target = java.io.File(context.cacheDir, "module-upload-${System.currentTimeMillis()}.zip")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { out -> input.copyTo(out) }
                } ?: throw IllegalStateException("无法读取所选文件")
                zipName = name
                val error = ModuleRepository.validateZip(target)
                if (error != null) {
                    target.delete()
                    installError = "校验失败：$error"
                    installing = false
                    return@Thread
                }
                AppLog.info("Modules", "已选择模块包：$name（${Capabilities.formatBytes(target.length())}）")
                val r = ModuleRepository.install(context, k, target)
                installRaw = "exit=${r.exitCode}：${r.message}\n" +
                    (r.rawStdout.takeIf { it.isNotBlank() }?.let { "[stdout]\n$it" } ?: "") +
                    (r.rawStderr.takeIf { it.isNotBlank() }?.let { "\n[stderr]\n$it" } ?: "")
                if (r.ok) {
                    target.delete()
                    zipName = null
                    refresh()
                } else {
                    installError = r.message
                }
            }.onFailure {
                installError = "安装异常：${it.javaClass.simpleName}: ${it.message}"
                AppLog.error("Modules", "安装模块失败", it)
            }
            installing = false
        }.start()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) {
            AppLog.warn("Modules", "用户取消了模块 zip 选择")
            return@rememberLauncherForActivityResult
        }
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        installFromUri(uri)
    }

    LaunchedEffect(isCurrentPage, probed, refreshTick) {
        if (isCurrentPage && probed && apdReady && key != null && (result == null || refreshTick > 0) && !loading) {
            refresh()
        }
    }

    // 已启用模块数 → 底栏/侧栏角标。
    val badgeReporter = LocalNavigationBadgeReporter.current
    val enabledModuleCount = remember(result) {
        result?.modules?.count { it.enabled } ?: 0
    }
    LaunchedEffect(badgeReporter, enabledModuleCount) {
        badgeReporter?.reportEnabledModuleCount(enabledModuleCount)
    }

    /**
     * 撤销卸载 —— 卸载只写标志文件，真正的删除发生在下次开机，所以重启前撤销是有意义的
     * 且**不可替代**的动作（再点卸载只是重复写同一个标志）。成功后刷新列表，让行恢复常态。
     *
     * 必须声明在详情页分支之前：Kotlin 局部函数不能后置使用（详情页的 onUndoUninstall 要用它）。
     */
    fun undoUninstallModule(module: ModuleInfo) {
        val k = key ?: return
        Thread {
            val r = ModuleRepository.undoUninstall(context, k, module.id)
            actionFailed = !r.ok
            actionMsg = if (r.ok) "已撤销卸载「${module.name}」" else "撤销卸载失败：${r.message}"
            if (r.ok) refresh() else AppLog.error("Modules", r.message)
        }.start()
    }

    /**
     * 运行模块 action 脚本，并把「打开整屏日志页」与「开始跑」原子地做完。
     *
     * 为什么不在列表里显示输出：脚本输出是任意文本（不保证 JSON、可能上千行），卡片里只能
     * 截断，用户看不到后半段就无法判断失败原因 → 复刻 KSU 的整屏日志页（ModuleActionPage.kt）。
     * `actionLogRunning` 兼作并发闸门：为真时详情页与列表行的 action 按钮都禁用。
     * 同样必须声明在详情页分支之前（Kotlin 局部函数不能后置使用）。
     */
    fun runModuleAction(module: ModuleInfo) {
        val k = key ?: return
        if (actionLogRunning) return
        actionLogTitle = "「${module.name}」action"
        actionLogText = "正在运行「${module.name}」的 action 脚本…\n最多等待 180s；请不要切走。"
        actionLogFailed = false
        actionLogRunning = true
        Thread {
            val r = runCatching { ModuleRepository.runAction(context, k, module.id) }
            actionLogText = r.fold(
                onSuccess = { result ->
                    buildActionOutputText(
                        moduleName = module.name,
                        exitCode = result.exitCode,
                        stdout = result.rawStdout,
                        stderr = result.rawStderr,
                        message = result.message,
                    )
                },
                onFailure = { error ->
                    buildActionOutputText(
                        moduleName = module.name,
                        exitCode = -1,
                        stdout = null,
                        stderr = null,
                        message = "调用 AP 失败：${error.message ?: error.javaClass.simpleName}",
                    )
                },
            )
            actionLogFailed = r.fold(onSuccess = { !it.ok }, onFailure = { true })
            if (actionLogFailed) {
                AppLog.error("Modules", "action 失败：${r.getOrNull()?.message ?: "异常"}")
            }
            actionLogRunning = false
        }.start()
    }

    // ---------------- action 输出整屏页（三级页，压在详情页之上） ----------------
    // 输出可能上千行，列表卡片截断后用户无法判断失败原因 → 复刻 KSU 的整屏日志页。
    val logTitle = actionLogTitle
    if (logTitle != null) {
        ModuleActionLogPager(
            title = logTitle,
            text = actionLogText,
            isRunning = actionLogRunning,
            failed = actionLogFailed,
            onBack = { if (!actionLogRunning) actionLogTitle = null },
            onClose = { actionLogTitle = null },
        )
        return
    }

    // ---------------- 详情页（二级页） ----------------
    val detail = detailModule
    if (detail != null) {
        BackHandler(enabled = true) { detailModule = null }
        ModuleDetailPager(
            module = detail,
            enabled = apdReady && key != null && !loading && !installing,
            onBack = { detailModule = null },
            onToggle = { enable ->
                val k = key ?: return@ModuleDetailPager
                Thread {
                    val r = ModuleRepository.setEnabled(context, k, detail.id, enable)
                    if (r.ok) {
                        refresh()
                        detailModule = detail.copy(enabled = enable)
                    } else {
                        AppLog.error("Modules", r.message)
                    }
                }.start()
            },
            onUninstall = { confirmUninstall = detail },
            onUndoUninstall = { undoUninstallModule(detail) },
            onRunAction = { runModuleAction(detail) },
        )
        ConfirmDialog(
            show = confirmUninstall != null,
            title = "卸载模块",
            message = confirmUninstall?.let {
                // 元模块的警告必须单独写（KSU 用两份字符串：module_uninstall_confirm /
                // metamodule_uninstall_confirm）。卸载元模块会连带影响**所有**模块，
                // 并让元模块提供的能力（挂载、元安装钩子）整体失效——这是与普通模块
                // 完全不同的后果，混在一句里用户会当成普通卸载点掉。
                if (it.metamodule) {
                    "「${it.name}」（id=${it.id}）是元模块。卸载它会连带影响所有模块：" +
                        "元模块提供的挂载与元安装能力将不再工作，直到你重新安装并启用一个元模块。" +
                        "AP 模块变更通常在下次重启后生效。确定卸载？"
                } else {
                    "将卸载「${it.name}」（id=${it.id}）。AP 模块变更通常在下次重启后生效，可稍后用「已刷入/重启」验证。"
                }
            },
            confirmText = "卸载",
            onConfirm = {
                val target = confirmUninstall
                confirmUninstall = null
                val k = key
                if (target != null && k != null) {
                    Thread {
                        val r = ModuleRepository.uninstall(context, k, target.id)
                        if (r.ok) {
                            detailModule = null
                            refresh()
                        } else {
                            AppLog.error("Modules", r.message)
                        }
                    }.start()
                }
            },
            onDismiss = { confirmUninstall = null },
        )
        return
    }

    val modules = result?.modules.orEmpty()
    val query = searchStatus.searchText

    val filtered = remember(modules, query, sortEnabledFirst, sortActionFirst) {
        filterAndSort(modules, query, sortEnabledFirst, sortActionFirst)
    }
    val searchResults = remember(modules, query) {
        if (query.isBlank()) {
            emptyList()
        } else {
            filterAndSort(modules, query, sortEnabledFirst, sortActionFirst)
        }
    }
    val latestModules = rememberUpdatedState(modules)
    val latestRefreshing = rememberUpdatedState(loading)

    fun toggleModule(module: ModuleInfo, enable: Boolean) {
        val k = key ?: return
        Thread {
            val r = ModuleRepository.setEnabled(context, k, module.id, enable)
            if (r.ok) refresh() else AppLog.error("Modules", r.message)
        }.start()
    }

    Box(Modifier.fillMaxSize()) {
        val pullToRefreshState = rememberPullToRefreshState()
        val refreshTexts = listOf("下拉刷新", "松开刷新", "正在刷新…", "刷新完成")

        Scaffold(
            modifier = searchStatus.searchPageModifier(),
            topBar = {
                val overlap = rememberTopBarOverlap(listState, scrollBehavior, modules.isNotEmpty())
                GlassTopAppBar(
                    contentModifier = Modifier
                        .glassSearchBarTransition(searchStatus.shouldExpand(), enableBlur) { 1f }
                        .miuixPageTopBarInsets(),
                    defaultWindowInsetsPadding = false,
                    expandable = !shouldShowSplitPane(),
                    titleAlpha = LocalRailTitleAlpha.current,
                    centerObstructionStart = LocalRailCenterObstructionStart.current(),
                    backdrop = backdrop,
                    progressiveBlur = true,
                    title = "模块",
                    navigationIcon = {
                        GlassIconButton(onClick = { if (!loading) refresh() }) {
                            Icon(
                                modifier = Modifier.size(28.dp),
                                imageVector = MiuixIcons.Symbol.Refresh.toImageVector(),
                                tint = colorScheme.onSurface,
                                contentDescription = "刷新模块列表",
                            )
                        }
                    },
                    actions = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassSearchButton(searchStatus.label) {
                                searchStatus = searchStatus.copy(current = Status.EXPANDED)
                            }
                            GlassMenuButton(
                                icon = MiuixIcons.Symbol.Sort1.toImageVector(),
                                contentDescription = "排序",
                            ) { dismiss ->
                                // 与 KSU `ModuleMiuix.kt` 排序菜单逐项一致：两项都是可切换的勾选开关。
                                GlassPopupItem(
                                    text = "可执行优先",
                                    selected = sortActionFirst,
                                    onClick = {
                                        sortActionFirst = !sortActionFirst
                                        UiPrefs.saveModuleSortActionFirst(context, sortActionFirst)
                                        dismiss()
                                    },
                                )
                                GlassPopupItem(
                                    text = "已启用优先",
                                    selected = sortEnabledFirst,
                                    onClick = {
                                        sortEnabledFirst = !sortEnabledFirst
                                        UiPrefs.saveModuleSortEnabledFirst(context, sortEnabledFirst)
                                        dismiss()
                                    },
                                )
                            }
                        }
                    },
                    scrollBehavior = scrollBehavior,
                    isContentScrolled = overlap.value,
                    backgroundAlpha = { if (overlap.value) 1f else 0f },
                )
            },
            floatingActionButton = {
                GlassFloatingActionButton(
                    backdrop = backdrop,
                    modifier = Modifier.padding(bottom = bottomInnerPadding + 20.dp, end = 20.dp),
                    onClick = {
                        if (apdReady && key != null && !installing) {
                            picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                        }
                    },
                ) {
                    Icon(
                        imageVector = MiuixIcons.Symbol.Add.toImageVector(),
                        contentDescription = "安装模块",
                        modifier = Modifier.size(28.dp),
                        tint = colorScheme.onPrimary,
                    )
                }
            },
            popupHost = {},
            contentWindowInsets = miuixPageHorizontalInsets(),
        ) { scaffoldPadding ->
            val innerPadding = scaffoldPadding.verticalOnly()
            val contentPadding = innerPadding.withContentPadding(
                extraTop = 6.dp,
                bottom = bottomInnerPadding + GlassFloatingActionButtonDefaults.Size + 20.dp + 12.dp,
            )
            PullToRefresh(
                modifier = (if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                    .padding(scaffoldPadding.horizontalOnly()),
                isRefreshing = loading,
                pullToRefreshState = pullToRefreshState,
                onRefresh = {
                    refreshTick++
                    refresh()
                },
                refreshTexts = refreshTexts,
                contentPadding = contentPadding,
            ) {
                if (!probed || (loading && modules.isEmpty())) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .overScrollTopAppBar(scrollBehavior)
                            .nestedScroll(scrollBehavior.nestedScrollConnection)
                            .verticalScroll(state = rememberScrollState(), overscrollEffect = null)
                            .padding(contentPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "正在加载模块列表…",
                            fontSize = 14.sp,
                            color = colorScheme.onSurfaceVariantSummary,
                        )
                    }
                } else {
                    ScrollToTopOnChange(
                        listState,
                        sortEnabledFirst,
                        sortActionFirst,
                        refreshTick,
                        isBusy = { latestRefreshing.value },
                    ) { latestModules.value }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .focusRestorer()
                            .fillMaxHeight()
                            .scrollEndHaptic()
                            .overScrollTopAppBar(scrollBehavior)
                            .nestedScroll(scrollBehavior.nestedScrollConnection),
                        contentPadding = contentPadding,
                        overscrollEffect = null,
                    ) {
                        // 顶部提示：apd 未就绪 / 列表失败 / 安装结果
                        if (!apdReady) {
                            item {
                                WarningCard(
                                    message = "模块功能暂不可用：尚未部署 AP 守护（需先刷入修补后的镜像）；" +
                                        "部署完成后列表与操作才会启用",
                                    level = WarningLevel.Notice,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                        result?.takeIf { !it.ok }?.let { failed ->
                            item {
                                WarningCard(
                                    message = "模块列表加载失败：${failed.message}",
                                    level = WarningLevel.Error,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                        if (installing || installRaw != null || installError != null) {
                            item {
                                InstallResultCard(
                                    installing = installing,
                                    zipName = zipName,
                                    error = installError,
                                    raw = installRaw,
                                    onCopyRaw = {
                                        context.copyToClipboard(
                                            "模块安装原始输出",
                                            installRaw ?: installError ?: "",
                                        )
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                        // 撤销卸载的结果行（只有一句结论，不需要整屏日志页）：常驻到下次操作。
                        actionMsg?.let { message ->
                            item {
                                InstallResultCard(
                                    installing = false,
                                    zipName = null,
                                    error = if (actionFailed) message else null,
                                    raw = if (actionFailed) null else message,
                                    onCopyRaw = { context.copyToClipboard("撤销卸载结果", message) },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    title = if (actionFailed) "撤销卸载失败" else "撤销卸载",
                                    icon = MiuixIcons.Symbol.Undo.toImageVector(),
                                )
                            }
                        }

                        if (modules.isEmpty()) {
                            item {
                                EmptyState(searchEmpty = false)
                            }
                        } else if (filtered.isEmpty()) {
                            item {
                                EmptyState(searchEmpty = true)
                            }
                        } else {
                            items(
                                items = filtered,
                                key = { it.id },
                                contentType = { "module" },
                            ) { module ->
                                val currentModuleState = rememberUpdatedState(module)
                                ModuleItem(
                                    module = module,
                                    enabled = apdReady && key != null && !loading && !installing,
                                    onToggle = { enable ->
                                        if (enable != module.enabled) {
                                            toggleModule(currentModuleState.value, enable)
                                        }
                                    },
                                    onUninstall = { detailModule = currentModuleState.value },
                                    onUndoUninstall = { undoUninstallModule(currentModuleState.value) },
                                    onRunAction = { runModuleAction(currentModuleState.value) },
                                )
                            }
                        }

                        item { Spacer(Modifier.height(8.dp)) }
                    }
                }
            }
        }

        // ---------------- 搜索层 ----------------
        searchStatus.SearchPager(
            onSearchStatusChange = { searchStatus = it },
            result = { searchListState, searchPadding ->
                LazyColumn(
                    state = searchListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = searchPadding.withContentPadding(extraTop = 6.dp),
                    overscrollEffect = null,
                ) {
                    if (searchResults.isEmpty()) {
                        item {
                            EmptyState(searchEmpty = true)
                        }
                    }
                    items(
                        items = searchResults,
                        key = { it.id },
                        contentType = { "module" },
                    ) { module ->
                        val currentModuleState = rememberUpdatedState(module)
                        ModuleItem(
                            module = module,
                            enabled = apdReady && key != null && !loading && !installing,
                            onToggle = { enable ->
                                if (enable != module.enabled) {
                                    toggleModule(currentModuleState.value, enable)
                                }
                            },
                            onUninstall = { detailModule = currentModuleState.value },
                            onUndoUninstall = { undoUninstallModule(currentModuleState.value) },
                            onRunAction = { runModuleAction(currentModuleState.value) },
                        )
                    }
                }
            },
        )
    }
}

// ---------------------------------------------------------------- 模块条目

/**
 * 单个模块卡 —— 结构照抄 KSU `ModuleItem`：
 * 标题行（名称 + 徽章）、版本/作者行、可展开描述、分隔线、底部动作行。
 *
 * 底部动作行按后端真实字段分派（不再是「只有卸载」）：
 *  - `hasAction` → 运行 action 脚本（`Symbol.Play`）；
 *  - `removePending` → **撤销卸载**（`Symbol.Undo`，卸载已排期时唯一有意义的动作，
 *    再点「卸载」只是重复写同一个标志）；
 *  - 否则 → 卸载（`Symbol.Delete`）。
 *
 * 徽章与 KSU 一样只有 `META`（`metamodule`）；卸载排期用删除线 + 「撤销」按钮表达，
 * 更新/重启等待态禁用开关与动作，不再额外堆叠非 KSU 徽章。
 * `metamodule` / `remove` / `action` 全部来自 `apd module list --json` 的 v1.1 字段
 * （见 `docs/NEW-DOC-05` §3.1.1）。
 */
@Composable
private fun ModuleItem(
    module: ModuleInfo,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onUninstall: () -> Unit,
    onUndoUninstall: () -> Unit,
    onRunAction: () -> Unit,
) {
    val secondaryContainer = colorScheme.secondaryContainer.copy(alpha = 0.8f)
    val metaBg = colorScheme.tertiaryContainer.copy(alpha = 0.6f)
    val metaTint = colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
    val actionIconTint = colorScheme.onSurface.copy(alpha = if (isInDarkTheme()) 0.7f else 0.9f)
    // 卸载已排期 → 整行划掉；这是唯一正确判据（v1.0 的 install_status 恒为空串）。
    val textDecoration = if (module.strikethrough) TextDecoration.LineThrough else null
    val hasDescription = module.description.isNotBlank()
    val maxLinesLimit = LocalModuleDescriptionMaxLines.current
    var expanded by rememberSaveable(module.id) { mutableStateOf(false) }
    val badges = buildList {
        if (module.metamodule) add("META" to (metaBg to metaTint))
    }

    Card(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
        insideMargin = PaddingValues(16.dp),
        onClick = if (hasDescription) {
            { expanded = !expanded }
        } else {
            null
        },
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 4.dp),
            ) {
                // 名称 + 徽章同一行：用 SubcomposeLayout 让徽章紧贴名称文字末尾（KSU 同款做法）。
                ModuleTitleRow(
                    module = module,
                    textDecoration = textDecoration,
                    badges = badges,
                )
                Text(
                    text = "版本: ${module.version}",
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp),
                    fontWeight = FontWeight(550),
                    color = colorScheme.onSurfaceVariantSummary,
                    textDecoration = textDecoration,
                )
                Text(
                    text = "作者: ${module.author}",
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 1.dp),
                    fontWeight = FontWeight(550),
                    color = colorScheme.onSurfaceVariantSummary,
                    textDecoration = textDecoration,
                )
            }
            Switch(
                enabled = enabled && !module.updatePending,
                checked = module.enabled,
                onCheckedChange = { if (it != module.enabled) onToggle(it) },
            )
        }

        if (hasDescription) {
            ExpandableDescriptionText(
                text = module.description,
                expanded = expanded,
                maxLinesLimit = maxLinesLimit,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                fontSize = 14.sp,
                color = colorScheme.onSurfaceVariantSummary,
                textDecoration = textDecoration,
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            thickness = 0.5.dp,
            color = colorScheme.outline.copy(alpha = 0.5f),
        )

        Row {
            // 左侧动作与 KSU `ModuleItem` 的 AnimatedVisibility 条件一致：启用、未排期卸载、
            // 未处于更新/待重启态，且后端确实提供了 action 脚本才显示。KSU 在没有 WebUI/更新
            // 按钮时会在播放图标旁显示「执行」文字，这里同样保留。
            if (module.enabled && !module.removePending && !module.updatePending && module.hasAction) {
                IconButton(
                    minHeight = 35.dp,
                    minWidth = 35.dp,
                    onClick = onRunAction,
                    backgroundColor = secondaryContainer,
                    enabled = enabled,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            modifier = Modifier.size(20.dp),
                            imageVector = MiuixIcons.Symbol.Play.toImageVector(),
                            tint = actionIconTint,
                            contentDescription = "执行",
                        )
                        Text(
                            modifier = Modifier.padding(start = 3.dp, end = 4.dp),
                            text = "执行",
                            color = actionIconTint,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (module.removePending) {
                IconButton(
                    minHeight = 35.dp,
                    minWidth = 35.dp,
                    onClick = onUndoUninstall,
                    backgroundColor = secondaryContainer,
                    enabled = enabled,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            modifier = Modifier.size(20.dp),
                            imageVector = MiuixIcons.Symbol.Undo.toImageVector(),
                            tint = actionIconTint,
                            contentDescription = null,
                        )
                        Text(
                            modifier = Modifier.padding(start = 4.dp, end = 3.dp),
                            text = "撤销",
                            color = actionIconTint,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp,
                        )
                    }
                }
            } else {
                IconButton(
                    minHeight = 35.dp,
                    minWidth = 35.dp,
                    onClick = onUninstall,
                    backgroundColor = secondaryContainer,
                    enabled = enabled,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            modifier = Modifier.size(20.dp),
                            imageVector = MiuixIcons.Symbol.Delete.toImageVector(),
                            tint = actionIconTint,
                            contentDescription = null,
                        )
                        Text(
                            modifier = Modifier.padding(start = 4.dp, end = 3.dp),
                            text = "卸载",
                            color = actionIconTint,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 名称行：`SubcomposeLayout` 让徽章依次贴在名称文字末尾（KSU 原实现同名逻辑）。
 *
 * 支持多个徽章（META / 待重启 / 待删除）：先全部测量，再按 [badges] 顺序逐个
 * `placeRelative`。宽度不够时名称自身换行压缩（`nameMax` 扣除全部徽章宽度）。
 */
@Composable
private fun ModuleTitleRow(
    module: ModuleInfo,
    textDecoration: TextDecoration?,
    badges: List<Pair<String, Pair<Color, Color>>>,
) {
    var nameTextLayout: androidx.compose.ui.text.TextLayoutResult? = null
    SubcomposeLayout { constraints ->
        val spacingPx = 6.dp.roundToPx()
        val badgePlaceables = badges.mapIndexed { index, (label, colors) ->
            subcompose("badge-$index") {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    color = colors.second,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.first)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    fontWeight = FontWeight(750),
                    maxLines = 1,
                    softWrap = false,
                )
            }.first().measure(LayoutConstraints(0, constraints.maxWidth, 0, constraints.maxHeight))
        }

        val reserved = badgePlaceables.sumOf { it.width } +
            spacingPx * badgePlaceables.size
        val nameMax = (constraints.maxWidth - reserved).coerceAtLeast(0)
        val namePlaceable = subcompose("name") {
            Text(
                text = module.name,
                fontSize = 17.sp,
                fontWeight = FontWeight(550),
                color = colorScheme.onSurface,
                textDecoration = textDecoration,
                onTextLayout = { nameTextLayout = it },
            )
        }.first().measure(
            LayoutConstraints(constraints.minWidth, nameMax, constraints.minHeight, constraints.maxHeight),
        )

        val width = (namePlaceable.width + reserved).coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = maxOf(
            namePlaceable.height,
            badgePlaceables.maxOfOrNull { it.height } ?: 0,
        )
        layout(width, height) {
            namePlaceable.placeRelative(0, 0)
            var cursorX = nameTextLayout?.let { layoutRes ->
                val last = (layoutRes.lineCount - 1).coerceAtLeast(0)
                layoutRes.getLineRight(last).toInt()
            } ?: namePlaceable.width
            badgePlaceables.forEach { placeable ->
                cursorX += spacingPx
                placeable.placeRelative(cursorX, (height - placeable.height) / 2)
                cursorX += placeable.width
            }
        }
    }
}

/** 描述文本：折叠 N 行 / 展开全文，高度用 Animatable 平滑过渡（KSU `ExpandableDescriptionText`）。 */
@Composable
private fun ExpandableDescriptionText(
    text: String,
    expanded: Boolean,
    maxLinesLimit: Int,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
) {
    val progress = remember(text) { Animatable(if (expanded) 1f else 0f) }
    var canExpand by remember { mutableStateOf(true) }

    LaunchedEffect(expanded) {
        val target = if (expanded) 1f else 0f
        if (progress.targetValue != target) {
            val spec = if (expanded) {
                tween<Float>(durationMillis = 280, easing = FastOutSlowInEasing)
            } else {
                tween<Float>(durationMillis = 320, easing = FastOutSlowInEasing)
            }
            progress.animateTo(target, animationSpec = spec)
        }
    }

    SubcomposeLayout(modifier = modifier.clipToBounds()) { constraints ->
        val collapsedPlaceable = subcompose("collapsed") {
            Text(
                text = text,
                color = color,
                fontSize = fontSize,
                textDecoration = textDecoration,
                maxLines = maxLinesLimit,
                overflow = TextOverflow.Ellipsis,
            )
        }.first().measure(constraints)

        val expandedPlaceable = subcompose("expanded") {
            Text(
                text = text,
                color = color,
                fontSize = fontSize,
                textDecoration = textDecoration,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
            )
        }.first().measure(constraints)

        val collapsedHeight = collapsedPlaceable.height
        val expandedHeight = expandedPlaceable.height
        val canExpandNow = expandedHeight > collapsedHeight
        if (canExpand != canExpandNow) canExpand = canExpandNow

        if (!canExpandNow) {
            val width = collapsedPlaceable.width.coerceIn(constraints.minWidth, constraints.maxWidth)
            val height = collapsedHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(width, height) { collapsedPlaceable.place(0, 0) }
        } else {
            val currentProgress = progress.value
            val currentHeight = (collapsedHeight + (expandedHeight - collapsedHeight) * currentProgress)
                .roundToInt()
                .coerceIn(constraints.minHeight, constraints.maxHeight)
            val placeableToUse = if (currentProgress == 0f) collapsedPlaceable else expandedPlaceable
            val width = placeableToUse.width.coerceIn(constraints.minWidth, constraints.maxWidth)
            layout(width, currentHeight) { placeableToUse.place(0, 0) }
        }
    }
}

// ---------------------------------------------------------------- 详情页

/**
 * 模块详情（KSU `ModuleMiuix` 详情页的等价物）：
 * 头部信息卡 + 操作卡（启用/禁用、卸载）+ 契约字段卡。
 */
@Composable
private fun ModuleDetailPager(
    module: ModuleInfo,
    enabled: Boolean,
    onBack: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onUninstall: () -> Unit,
    onUndoUninstall: () -> Unit,
    onRunAction: () -> Unit,
) {
    val context = LocalContext.current
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)

    Scaffold(
        topBar = {
            val overlap = rememberTopBarOverlap(listState, scrollBehavior)
            GlassTopAppBar(
                contentModifier = Modifier.miuixPageTopBarInsets(),
                defaultWindowInsetsPadding = false,
                expandable = !shouldShowSplitPane(),
                titleAlpha = LocalRailTitleAlpha.current,
                centerObstructionStart = LocalRailCenterObstructionStart.current(),
                backdrop = backdrop,
                progressiveBlur = true,
                title = module.name,
                navigationIcon = {
                    GlassIconButton(onClick = onBack) {
                        Icon(
                            modifier = Modifier.size(28.dp),
                            imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                            tint = colorScheme.onSurface,
                            contentDescription = "返回模块列表",
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                isContentScrolled = overlap.value,
                backgroundAlpha = { if (overlap.value) 1f else 0f },
            )
        },
        popupHost = {},
        contentWindowInsets = miuixPageHorizontalInsets(),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = innerPadding.verticalOnly().withContentPadding(extraTop = 6.dp, bottom = 24.dp),
                overscrollEffect = null,
            ) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ModuleIcon(size = 48.dp)
                            Column(modifier = Modifier.padding(start = 12.dp)) {
                                Text(
                                    text = module.name,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.onSurface,
                                )
                                Text(
                                    text = "版本 ${module.version}（code ${module.versionCode}）· ${module.author}",
                                    fontSize = 13.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = if (module.enabled) "已启用" else "已禁用",
                                        fontSize = 13.sp,
                                        color = if (module.enabled) colorScheme.primary else colorScheme.onSurfaceVariantSummary,
                                    )
                                    if (module.metamodule) {
                                        Spacer(Modifier.size(6.dp))
                                        StatusTag(
                                            label = "META",
                                            backgroundColor = colorScheme.tertiaryContainer,
                                            contentColor = colorScheme.onTertiaryContainer,
                                        )
                                    }
                                    if (module.updatePending) {
                                        Spacer(Modifier.size(6.dp))
                                        StatusTag(
                                            label = "待重启",
                                            backgroundColor = colorScheme.tertiaryContainer,
                                            contentColor = colorScheme.onTertiaryContainer,
                                        )
                                    }
                                    if (module.removePending) {
                                        Spacer(Modifier.size(6.dp))
                                        StatusTag(
                                            label = "待删除",
                                            backgroundColor = colorScheme.errorContainer,
                                            contentColor = colorScheme.onErrorContainer,
                                        )
                                    }
                                }
                            }
                        }
                        if (module.description.isNotBlank()) {
                            Text(
                                text = module.description,
                                fontSize = 14.sp,
                                color = colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            )
                        }
                    }
                }
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        SwitchPreference(
                            title = "启用模块",
                            summary = "启用/禁用由 AP 用户态处理，通常在下次重启后生效",
                            checked = module.enabled,
                            onCheckedChange = onToggle,
                            enabled = enabled,
                        )
                        if (module.hasAction) {
                            ArrowPreference(
                                title = "运行 action",
                                summary = "执行模块自带的 action.sh（或 <id>.lua），输出会追加到日志",
                                startAction = {
                                    Icon(
                                        imageVector = MiuixIcons.Symbol.Play.toImageVector(),
                                        contentDescription = null,
                                        tint = colorScheme.primary,
                                        modifier = Modifier
                                            .padding(end = 12.dp)
                                            .size(24.dp),
                                    )
                                },
                                onClick = { if (enabled) onRunAction() },
                                enabled = enabled,
                            )
                        }
                        if (module.removePending) {
                            ArrowPreference(
                                title = "撤销卸载",
                                summary = "已排期删除（重启后生效）；撤销后模块继续保留",
                                startAction = {
                                    Icon(
                                        imageVector = MiuixIcons.Symbol.Undo.toImageVector(),
                                        contentDescription = null,
                                        tint = colorScheme.primary,
                                        modifier = Modifier
                                            .padding(end = 12.dp)
                                            .size(24.dp),
                                    )
                                },
                                onClick = { if (enabled) onUndoUninstall() },
                                enabled = enabled,
                            )
                        } else {
                            ArrowPreference(
                                title = "卸载模块",
                                summary = "写入 remove 标志，实际删除在下次开机时完成",
                                startAction = {
                                    Icon(
                                        imageVector = MiuixIcons.Symbol.Delete.toImageVector(),
                                        contentDescription = null,
                                        tint = colorScheme.error,
                                        modifier = Modifier
                                            .padding(end = 12.dp)
                                            .size(24.dp),
                                    )
                                },
                                onClick = { if (enabled) onUninstall() },
                                enabled = enabled,
                            )
                        }
                    }
                }
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "模块信息",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = colorScheme.onSurface,
                            )
                            InfoLine("id", module.id, monospace = true)
                            InfoLine("version", module.version)
                            InfoLine("versionCode", module.versionCode)
                            InfoLine("author", module.author)
                            InfoLine("enabled", module.enabled.toString())
                            InfoLine("update_pending", module.updatePending.toString())
                            InfoLine("remove", module.removePending.toString())
                            InfoLine("metamodule", module.metamodule.toString())
                            InfoLine("action", module.hasAction.toString())
                            if (module.installStatus.isNotBlank()) {
                                InfoLine("install_status", module.installStatus)
                            }
                            TextButton(
                                text = "复制 id",
                                onClick = { context.copyToClipboard("模块 id", module.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 小组件

/** 模块图标：后端暂无图标字段，用统一 Symbol 图标占位。 */
@Composable
private fun ModuleIcon(size: Dp = 44.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .background(colorScheme.secondaryContainer.copy(alpha = 0.8f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = MiuixIcons.Symbol.OuterScreenApps.toImageVector(),
            contentDescription = null,
            tint = colorScheme.onSecondaryContainer,
            modifier = Modifier.size(size * 0.55f),
        )
    }
}

@Composable
private fun InfoLine(label: String, value: String, monospace: Boolean = false) {
    Column(modifier = Modifier.padding(vertical = 3.dp)) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = value,
            fontSize = 14.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            color = colorScheme.onSurface,
        )
    }
}

@Composable
private fun InstallResultCard(
    installing: Boolean,
    zipName: String?,
    error: String?,
    raw: String?,
    onCopyRaw: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    icon: ImageVector = MiuixIcons.Symbol.SystemUpdate.toImageVector(),
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(
            color = colorScheme.surfaceContainer,
            contentColor = colorScheme.onSurface,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colorScheme.onSurface,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .size(20.dp),
                )
                Text(
                    text = title ?: when {
                        installing -> "正在安装模块…（最多 300s）"
                        error != null -> "安装失败"
                        else -> "安装结果"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onSurface,
                )
            }
            zipName?.let {
                Text(
                    text = "模块包：$it",
                    fontSize = 12.sp,
                    color = colorScheme.onSurfaceVariantSummary,
                )
            }
            if (installing) {
                Text(
                    text = "请保持 App 在前台；失败会保留原始输出。",
                    fontSize = 12.sp,
                    color = colorScheme.onSurfaceVariantSummary,
                )
            }
            error?.let {
                Text(text = it, fontSize = 13.sp, color = colorScheme.error)
            }
            raw?.let {
                Spacer(Modifier.height(6.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = it,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    )
                }
                TextButton(text = "复制原始输出", onClick = onCopyRaw)
            }
        }
    }
}

/** 空态：大图标 + 文案（搜索无结果与「没有安装模块」用不同文案）。 */
@Composable
private fun EmptyState(searchEmpty: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .background(colorScheme.surfaceContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MiuixIcons.Symbol.OuterScreenApps.toImageVector(),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.size(40.dp),
            )
        }
        Text(
            text = if (searchEmpty) "没有匹配的模块" else "尚未安装任何模块",
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = colorScheme.onSurface,
        )
        Text(
            text = if (searchEmpty) {
                "换个关键词试试；搜索覆盖名称 / id / 作者 / 描述"
            } else {
                "点击右下角「+」选择模块 zip 安装；AP 未部署前安装入口不可用"
            },
            fontSize = 13.sp,
            color = colorScheme.onSurfaceVariantSummary,
        )
    }
}

// ---------------------------------------------------------------- 工具

/**
 * 搜索过滤 + 排序（纯客户端计算）。
 *
 * 排序逐行对齐 KSU `ModuleViewModel.moduleComparator`：
 * 1. 已启用的元模块永远第一；
 * 2. 两个开关都开时按「启用且可执行 → 启用 → 可执行 → 其他」四档；
 * 3. 只开一个时按对应布尔分两档；都不开时同档；
 * 4. 可执行优先时第二键仍把可执行排前，最后按 id 的本地化字典序。
 *
 * KSU 的「可执行」= hasWebUi || hasActionScript；SPROOT 后端不下发 webui，故映射为 hasAction。
 */
private fun filterAndSort(
    modules: List<ModuleInfo>,
    query: String,
    sortEnabledFirst: Boolean,
    sortActionFirst: Boolean,
): List<ModuleInfo> {
    val q = query.trim().lowercase()
    val filtered = if (q.isEmpty()) {
        modules
    } else {
        modules.filter { module ->
            module.name.lowercase().contains(q) ||
                module.id.lowercase().contains(q) ||
                module.author.lowercase().contains(q) ||
                module.description.lowercase().contains(q)
        }
    }
    val collator = Collator.getInstance(Locale.getDefault())
    return filtered.sortedWith(
        compareBy<ModuleInfo> {
            val executable = it.hasAction
            when {
                it.metamodule && it.enabled -> 0
                sortEnabledFirst && sortActionFirst -> when {
                    it.enabled && executable -> 1
                    it.enabled -> 2
                    executable -> 3
                    else -> 4
                }
                sortEnabledFirst -> if (it.enabled) 1 else 2
                sortActionFirst -> if (executable) 1 else 2
                else -> 1
            }
        }
            .thenBy { if (sortActionFirst) !it.hasAction else false }
            .thenBy(collator) { it.id },
    )
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) cursor.getString(index) else null
        } else {
            null
        }
    }
}.getOrNull()
