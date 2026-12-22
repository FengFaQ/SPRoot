package com.sproot.manager.ui.component.bottombar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.sproot.manager.ui.component.miuix.GlassSearchHost
import com.sproot.manager.ui.component.miuix.LocalSearchTopPadding
import com.sproot.manager.ui.theme.LocalEnableBlur
import com.sproot.manager.ui.theme.ThemePrefs
import com.sproot.manager.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassNavigationRail
import top.yukonga.miuix.kmp.glass.GlassNavigationRailDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationRailState
import top.yukonga.miuix.kmp.glass.rememberGlassNavigationRailState

/** 顶栏标题随侧栏展开进度淡入：KSU 用该局部量把 `titleAlpha` 传给 `GlassTopAppBar`。 */
internal val LocalRailTitleAlpha = compositionLocalOf<() -> Float> { { 1f } }

/** 侧栏收起时标题可用区间的左边界偏移，供 `GlassTopAppBar` 的 `centerObstructionStart` 使用。 */
internal val LocalRailCenterObstructionStart = compositionLocalOf<() -> Dp> { { Dp.Unspecified } }

private val LocalRailInsets = compositionLocalOf<RailInsets?> { null }

@Composable
internal fun miuixSafeInsets(): WindowInsets =
    WindowInsets.systemBars.union(WindowInsets.captionBar).union(WindowInsets.displayCutout)

@Composable
internal fun miuixPageHorizontalInsets(): WindowInsets {
    val safeInsets = miuixSafeInsets().only(WindowInsetsSides.Horizontal)
    return LocalRailInsets.current?.let { safeInsets.add(it) } ?: safeInsets
}

@Composable
internal fun Modifier.miuixPageTopBarInsets(): Modifier =
    windowInsetsPadding(miuixPageHorizontalInsets())
        .windowInsetsPadding(miuixSafeInsets().only(WindowInsetsSides.Top))

/**
 * 给离屏预加载页冻结侧栏 inset：侧栏动画过程中 `progress` 每帧变化，
 * 若不冻结，所有预加载页会跟着反复测量，滑动时会抖。
 */
@Composable
internal fun WithMiuixPageRailInsets(freeze: () -> Boolean, content: @Composable () -> Unit) {
    val railInsets = LocalRailInsets.current
    if (railInsets == null) {
        content()
        return
    }

    val pageInsets = remember(railInsets, freeze) { railInsets.freezeWhile(freeze) }
    CompositionLocalProvider(LocalRailInsets provides pageInsets, content = content)
}

private class RailInsets(private val start: () -> Dp) : WindowInsets {
    // 以 dp 缓存，密度与布局方向仍然作用于被冻结的页面。
    fun freezeWhile(freeze: () -> Boolean): RailInsets {
        var lastStart = Dp.Unspecified
        return RailInsets {
            if (freeze() && lastStart != Dp.Unspecified) lastStart else start().also { lastStart = it }
        }
    }

    override fun getLeft(density: Density, layoutDirection: LayoutDirection): Int =
        if (layoutDirection == LayoutDirection.Ltr) with(density) { start().roundToPx() } else 0

    override fun getRight(density: Density, layoutDirection: LayoutDirection): Int =
        if (layoutDirection == LayoutDirection.Rtl) with(density) { start().roundToPx() } else 0

    override fun getTop(density: Density) = 0

    override fun getBottom(density: Density) = 0
}

/** KSU 用 SettingsRepository 持久化侧栏展开态；SPRoot 复用 ThemePrefs（SharedPreferences）。 */
@Composable
internal fun rememberMiuixNavigationRailState(): GlassNavigationRailState {
    val context = LocalContext.current
    val initialExpanded = remember { ThemePrefs.loadNavigationRailExpanded(context) }
    val state = rememberGlassNavigationRailState(initialExpanded = initialExpanded)
    LaunchedEffect(state.expanded) {
        ThemePrefs.saveNavigationRailExpanded(context, state.expanded)
    }
    return state
}

/**
 * 逐行移植 KernelSU `ui/component/bottombar/NavigationRailMiuix.kt`（145 行）。
 *
 * 平板/横屏的玻璃侧栏。除导航本体外，它还负责三件"隐形"的事：
 *  1. 用 `LocalRailTitleAlpha` / `LocalRailCenterObstructionStart` 把侧栏动画进度喂给各页顶栏；
 *  2. 用 `LocalRailInsets` 把侧栏实际占用的宽度做成 `WindowInsets`，让每页内容自动让位；
 *  3. 用 `LocalSearchTopPadding` 修正搜索栏收起时的竖向偏移。
 * 另外整页内容包在 `GlassSearchHost` 里，保证搜索层始终显示在导航栏之上。
 */
@Composable
internal fun NavigationRailMiuix(
    navigationBadge: NavigationBadgeState,
    state: GlassNavigationRailState = rememberMiuixNavigationRailState(),
    content: @Composable () -> Unit,
) {
    val mainState = LocalMainPagerState.current
    val titleAlpha: () -> Float = remember(state) { { state.progress } }
    val centerObstructionStart: () -> Dp = remember(state) {
        { if (!state.expanded && state.collapsedWidth > 0.dp) state.collapsedStart else Dp.Unspecified }
    }
    val searchTopPadding = remember(state) {
        {
            (GlassNavigationRailDefaults.CollapsedTop + GlassNavigationRailDefaults.CollapsedHeight + 4.dp) *
                (1f - state.progress)
        }
    }
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val railInsets = remember(state) {
        RailInsets { (GlassNavigationRailDefaults.Margin + GlassNavigationRailDefaults.ExpandedWidth) * state.progress }
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
            CompositionLocalProvider(
                LocalRailTitleAlpha provides titleAlpha,
                LocalRailCenterObstructionStart provides centerObstructionStart,
                LocalRailInsets provides railInsets,
                LocalSearchTopPadding provides searchTopPadding,
            ) {
                GlassSearchHost(content)
            }
        }
        GlassNavigationRail(
            items = BottomBarDestination.entries.mapIndexed { index, destination ->
                GlassNavigationItem(
                    icon = destination.icon,
                    label = destination.label,
                    badge = rememberNavigationBadge(index, navigationBadge),
                )
            },
            selectedIndex = mainState.selectedPage,
            onSelect = { mainState.animateToPage(it) },
            backdrop = backdrop,
            modifier = Modifier.windowInsetsPadding(miuixSafeInsets()),
            defaultWindowInsetsPadding = false,
            state = state,
            expandContentDescription = "展开侧栏",
            collapseContentDescription = "收起侧栏",
        )
    }
}
