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
import com.sproot.manager.core.AuthOpResult
import com.sproot.manager.core.AuthRepository
import com.sproot.manager.core.AuthState
import com.sproot.manager.core.SecretStore
import com.sproot.manager.ui.component.ScrollToTopOnChange
import com.sproot.manager.ui.component.SearchStatus
import com.sproot.manager.ui.component.Status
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
import com.sproot.manager.ui.util.LocalPageBackdrop
import com.sproot.manager.ui.util.UiPrefs
import com.sproot.manager.ui.util.horizontalOnly
import com.sproot.manager.ui.util.overScrollTopAppBar
import com.sproot.manager.ui.util.rememberBlurBackdrop
import com.sproot.manager.ui.util.rememberTopBarOverlap
import com.sproot.manager.ui.util.showToast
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
import java.text.Collator
import java.util.Locale
import kotlin.Comparator

@Composable
fun AuthPager(
    bottomInnerPadding: Dp = 0.dp,
    isCurrentPage: Boolean = true,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext

    var key by remember { mutableStateOf<String?>(null) }
    var apdReady by remember { mutableStateOf(false) }
    var probed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        Thread {
            val loadedKey = runCatching { SecretStore.get(appContext).getOrCreateRootKey() }.getOrNull()
            val ready = runCatching { ApdClient.status(appContext).ok }.getOrDefault(false)
            key = loadedKey
            apdReady = ready
            probed = true
        }.start()
    }

    var snapshot by remember { mutableStateOf<AuthRepository.UnifiedResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var pendingReload by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var searchStatus by remember { mutableStateOf(SearchStatus(label = "搜索应用")) }
    var sortType by remember {
        mutableStateOf(
            AuthSortType.entries.firstOrNull { it.name == UiPrefs.loadAuthSortName(context) }
                ?: AuthSortType.NAME,
        )
    }
    var sortReversed by remember { mutableStateOf(UiPrefs.loadAuthSortReversed(context)) }
    var detail by remember { mutableStateOf<AuthApp?>(null) }
    var showLog by remember { mutableStateOf(false) }
    var actionMsg by remember { mutableStateOf<String?>(null) }
    var busyUids by remember { mutableStateOf(setOf<Int>()) }
    var showRevokeConfirm by remember { mutableStateOf(false) }
    var showSystemApps by remember { mutableStateOf(UiPrefs.loadAuthShowSystemApps(context)) }

    val scrollBehavior = MiuixScrollBehavior()
    val lazyListState = rememberLazyListState()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)

    fun load() {
        if (loading) {
            pendingReload = true
            return
        }
        loading = true
        val showSys = showSystemApps
        Thread {
            try {
                val r = runCatching {
                    AuthRepository.unifiedList(appContext, key, includeSystemApps = showSys)
                }.getOrElse {
                    AuthRepository.UnifiedResult(
                        ok = false,
                        authOk = false,
                        message = "读取授权列表异常：${it.javaClass.simpleName}: ${it.message}",
                        apps = emptyList(),
                    )
                }
                snapshot = r
                detail = detail?.let { open -> r.apps.firstOrNull { it.uid == open.uid } ?: open }
                if (!r.ok) AppLog.error("Auth", "授权状态读取异常：${r.message}")
            } finally {
                loading = false
                if (pendingReload) {
                    pendingReload = false
                    load()
                }
            }
        }.start()
    }

    LaunchedEffect(isCurrentPage, probed, refreshTick) {
        if (isCurrentPage && probed && (snapshot == null || refreshTick > 0)) load()
    }

    fun applyState(uid: Int, state: AuthState) {
        // Granting root cancels module exclusion; denying restores the default exclusion.
        snapshot = snapshot?.let { current ->
            current.copy(apps = current.apps.map {
                if (it.uid == uid) it.copy(state = state, exclude = state != AuthState.ALLOW) else it
            })
        }
        detail = detail?.takeIf { it.uid == uid }?.copy(state = state, exclude = state != AuthState.ALLOW) ?: detail
    }

    fun toggle(app: AuthApp, allow: Boolean) {
        val target = if (allow) AuthState.ALLOW else AuthState.DENY
        val uid = app.uid
        if (uid in busyUids) {
            actionMsg = "上一个授权操作仍在进行，请稍候"
            return
        }
        busyUids = busyUids + uid
        snapshot = snapshot?.let { current ->
            current.copy(
                apps = current.apps.map {
                    if (it.uid == uid) it.copy(state = target, exclude = target != AuthState.ALLOW) else it
                },
            )
        }
        detail = detail?.takeIf { it.uid == uid }?.copy(state = target, exclude = target != AuthState.ALLOW) ?: detail
        Thread {
            try {
                val r = runCatching {
                    if (allow) {
                        AuthRepository.setState(appContext, key, uid, AuthState.ALLOW)
                    } else {
                        AuthRepository.revoke(appContext, key, uid)
                    }
                }.getOrElse {
                    AuthOpResult(false, true, "授权操作异常：${it.javaClass.simpleName}: ${it.message}")
                }
                MAIN_HANDLER.post {
                    actionMsg = r.message
                    if (!r.ok) showToast(appContext, r.message)
                    if (r.ok) applyState(uid, target) else load()
                }
            } finally {
                MAIN_HANDLER.post { busyUids = busyUids - uid }
            }
        }.start()
    }

    fun setExclude(app: AuthApp, exclude: Boolean) {
        val uid = app.uid
        if (uid in busyUids) {
            actionMsg = "上一个授权操作仍在进行，请稍候"
            return
        }
        busyUids = busyUids + uid
        snapshot = snapshot?.let { current ->
            current.copy(apps = current.apps.map { if (it.uid == uid) it.copy(exclude = exclude) else it })
        }
        detail = detail?.takeIf { it.uid == uid }?.copy(exclude = exclude) ?: detail
        Thread {
            try {
                val r = runCatching { AuthRepository.setExclude(appContext, key, uid, exclude) }
                    .getOrElse { AuthOpResult(false, true, "设置异常：${it.message}") }
                MAIN_HANDLER.post {
                    actionMsg = r.message
                    if (!r.ok) {
                        showToast(appContext, r.message)
                        load()
                    } else {
                        snapshot = snapshot?.let { current ->
                            current.copy(apps = current.apps.map { if (it.uid == uid) it.copy(exclude = exclude) else it })
                        }
                        detail = detail?.takeIf { it.uid == uid }?.copy(exclude = exclude) ?: detail
                    }
                }
            } finally {
                MAIN_HANDLER.post { busyUids = busyUids - uid }
            }
        }.start()
    }

    if (showLog) {
        BackHandler(enabled = isCurrentPage) { showLog = false }
        AuthLogPager(superKey = key, onBack = { showLog = false })
        return
    }

    val currentDetail = detail
    if (currentDetail != null) {
        BackHandler(enabled = isCurrentPage) { detail = null }
        AuthDetailPager(
            app = currentDetail,
            busy = currentDetail.uid in busyUids,
            onBack = { detail = null },
            onSetState = { state ->
                toggle(currentDetail, state == AuthState.ALLOW)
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
                toggle(currentDetail, false)
            },
            onDismiss = { showRevokeConfirm = false },
        )
        return
    }

    val apps = snapshot?.apps.orEmpty()
    val query = searchStatus.searchText

    val visibleGroups = remember(apps, query, sortType, sortReversed) {
        val q = query.trim().lowercase()
        sortGroups(
            groups = groupApps(
                apps.asSequence()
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

    val recentGroups = remember(apps) {
        buildRecentlyInstalledGroups(groupApps(apps))
    }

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
                                    text = "倒序",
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
                                contentDescription = "设置",
                            ) { dismiss ->
                                GlassPopupItem(
                                    text = "显示系统应用",
                                    selected = showSystemApps,
                                    onClick = {
                                        showSystemApps = !showSystemApps
                                        UiPrefs.saveAuthShowSystemApps(context, showSystemApps)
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
                    if (!probed || (loading && apps.isEmpty())) {
                        item { CenterText("正在读取已安装应用…") }
                    } else {
                        snapshot?.takeIf { !it.ok }?.let { failed ->
                            item {
                                TopNotice(
                                    message = failed.message + "\n可下拉刷新重试",
                                    error = true,
                                )
                            }
                        }
                        if (visibleGroups.isEmpty()) {
                            item {
                                EmptyAuthState(
                                    searchEmpty = query.isNotBlank(),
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
                    item { Spacer(Modifier.height(bottomInnerPadding)) }
                }
            }
        }

        searchStatus.SearchPager(
            onSearchStatusChange = { searchStatus = it },
            defaultResult = { searchListState, searchPadding ->
                if (query.isBlank()) {
                    LazyColumn(
                        state = searchListState,
                        contentPadding = searchPadding,
                        overscrollEffect = null,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        item {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "最近安装",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                            )
                        }
                        items(
                            recentGroups,
                            key = { "recent-${it.uid}" },
                            contentType = { "recent-group" },
                        ) { group ->
                            Column {
                                GroupItem(
                                    group = group,
                                    onToggleExpand = {},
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


private enum class AuthSortType(val label: String) {
    NAME("应用名"),
    PACKAGE_NAME("包名"),
    INSTALL_TIME("安装时间"),
    UPDATE_TIME("更新时间"),
}

private data class AuthGroup(val uid: Int, val apps: List<AuthApp>) {
    val primary: AuthApp get() = apps.first()
    val label: String get() = primary.label
    val anyAllow: Boolean get() = apps.any { it.state == AuthState.ALLOW }
    val anyCustom: Boolean get() = apps.any { it.state == AuthState.DENY }
    val userId: Int get() = uid / 100000
}

private fun groupApps(apps: List<AuthApp>): List<AuthGroup> =
    apps.groupBy { it.uid }.map { (uid, list) -> AuthGroup(uid, list) }

private fun groupRank(group: AuthGroup): Int = when {
    group.anyAllow -> 0
    group.anyCustom -> 1
    group.apps.size > 1 -> 2
    else -> 3
}

private fun sortGroups(
    groups: List<AuthGroup>,
    type: AuthSortType,
    reversed: Boolean,
): List<AuthGroup> {
    val collator = Collator.getInstance(Locale.getDefault())
    val base: Comparator<AuthGroup> = when (type) {
        AuthSortType.PACKAGE_NAME -> compareBy { it.primary.packageName }
        AuthSortType.INSTALL_TIME -> compareBy { it.primary.firstInstallTime }
        AuthSortType.UPDATE_TIME -> compareBy { it.primary.lastUpdateTime }
        AuthSortType.NAME -> Comparator { a, b -> collator.compare(a.primary.label, b.primary.label) }
    }
    val secondary = if (reversed) base.reversed() else base
    return groups.sortedWith(Comparator { a, b ->
        val ra = groupRank(a)
        val rb = groupRank(b)
        if (ra != rb) ra - rb else secondary.compare(a, b)
    })
}

private const val RECENTLY_INSTALLED_WINDOW_MILLIS = 60 * 60 * 1000L

private fun buildRecentlyInstalledGroups(
    groups: List<AuthGroup>,
    nowMillis: Long = System.currentTimeMillis(),
): List<AuthGroup> {
    val cutoffMillis = nowMillis - RECENTLY_INSTALLED_WINDOW_MILLIS
    val collator = Collator.getInstance(Locale.getDefault())
    return groups.mapNotNull { group ->
        val latestInstallTime = group.apps.maxOfOrNull { it.firstInstallTime } ?: return@mapNotNull null
        if (latestInstallTime < cutoffMillis) null else group to latestInstallTime
    }.sortedWith(
        compareByDescending<Pair<AuthGroup, Long>> { it.second }
            .thenBy(collator) { it.first.primary.label },
    ).map { it.first }
}


@Composable
private fun GroupItem(
    group: AuthGroup,
    onToggleExpand: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    val allowBg = colorScheme.tertiaryContainer.copy(alpha = 0.6f)
    val denyBg = colorScheme.secondaryContainer.copy(alpha = 0.8f)
    val allowFg = colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
    val denyFg = colorScheme.onSecondaryContainer

    val tags = remember(group.anyAllow, group.userId) {
        buildList {
            if (group.anyAllow) add(StatusMeta("ROOT", allowBg, allowFg))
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


@Composable
private fun AuthDetailPager(
    app: AuthApp,
    busy: Boolean,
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
                                hint = "手动加入 root 白名单：之后该应用的 root 请求才会被放行",
                                enabled = !busy,
                                onClick = { onSetState(AuthState.ALLOW) },
                            )
                            AuthStateRow(
                                state = AuthState.DENY,
                                selected = app.state == AuthState.DENY || app.state == AuthState.NONE,
                                hint = "拒绝提权请求（不弹窗，直接失败）",
                                enabled = !busy,
                                onClick = { onSetState(AuthState.DENY) },
                            )
                        }
                    }
                }
                item {
                    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        SwitchPreference(
                            checked = app.exclude,
                            onCheckedChange = onSetExclude,
                            enabled = !busy,
                            title = "排除模块影响",
                            summary = if (app.exclude) {
                                "默认：未授权应用不挂载任何模块（Zygisk exclude 语义）；授予 root 后自动取消"
                            } else {
                                "当前会挂载已启用模块（已授予 root 时自动取消排除）；打开后该应用看不到任何模块改动"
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
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            enabled = enabled,
            onClick = onClick,
        )
        Column(modifier = Modifier.padding(start = 8.dp)) {
            Text(
                text = state.label,
                fontSize = 15.sp,
                color = if (enabled) colorScheme.onSurface else colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = hint,
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}


@Composable
private fun AuthLogPager(superKey: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    var result by remember { mutableStateOf<AuthRepository.LogResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var selectedLog by remember { mutableStateOf<AuthLogEntry?>(null) }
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


private val MAIN_HANDLER = android.os.Handler(android.os.Looper.getMainLooper())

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
