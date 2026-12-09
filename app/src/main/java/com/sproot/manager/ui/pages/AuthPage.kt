package com.sproot.manager.ui.pages

import android.graphics.drawable.Drawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproot.manager.core.ApdClient
import com.sproot.manager.core.AppLog
import com.sproot.manager.core.AuthApp
import com.sproot.manager.core.AuthLogEntry
import com.sproot.manager.core.AuthRepository
import com.sproot.manager.core.AuthState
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
import com.sproot.manager.ui.theme.isInDarkTheme
import com.sproot.manager.ui.util.LocalPageBackdrop
import com.sproot.manager.ui.util.UiPrefs
import com.sproot.manager.ui.util.horizontalOnly
import com.sproot.manager.ui.util.overScrollTopAppBar
import com.sproot.manager.ui.util.rememberBlurBackdrop
import com.sproot.manager.ui.util.rememberTopBarOverlap
import com.sproot.manager.ui.util.shouldShowSplitPane
import com.sproot.manager.ui.util.verticalOnly
import com.sproot.manager.ui.util.withContentPadding
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberPullToRefreshState
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.glassSearchBarTransition
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Error1
import top.yukonga.miuix.kmp.icon.symbol.Filter
import top.yukonga.miuix.kmp.icon.symbol.Lock
import top.yukonga.miuix.kmp.icon.symbol.MoreCircle
import top.yukonga.miuix.kmp.icon.symbol.Notes
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 授权管理页 —— 版式逐层照抄 KernelSU `ui/screen/superuser/SuperUserMiuix.kt`：
 *
 * ```
 * Box
 *  ├─ Scaffold(GlassTopAppBar ← 左：审计日志；右：搜索 / 排序 / 更多)
 *  │   └─ PullToRefresh
 *  │       └─ LazyColumn
 *  │           ├─ GroupItem 卡             ← 图标 48dp + 分组名 + 标识 + 右侧标签 + Chevron
 *  │           └─ AnimatedVisibility       ← 同 uid 多包展开后的 SimpleAppItem 列表
 *  └─ searchStatus.SearchPager             ← GlassScreenSearch 搜索层（下拉刷新之上）
 * ```
 *
 * 相对 KernelSU 的映射：
 *  - KSU `SuperUserViewModel` + `uiState.groupedApps` → SPRoot 用 [AuthRepository.unifiedList]
 *    一次性拉全量（PM 枚举 + apd 授权态合并），页面内按 uid 分组、按 [AuthSortType] 排序；
 *  - KSU 的 `AppSortType.{NAME, PACKAGE_NAME, INSTALL_TIME, UPDATE_TIME}` → SPRoot 没有安装时间
 *    字段，改为 `NAME / STATE / UID` 三种（行为等价，只是维度换成实际有的数据）；
 *  - KSU 的 `showSystemApps` → SPRoot 同样提供（「更多」菜单里的「显示系统应用」，落
 *    [com.sproot.manager.ui.util.UiPrefs]），但语义不同：SPRoot 默认只**枚举用户应用**，
 *    打开后连系统应用一起枚举（KSU 是默认枚举全部后过滤，两者最终可见集合一致）；
 *    已授权 / 带 exclude 标记的系统应用**不受该开关影响**，始终可见 —— 否则撤不掉授权；
 *  - KSU 的 `showOnlyPrimaryUserApps` → **不移植**：apd 与 SPRoot 都不区分多用户（无 `userIds`），
 *    该开关只有在 `userIds.size > 1` 时 KSU 才显示，SPRoot 里永远是空操作。
 *  - KSU 的 `actions.onOpenSulog`（独立 SU 日志页）→ SPRoot 用同文件内的 [AuthLogPager]
 *    二级页承接（`apd auth log --json`），不额外造路由。
 */
@Composable
fun AuthPager(
    bottomInnerPadding: Dp = 0.dp,
    isCurrentPage: Boolean = true,
) {
    val context = LocalContext.current

    // 分层铁律（NEW-DOC-01 §3.1）：组合期不碰 Keystore、不起进程。
    // getOrCreateRootKey() 会进 Keystore（首次可能生成/迁移密钥），ApdClient.status() 会做 ELF 探测，
    // 两者都不能在组合期同步执行。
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

    var snapshot by remember { mutableStateOf<AuthRepository.UnifiedResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var searchStatus by remember { mutableStateOf(SearchStatus(label = "搜索应用")) }
    var sortType by remember {
        mutableStateOf(
            AuthSortType.entries.firstOrNull { it.name == UiPrefs.loadAuthSortName(context) }
                ?: AuthSortType.NAME,
        )
    }
    var sortReversed by remember { mutableStateOf(UiPrefs.loadAuthSortReversed(context)) }
    var filter by remember {
        mutableStateOf(
            AuthFilter.entries.firstOrNull { it.name == UiPrefs.loadAuthFilterName(context) }
                ?: AuthFilter.ALL,
        )
    }
    var detail by remember { mutableStateOf<AuthApp?>(null) }
    var showLog by remember { mutableStateOf(false) }
    var actionMsg by remember { mutableStateOf<String?>(null) }
    var showRevokeConfirm by remember { mutableStateOf(false) }
    // 「更多」菜单里的系统应用开关（KSU `superuserShowSystemApps`）。改动会触发一次重新枚举，
    // 所以它必须在 load() 之前声明，且被 load() 读到的值走 rememberUpdatedState 避免闭包陈旧。
    var showSystemApps by remember { mutableStateOf(UiPrefs.loadAuthShowSystemApps(context)) }
    val latestShowSystemApps = rememberUpdatedState(showSystemApps)

    val scrollBehavior = MiuixScrollBehavior()
    val lazyListState = rememberLazyListState()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)

    fun load() {
        if (loading) return
        loading = true
        Thread {
            val r = runCatching {
                AuthRepository.unifiedList(context, key, includeSystemApps = latestShowSystemApps.value)
            }.getOrElse {
                AuthRepository.UnifiedResult(
                    ok = false,
                    authOk = false,
                    message = "读取授权列表异常：${it.javaClass.simpleName}: ${it.message}",
                    apps = emptyList(),
                )
            }
            snapshot = r
            loading = false
            if (!r.authOk) AppLog.error("Auth", "授权状态读取失败：${r.message}")
        }.start()
    }

    // key 仍在 IO 线程解析时不拉列表：否则会带着 null key 白跑一次 apd。
    LaunchedEffect(isCurrentPage, probed, refreshTick) {
        if (isCurrentPage && probed && (snapshot == null || refreshTick > 0)) load()
    }

    // 把「待授权」数量喂给底栏/侧栏角标。按 uid 去重（apd 按 uid 授权，同一 uid 可能多包）。
    // 只统计 ASK：SPRoot 的默认态就是 ask，新装应用首次请求 root 会被拒并留下一条 ask 记录，
    // 这个数字正好等于「用户该去处理几条」。
    val badgeReporter = LocalNavigationBadgeReporter.current
    val pendingAuthCount = remember(snapshot) {
        snapshot?.apps?.asSequence()
            ?.filter { it.state == AuthState.ASK }
            ?.map { it.uid }
            ?.distinct()
            ?.count()
            ?: 0
    }
    LaunchedEffect(badgeReporter, pendingAuthCount) {
        badgeReporter?.reportPendingAuthCount(pendingAuthCount)
    }

    /** 本地更新某 uid 的状态（乐观更新，失败时 load() 回滚）。 */
    fun applyState(uid: Int, state: AuthState) {
        snapshot = snapshot?.let { current ->
            current.copy(apps = current.apps.map { if (it.uid == uid) it.copy(state = state) else it })
        }
        detail = detail?.takeIf { it.uid == uid }?.copy(state = state) ?: detail
    }

    fun toggle(app: AuthApp, allow: Boolean) {
        val target = if (allow) AuthState.ALLOW else AuthState.DENY
        // 同一 uid 下的所有包一起改：apd 是按 uid 授权的，只改一个会立刻被下一轮 load 纠正。
        val uid = app.uid
        snapshot = snapshot?.let { current ->
            current.copy(
                apps = current.apps.map {
                    if (it.uid == uid) it.copy(state = target) else it
                },
            )
        }
        Thread {
            val r = if (allow) {
                AuthRepository.setState(context, key, uid, AuthState.ALLOW)
            } else {
                AuthRepository.revoke(context, key, uid)
            }
            actionMsg = r.message
            if (!r.ok) load()
        }.start()
    }

    /** 切换「排除模块影响」。与三态授权正交：只改 exclude 列，不动 state。 */
    fun setExclude(app: AuthApp, exclude: Boolean) {
        val uid = app.uid
        snapshot = snapshot?.let { current ->
            current.copy(apps = current.apps.map { if (it.uid == uid) it.copy(exclude = exclude) else it })
        }
        detail = detail?.takeIf { it.uid == uid }?.copy(exclude = exclude) ?: detail
        Thread {
            val r = AuthRepository.setExclude(context, key, uid, exclude)
            actionMsg = r.message
            if (!r.ok) load()
        }.start()
    }

    // ---------------- 审计日志页（二级页） ----------------
    if (showLog) {
        BackHandler(enabled = true) { showLog = false }
        AuthLogPager(superKey = key, onBack = { showLog = false })
        return
    }

    // ---------------- 详情页（二级页） ----------------
    val currentDetail = detail
    if (currentDetail != null) {
        BackHandler(enabled = true) { detail = null }
        AuthDetailPager(
            app = currentDetail,
            onBack = { detail = null },
            onSetState = { state ->
                applyState(currentDetail.uid, state)
                Thread {
                    val r = AuthRepository.setState(context, key, currentDetail.uid, state)
                    actionMsg = r.message
                    if (!r.ok) load()
                }.start()
            },
            onOpenLog = { showLog = true },
            onSetExclude = { setExclude(currentDetail, it) },
        )
        ConfirmDialog(
            show = showRevokeConfirm,
            title = "撤销授权",
            message = "将「${currentDetail.label}」置为「拒绝」：之后该应用的提权请求会被直接拒绝。",
            confirmText = "撤销",
            onConfirm = {
                showRevokeConfirm = false
                applyState(currentDetail.uid, AuthState.DENY)
                Thread {
                    val r = AuthRepository.revoke(context, key, currentDetail.uid)
                    actionMsg = r.message
                    if (!r.ok) load()
                }.start()
            },
            onDismiss = { showRevokeConfirm = false },
        )
        return
    }

    val apps = snapshot?.apps.orEmpty()
    val query = searchStatus.searchText

    // 筛选 + 搜索 → 按 uid 分组 → 排序。全部走 remember，避免每帧重算。
    val visibleGroups = remember(apps, query, filter, sortType, sortReversed) {
        val q = query.trim().lowercase()
        sortGroups(
            groups = groupApps(
                apps.asSequence()
                    .filter { app ->
                        when (filter) {
                            AuthFilter.ALL -> true
                            AuthFilter.ALLOWED -> app.state == AuthState.ALLOW
                            AuthFilter.UNAUTHORIZED -> app.state != AuthState.ALLOW
                        }
                    }
                    .filter { app ->
                        q.isEmpty() ||
                            app.label.lowercase().contains(q) ||
                            app.packageName.lowercase().contains(q) ||
                            app.uid.toString() == q
                    }
                    .toList(),
            ),
            type = sortType,
            reversed = sortReversed,
        )
    }

    // 搜索层用的结果：同样的分组，但不套 filter（搜索时按全量找）。
    val searchGroups = remember(apps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            emptyList()
        } else {
            sortGroups(
                groups = groupApps(
                    apps.filter { app ->
                        app.label.lowercase().contains(q) ||
                            app.packageName.lowercase().contains(q) ||
                            app.uid.toString() == q
                    },
                ),
                type = sortType,
                reversed = sortReversed,
            )
        }
    }

    val expandedUids = remember { mutableStateOf(setOf<Int>()) }
    val searchExpandedUids = remember { mutableStateOf(setOf<Int>()) }
    LaunchedEffect(searchGroups) {
        searchExpandedUids.value = searchGroups.filter { it.apps.size > 1 }.map { it.uid }.toSet()
    }

    val latestGroups = rememberUpdatedState(visibleGroups)
    val latestRefreshing = rememberUpdatedState(loading)

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            modifier = searchStatus.searchPageModifier(),
            topBar = {
                val overlap = rememberTopBarOverlap(lazyListState, scrollBehavior)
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
                    title = "授权",
                    navigationIcon = {
                        GlassIconButton(onClick = { showLog = true }) {
                            Icon(
                                modifier = Modifier.size(28.dp),
                                imageVector = MiuixIcons.Symbol.Notes.toImageVector(),
                                tint = colorScheme.onSurface,
                                contentDescription = "审计日志",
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
                                AuthSortType.entries.forEach { type ->
                                    GlassPopupItem(
                                        text = type.label,
                                        selected = sortType == type,
                                        onClick = {
                                            sortType = type
                                            UiPrefs.saveAuthSortName(context, type.name)
                                            dismiss()
                                        },
                                    )
                                }
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                                    thickness = 1.5.dp,
                                )
                                GlassPopupItem(
                                    text = "反向排序",
                                    selected = sortReversed,
                                    onClick = {
                                        sortReversed = !sortReversed
                                        UiPrefs.saveAuthSortReversed(context, sortReversed)
                                        dismiss()
                                    },
                                )
                            }
                            GlassMenuButton(
                                icon = MiuixIcons.Symbol.MoreCircle.toImageVector(),
                                contentDescription = "更多",
                            ) { dismiss ->
                                AuthFilter.entries.forEach { option ->
                                    GlassPopupItem(
                                        text = option.label,
                                        selected = filter == option,
                                        onClick = {
                                            filter = option
                                            UiPrefs.saveAuthFilterName(context, option.name)
                                            dismiss()
                                        },
                                    )
                                }
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                                    thickness = 1.5.dp,
                                )
                                GlassPopupItem(
                                    text = "显示系统应用",
                                    selected = showSystemApps,
                                    onClick = {
                                        showSystemApps = !showSystemApps
                                        UiPrefs.saveAuthShowSystemApps(context, showSystemApps)
                                        // 枚举范围变了 → 必须重新拉一次全量（切换前已缓存的结果不含系统应用）
                                        refreshTick++
                                        dismiss()
                                    },
                                )
                                GlassPopupItem(
                                    text = "重新读取",
                                    onClick = {
                                        refreshTick++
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
            popupHost = {},
            contentWindowInsets = miuixPageHorizontalInsets(),
        ) { innerPadding ->
            val contentPadding = innerPadding.verticalOnly().withContentPadding(extraTop = 6.dp)
            ScrollToTopOnChange(
                lazyListState,
                sortType,
                sortReversed,
                filter,
                query,
                refreshTick,
                isBusy = { latestRefreshing.value },
            ) { latestGroups.value }

            val pullToRefreshState = rememberPullToRefreshState()
            val refreshTexts = listOf("下拉刷新", "松开刷新", "正在刷新…", "刷新完成")

            PullToRefresh(
                modifier = (if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                    .padding(innerPadding.horizontalOnly()),
                isRefreshing = loading,
                pullToRefreshState = pullToRefreshState,
                onRefresh = {
                    refreshTick++
                    load()
                },
                refreshTexts = refreshTexts,
                contentPadding = contentPadding,
            ) {
                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier
                        .fillMaxHeight()
                        .scrollEndHaptic()
                        .overScrollTopAppBar(scrollBehavior)
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = contentPadding,
                    overscrollEffect = null,
                ) {
                    // 顶部提示（KSU 无对应卡片，SPRoot 必须告知默认授权语义）
                    if (snapshot == null || !probed) {
                        item { TopNotice("正在读取已安装应用…") }
                    } else {
                        snapshot?.takeIf { !it.authOk }?.let { failed ->
                            item {
                                TopNotice("授权状态读取失败（列表按全部未授权展示）：${failed.message}", error = true)
                            }
                        }
                        if (!apdReady) {
                            item {
                                TopNotice(
                                    "尚未部署 AP 守护（需先刷入修补后的镜像）：授权命令走 apd root-exec，" +
                                        "部署完成前开关只更新界面、不会真正生效",
                                )
                            }
                        }
                        item { TopNotice(AuthRepository.DEFAULT_STATE_NOTICE) }
                    }
                    actionMsg?.let { message ->
                        item {
                            Text(
                                text = message,
                                fontSize = 12.sp,
                                color = colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            )
                        }
                    }

                    if (!probed || (loading && apps.isEmpty())) {
                        item { CenterText("正在读取已安装应用…") }
                    } else if (visibleGroups.isEmpty()) {
                        item {
                            EmptyAuthState(
                                searchEmpty = query.isNotBlank() || filter != AuthFilter.ALL,
                            )
                        }
                    } else {
                        items(visibleGroups, key = { it.uid }, contentType = { "group" }) { group ->
                            val expanded = expandedUids.value.contains(group.uid)
                            Column {
                                GroupItem(
                                    group = group,
                                    onToggleExpand = {
                                        if (group.apps.size > 1) {
                                            expandedUids.value = if (expanded) {
                                                expandedUids.value - group.uid
                                            } else {
                                                expandedUids.value + group.uid
                                            }
                                        }
                                    },
                                    onToggleAllow = { allow -> toggle(group.primary, allow) },
                                    onOpenDetail = { detail = group.primary },
                                )
                                AnimatedVisibility(
                                    visible = expanded && group.apps.size > 1,
                                    enter = expandVertically() + fadeIn(),
                                    exit = shrinkVertically() + fadeOut(),
                                ) {
                                    Column {
                                        group.apps.forEach { app ->
                                            SimpleAppItem(app = app)
                                        }
                                        Spacer(Modifier.height(6.dp))
                                    }
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(bottomInnerPadding)) }
                }
            }
        }

        // ---------------- 搜索层 ----------------
        searchStatus.SearchPager(
            onSearchStatusChange = { searchStatus = it },
            defaultResult = { searchListState, searchPadding ->
                if (searchGroups.isEmpty() && query.isBlank()) {
                    LazyColumn(
                        state = searchListState,
                        contentPadding = searchPadding,
                        overscrollEffect = null,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        item {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "已授权应用",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                            )
                        }
                        items(
                            visibleGroups.filter { it.anyAllow },
                            key = { "recent-${it.uid}" },
                            contentType = { "recent-group" },
                        ) { group ->
                            Column {
                                GroupItem(
                                    group = group,
                                    onToggleExpand = {},
                                    onToggleAllow = { allow -> toggle(group.primary, allow) },
                                    onOpenDetail = { detail = group.primary },
                                )
                                AnimatedVisibility(
                                    visible = group.apps.size > 1,
                                    enter = expandVertically() + fadeIn(),
                                    exit = shrinkVertically() + fadeOut(),
                                ) {
                                    Column {
                                        group.apps.forEach { app ->
                                            SimpleAppItem(app = app)
                                        }
                                        Spacer(Modifier.height(6.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            },
        ) { searchListState, searchPadding ->
            LazyColumn(
                state = searchListState,
                contentPadding = searchPadding,
                overscrollEffect = null,
                modifier = Modifier.fillMaxSize(),
            ) {
                item { Spacer(Modifier.height(6.dp)) }
                if (searchGroups.isEmpty() && query.isNotBlank()) {
                    item { CenterText("没有匹配的应用") }
                }
                items(searchGroups, key = { "search-${it.uid}" }, contentType = { "group" }) { group ->
                    val expanded = searchExpandedUids.value.contains(group.uid)
                    Column {
                        GroupItem(
                            group = group,
                            onToggleExpand = {
                                if (group.apps.size > 1) {
                                    searchExpandedUids.value = if (expanded) {
                                        searchExpandedUids.value - group.uid
                                    } else {
                                        searchExpandedUids.value + group.uid
                                    }
                                }
                            },
                            onToggleAllow = { allow -> toggle(group.primary, allow) },
                            onOpenDetail = { detail = group.primary },
                        )
                        AnimatedVisibility(
                            visible = expanded && group.apps.size > 1,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            Column {
                                group.apps.forEach { app ->
                                    SimpleAppItem(app = app)
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 数据整形

/** 授权态筛选（KSU 用 `showSystemApps` 两个开关，SPRoot 改用三态筛选）。 */
private enum class AuthFilter(val label: String) {
    ALL("全部应用"),
    ALLOWED("已授权"),
    UNAUTHORIZED("未授权"),
}

/** 排序维度。KSU 有 `INSTALL_TIME` / `UPDATE_TIME`，SPRoot 的 [AuthApp] 没有这两个字段。 */
private enum class AuthSortType(val label: String) {
    NAME("按名称"),
    STATE("按授权状态"),
    UID("按 UID"),
}

/** 同 uid 的多包归一组（apd 按 uid 授权，UI 也必须按 uid 聚合）。 */
private data class AuthGroup(val uid: Int, val apps: List<AuthApp>) {
    val primary: AuthApp get() = apps.first()
    val label: String get() = primary.label
    val anyAllow: Boolean get() = apps.any { it.state == AuthState.ALLOW }
    val anyAsk: Boolean get() = apps.any { it.state == AuthState.ASK }
    val anyCustom: Boolean get() = apps.any { it.state == AuthState.DENY }
    val userId: Int get() = uid / 100000
}

private fun groupApps(apps: List<AuthApp>): List<AuthGroup> =
    apps.groupBy { it.uid }.map { (uid, list) -> AuthGroup(uid, list) }

private fun sortGroups(
    groups: List<AuthGroup>,
    type: AuthSortType,
    reversed: Boolean,
): List<AuthGroup> {
    val base = when (type) {
        AuthSortType.NAME -> groups.sortedBy { it.label.lowercase() }
        AuthSortType.STATE -> groups.sortedWith(
            compareByDescending<AuthGroup> { it.anyAllow }.thenBy { it.label.lowercase() },
        )
        AuthSortType.UID -> groups.sortedBy { it.uid }
    }
    return if (reversed) base.reversed() else base
}

// ---------------------------------------------------------------- 列表项

/**
 * 应用分组行（KSU `GroupItem` 版式）：图标 48dp + 名称/标识 + 右侧状态标签 + 右侧授权开关 + Chevron。
 *
 * KSU 在行尾只放 Chevron（授权开关在 AppProfile 详情里）；SPRoot 的授权粒度更粗（没有 AppProfile
 * 一层），因此把 root 开关放进行内，避免每次都要跳详情才能授权。
 */
@Composable
private fun GroupItem(
    group: AuthGroup,
    onToggleExpand: () -> Unit,
    onToggleAllow: (Boolean) -> Unit,
    onOpenDetail: () -> Unit,
) {
    val isInDark = isInDarkTheme()
    val allowBg = colorScheme.tertiaryContainer.copy(alpha = 0.6f)
    val denyBg = colorScheme.secondaryContainer.copy(alpha = 0.8f)
    val askBg = if (isInDark) Color.White.copy(alpha = 0.4f) else Color.Black.copy(alpha = 0.3f)
    val allowFg = colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
    val denyFg = colorScheme.onSecondaryContainer
    val askFg = if (isInDark) Color.Black.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.8f)

    val tags = remember(group.anyAllow, group.anyAsk, group.anyCustom, group.userId) {
        buildList {
            if (group.anyAllow) add(StatusMeta("ROOT", allowBg, allowFg))
            if (group.anyAsk) add(StatusMeta("ASK", askBg, askFg))
            if (group.userId != 0) add(StatusMeta("USER ${group.userId}", denyBg, denyFg))
        }
    }

    Card(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
        onClick = onOpenDetail,
        onLongPress = if (group.apps.size > 1) onToggleExpand else null,
        showIndication = true,
        insideMargin = PaddingValues(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIconImage(app = group.primary, size = 48.dp, modifier = Modifier.padding(end = 10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (group.apps.size > 1) "uid ${group.uid}" else group.primary.label,
                    modifier = Modifier.basicMarquee(),
                    fontWeight = FontWeight(550),
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = if (group.apps.size > 1) {
                        "共 ${group.apps.size} 个包"
                    } else {
                        group.primary.packageName
                    },
                    modifier = Modifier.basicMarquee(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight(550),
                    color = colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (tags.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(start = 10.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    tags.forEach { tag ->
                        StatusTag(
                            label = tag.label,
                            backgroundColor = tag.bg,
                            contentColor = tag.fg,
                        )
                    }
                }
            }
            Switch(
                checked = group.anyAllow,
                onCheckedChange = onToggleAllow,
                modifier = Modifier.padding(start = 10.dp),
            )
            val layoutDirection = LocalLayoutDirection.current
            Image(
                modifier = Modifier
                    .graphicsLayer {
                        if (layoutDirection == LayoutDirection.Rtl) scaleX = -1f
                    }
                    .padding(start = 6.dp)
                    .size(width = 10.dp, height = 16.dp),
                imageVector = MiuixIcons.Symbol.ChevronForward.toImageVector(),
                contentDescription = null,
                colorFilter = ColorFilter.tint(colorScheme.onSurfaceVariantActions),
            )
        }
    }
}

private data class StatusMeta(val label: String, val bg: Color, val fg: Color)

/** 同 uid 展开后的单包行（KSU `SimpleAppItem`）：左侧 6dp 色条 + 卡内 BasicComponent。 */
@Composable
private fun SimpleAppItem(app: AuthApp) {
    val matched = app.state == AuthState.ALLOW
    Row {
        Box(
            modifier = Modifier
                .padding(start = 12.dp)
                .width(6.dp)
                .height(24.dp)
                .align(Alignment.CenterVertically)
                .clip(RoundedCornerShape(16.dp))
                .background(if (matched) colorScheme.primary else colorScheme.primaryContainer),
        )
        Card(modifier = Modifier.padding(start = 6.dp, end = 12.dp, bottom = 6.dp)) {
            BasicComponent(
                title = app.label,
                summary = app.packageName,
                startAction = {
                    AppIconImage(
                        app = app,
                        size = 40.dp,
                        modifier = Modifier.padding(end = 2.dp),
                    )
                },
                insideMargin = PaddingValues(horizontal = 9.dp),
            )
        }
    }
}

/** 应用图标（KSU `AppIconImage` 版式）：自绘 Drawable → 解析不到回退首字母圆底。 */
@Composable
private fun AppIconImage(
    app: AuthApp,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val icon = app.icon
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        if (icon != null) {
            Image(
                painter = remember(icon) { DrawablePainter(icon) },
                contentDescription = app.label,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colorScheme.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = app.label.take(1).uppercase().ifBlank { "?" },
                    fontSize = (size.value * 0.42f).sp,
                    fontWeight = FontWeight(600),
                    color = colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

/** android Drawable → Compose Painter（不引 core-ktx / Coil；直接画 native canvas）。 */
private class DrawablePainter(private val drawable: Drawable) : Painter() {
    override val intrinsicSize: androidx.compose.ui.geometry.Size
        get() = androidx.compose.ui.geometry.Size(
            drawable.intrinsicWidth.coerceAtLeast(1).toFloat(),
            drawable.intrinsicHeight.coerceAtLeast(1).toFloat(),
        )

    override fun DrawScope.onDraw() {
        drawable.setBounds(0, 0, size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))
        drawIntoCanvas { canvas -> drawable.draw(canvas.nativeCanvas) }
    }
}

// ---------------------------------------------------------------- 详情页

/**
 * 授权详情（二级页，KSU `AppProfileMiuix` 的简化版）：
 * 应用信息卡 → 三态单选框卡 → 动作卡（审计日志 / 撤销）→ 契约字段卡。
 */
@Composable
private fun AuthDetailPager(
    app: AuthApp,
    onBack: () -> Unit,
    onSetState: (AuthState) -> Unit,
    onOpenLog: () -> Unit,
    onSetExclude: (Boolean) -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val lazyListState = rememberLazyListState()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)

    Scaffold(
        topBar = {
            val overlap = rememberTopBarOverlap(lazyListState, scrollBehavior)
            GlassTopAppBar(
                contentModifier = Modifier.miuixPageTopBarInsets(),
                defaultWindowInsetsPadding = false,
                expandable = !shouldShowSplitPane(),
                titleAlpha = LocalRailTitleAlpha.current,
                centerObstructionStart = LocalRailCenterObstructionStart.current(),
                backdrop = backdrop,
                progressiveBlur = true,
                title = app.label,
                navigationIcon = {
                    GlassIconButton(onClick = onBack) {
                        Icon(
                            modifier = Modifier.size(28.dp),
                            imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                            tint = colorScheme.onSurface,
                            contentDescription = "返回",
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
                state = lazyListState,
                modifier = Modifier
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = innerPadding.verticalOnly().withContentPadding(extraTop = 6.dp),
                overscrollEffect = null,
            ) {
                item {
                    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppIconImage(app = app, size = 56.dp)
                            Column(modifier = Modifier.padding(start = 12.dp)) {
                                Text(
                                    text = app.label,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.onSurface,
                                )
                                Text(
                                    text = app.packageName,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                                Text(
                                    text = "uid ${app.uid} · to_uid ${app.toUid}",
                                    fontSize = 12.sp,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }
                    }
                }
                item {
                    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Column(modifier = Modifier.padding(vertical = 6.dp)) {
                            AuthStateRow(
                                state = AuthState.ALLOW,
                                selected = app.state == AuthState.ALLOW,
                                hint = "允许该应用提权（apd root-exec 直接放行）",
                                onClick = { onSetState(AuthState.ALLOW) },
                            )
                            AuthStateRow(
                                state = AuthState.DENY,
                                selected = app.state == AuthState.DENY || app.state == AuthState.NONE,
                                hint = "拒绝提权请求（不弹窗，直接失败）",
                                onClick = { onSetState(AuthState.DENY) },
                            )
                            AuthStateRow(
                                state = AuthState.ASK,
                                selected = app.state == AuthState.ASK,
                                hint = "Phase 1 不可交互：daemon 挂起请求/弹窗回传未实现，当前等同「拒绝」；请改为允许或拒绝",
                                enabled = false,
                                onClick = { onSetState(AuthState.ASK) },
                            )
                        }
                    }
                }
                item {
                    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        SwitchPreference(
                            checked = app.exclude,
                            onCheckedChange = onSetExclude,
                            title = "排除模块影响",
                            summary = if (app.exclude) {
                                "该应用不挂载任何模块（Zygisk exclude 语义）；授权状态不受影响"
                            } else {
                                "当前会挂载已启用模块；打开后该应用看不到任何模块改动"
                            },
                        )
                    }
                }
                item {
                    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        ArrowPreference(
                            title = "审计日志",
                            summary = "查看 request / set_state / revoke 等事件（apd 只提供脱敏信息）",
                            onClick = onOpenLog,
                        )
                    }
                }
                item {
                    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "契约字段",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = colorScheme.onSurface,
                            )
                            InfoLine("state", app.state.wire)
                            InfoLine("package", app.packageName, monospace = true)
                            InfoLine("sctx", app.sctx.ifBlank { "—" })
                            InfoLine("exclude", app.exclude.toString())
                            InfoLine(
                                "last_grant_at",
                                if (app.lastGrantAt <= 0L) "—" else formatUnix(app.lastGrantAt),
                            )
                            InfoLine(
                                "last_deny_at",
                                if (app.lastDenyAt <= 0L) "—" else formatUnix(app.lastDenyAt),
                            )
                            InfoLine("request_count", app.requestCount.toString())
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun AuthStateRow(
    state: AuthState,
    selected: Boolean,
    hint: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = { if (enabled) onClick() },
        )
        Column(modifier = Modifier.padding(start = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = state.label,
                    fontSize = 15.sp,
                    color = if (enabled) colorScheme.onSurface else colorScheme.onSurfaceVariantSummary,
                )
                if (!enabled) {
                    Spacer(Modifier.size(6.dp))
                    StatusTag(
                        label = "Phase 1 不可交互",
                        backgroundColor = colorScheme.tertiaryContainer,
                        contentColor = colorScheme.onTertiaryContainer,
                    )
                }
            }
            Text(
                text = hint,
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

// ---------------------------------------------------------------- 审计日志页

@Composable
private fun AuthLogPager(superKey: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    var result by remember { mutableStateOf<AuthRepository.LogResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    // 点卡片看完整字段（KSU SulogDetailDialog 的对应物）。卡片里已经展示 event/decision/
    // uid/cmd_name/detail 摘要，但 detail 可能很长、iso 时间也常被省略号截断，故留整屏对话框。
    var selectedLog by remember { mutableStateOf<AuthLogEntry?>(null) }
    // 按事件类型筛选（空集 = 不过滤）。apd 的 auth log 不支持服务端过滤，故在客户端筛。
    var selectedEvents by remember { mutableStateOf(emptySet<String>()) }
    val scrollBehavior = MiuixScrollBehavior()
    val lazyListState = rememberLazyListState()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)

    LaunchedEffect(Unit) {
        if (loading || result != null) return@LaunchedEffect
        loading = true
        Thread {
            result = runCatching { AuthRepository.log(context, superKey) }.getOrElse {
                AuthRepository.LogResult(
                    ok = false,
                    message = "读取审计日志异常：${it.javaClass.simpleName}: ${it.message}",
                    entries = emptyList(),
                )
            }
            loading = false
        }.start()
    }

    val allEntries = result?.entries.orEmpty()
    val shownEntries = remember(allEntries, selectedEvents) {
        if (selectedEvents.isEmpty()) allEntries
        else allEntries.filter { it.event in selectedEvents }
    }

    Scaffold(
        topBar = {
            val overlap = rememberTopBarOverlap(lazyListState, scrollBehavior)
            GlassTopAppBar(
                contentModifier = Modifier.miuixPageTopBarInsets(),
                defaultWindowInsetsPadding = false,
                expandable = !shouldShowSplitPane(),
                titleAlpha = LocalRailTitleAlpha.current,
                centerObstructionStart = LocalRailCenterObstructionStart.current(),
                backdrop = backdrop,
                progressiveBlur = true,
                title = "审计日志",
                navigationIcon = {
                    GlassIconButton(onClick = onBack) {
                        Icon(
                            modifier = Modifier.size(28.dp),
                            imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                            tint = colorScheme.onSurface,
                            contentDescription = "返回",
                        )
                    }
                },
                // 事件筛选（照 KSU `SulogMiuix` 顶栏的 `GlassMenuButton(Filter, …)`）。
                // apd `auth log` 只有 `--limit`、没有按事件过滤的参数，所以筛选只能放客户端做：
                // 一次最多取 100 条、全在内存里，过滤不产生额外 IPC。
                actions = {
                    GlassMenuButton(
                        icon = MiuixIcons.Symbol.Filter.toImageVector(),
                        contentDescription = "按事件筛选",
                    ) { dismiss ->
                        AuthEventFilter.entries.forEach { option ->
                            GlassPopupItem(
                                text = eventLabel(option.wire),
                                selected = option.wire in selectedEvents,
                                onClick = {
                                    selectedEvents = if (option.wire in selectedEvents) {
                                        selectedEvents - option.wire
                                    } else {
                                        selectedEvents + option.wire
                                    }
                                    dismiss()
                                },
                            )
                        }
                        if (selectedEvents.isNotEmpty()) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                                thickness = 1.5.dp,
                            )
                            GlassPopupItem(
                                text = "显示全部事件",
                                onClick = {
                                    selectedEvents = emptySet()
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
        popupHost = {},
        contentWindowInsets = miuixPageHorizontalInsets(),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                state = lazyListState,
                modifier = Modifier
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = innerPadding.verticalOnly().withContentPadding(extraTop = 6.dp),
                overscrollEffect = null,
            ) {
                item {
                    WarningCard(
                        message = "日志只含 apd 提供的脱敏信息（无完整命令、无密钥）；" +
                            "cmd_name 是命令名，不展示完整参数",
                        level = WarningLevel.Notice,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                result?.takeIf { !it.ok }?.let { failed ->
                    item {
                        WarningCard(
                            message = "审计日志读取失败：${failed.message}",
                            level = WarningLevel.Error,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
                val entries = result?.entries.orEmpty()
                if (shownEntries.isEmpty() && !loading) {
                    item {
                        CenterText(
                            if (selectedEvents.isEmpty()) "暂无审计记录" else "当前筛选下没有记录",
                        )
                    }
                }
                items(shownEntries) { entry ->
                    AuthLogCard(entry = entry, onClick = { selectedLog = entry })
                }
                if (loading) {
                    item { CenterText("正在读取审计日志…") }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }

    AuthLogDetailDialog(
        show = selectedLog != null,
        entry = selectedLog,
        onDismiss = { selectedLog = null },
    )
}

/**
 * 单条审计日志的详情对话框（对照 KSU `sulog/SulogMiuix.kt` 的 `SulogDetailDialog`）。
 *
 * `lastEntry` 兜底是照抄 KSU 的必要动作：`GlassDialog` 关闭动画期间 `show` 已变 false、
 * `entry` 已被上层置 null，若不缓存最后一次值，对话框会在滑出过程中整块内容闪空。
 *
 * 内容包在 [SelectionContainer] 里，让用户能长按选中复制 `uid` / `cmd_name` 等字段 ——
 * 这些是排查授权问题时唯一要贴进 issue 的东西。
 */
@Composable
private fun AuthLogDetailDialog(show: Boolean, entry: AuthLogEntry?, onDismiss: () -> Unit) {
    var lastEntry by remember { mutableStateOf(entry) }
    if (entry != null) lastEntry = entry
    val display = lastEntry ?: return
    GlassDialog(
        backdrop = LocalPageBackdrop.current,
        show = show,
        title = display.iso.ifBlank { formatUnix(display.ts) },
        onDismissRequest = onDismiss,
        content = {
            Column {
                SelectionContainer(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = authLogDetailText(display),
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        color = colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.height(12.dp))
                GlassDialogButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onDismiss,
                    role = GlassDialogButtonRole.Primary,
                ) {
                    Text("知道了", style = MiuixTheme.textStyles.button)
                }
            }
        },
    )
}

/** 把一条日志拍平成 `键: 值` 多行文本；空字段显示 `—` 以免用户以为是漏渲染。 */
private fun authLogDetailText(entry: AuthLogEntry): String = buildString {
    append("事件：").append(eventLabel(entry.event)).append("（").append(entry.event).append("）\n")
    entry.decision?.let { append("判定：").append(decisionLabel(it)).append("（").append(it).append("）\n") }
    append("uid：").append(entry.uid).append('\n')
    entry.packageName?.let { append("包名：").append(it).append('\n') }
    append("状态：").append(entry.state ?: "—").append('\n')
    append("命令：").append(entry.cmdName ?: "—").append('\n')
    append("时间：").append(entry.iso.ifBlank { formatUnix(entry.ts) }).append('\n')
    append("详情：").append(entry.detail ?: "—").append('\n')
}

@Composable
private fun AuthLogCard(entry: AuthLogEntry, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        onClick = onClick,
        showIndication = true,
        insideMargin = PaddingValues(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusTag(
                label = eventLabel(entry.event),
                backgroundColor = colorScheme.secondaryContainer,
                contentColor = colorScheme.onSecondaryContainer,
            )
            entry.decision?.let { decision ->
                Spacer(Modifier.size(6.dp))
                val denied = decision == "deny" || decision == "ask_pending"
                StatusTag(
                    label = decisionLabel(decision),
                    backgroundColor = if (denied) colorScheme.errorContainer else colorScheme.primaryContainer,
                    contentColor = if (denied) colorScheme.onErrorContainer else colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = entry.iso.ifBlank { formatUnix(entry.ts) },
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariantSummary,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = entry.packageName ?: "uid=${entry.uid}",
            fontSize = 14.sp,
            fontWeight = FontWeight(550),
            color = colorScheme.onSurface,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = buildString {
                append("uid ").append(entry.uid)
                if (!entry.cmdName.isNullOrBlank()) append(" · cmd ").append(entry.cmdName)
                entry.state?.let { append(" · state ").append(it) }
                entry.detail?.let { append(" · ").append(it) }
            },
            fontSize = 12.sp,
            color = colorScheme.onSurfaceVariantSummary,
        )
    }
}

/**
 * 审计日志的事件类型（对齐 `apd/src/auth_list.rs` 里实际写入的 `event` 值）。
 *
 * 对照 KSU 的 `SulogEventFilter`：KSU 是四个内核事件类型（root_execve / su_compat /
 * ioctl_grant_root / daemon_event），SPRoot 的事件来自 apd 的授权决策链，语义不同，故按
 * apd 真实取值重新定义。**新增事件类型时这里必须同步**，否则新事件在筛选里不可见
 * （未在枚举里的事件只能靠「显示全部事件」看到）。
 */
private enum class AuthEventFilter(val wire: String) {
    REQUEST("request"),
    SET_STATE("set_state"),
    REVOKE("revoke"),
    GRANT("grant"),
    MIGRATE("migrate"),
}

private fun eventLabel(event: String): String = when (event) {
    "request" -> "请求"
    "set_state" -> "改状态"
    "revoke" -> "撤销"
    "grant" -> "授权"
    "migrate" -> "迁移"
    else -> event
}

private fun decisionLabel(decision: String): String = when (decision) {
    "allow" -> "放行"
    "deny" -> "拒绝"
    "ask_pending" -> "待询问→拒"
    else -> decision
}

// ---------------------------------------------------------------- 复用小组件

@Composable
private fun TopNotice(message: String, error: Boolean = false) {
    WarningCard(
        message = message,
        level = if (error) WarningLevel.Error else WarningLevel.Notice,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun CenterText(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            color = colorScheme.onSurfaceVariantSummary,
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
private fun EmptyAuthState(searchEmpty: Boolean) {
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
                imageVector = MiuixIcons.Symbol.Lock.toImageVector(),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.size(40.dp),
            )
        }
        Text(
            text = if (searchEmpty) "没有匹配的应用" else "没有已安装的用户应用",
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = colorScheme.onSurface,
        )
    }
}

private fun formatUnix(millis: Long): String =
    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        .format(java.util.Date(millis))
