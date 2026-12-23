package com.sproot.manager.ui.component.bottombar

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import com.sproot.manager.ui.util.shouldShowSplitPane
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AppSettings
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.OuterScreenApps
import top.yukonga.miuix.kmp.icon.symbol.PrivacySecurity
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.utils.springAnimateToPage

val LocalMainPagerState = staticCompositionLocalOf<MainPagerState> {
    error("LocalMainPagerState not provided")
}

class MainPagerState(
    val pagerState: PagerState,
    private val coroutineScope: CoroutineScope,
    private val animatePageChanges: () -> Boolean,
) {
    var selectedPage by mutableIntStateOf(pagerState.currentPage)
        private set

    var isNavigating by mutableStateOf(false)
        private set

    private var navJob: Job? = null

    fun animateToPage(targetIndex: Int) {
        if (targetIndex == selectedPage) return

        navJob?.cancel()

        selectedPage = targetIndex
        isNavigating = true

        navJob = coroutineScope.launch {
            val myJob = coroutineContext.job
            try {
                if (animatePageChanges()) {
                    pagerState.springAnimateToPage(targetIndex)
                } else {
                    pagerState.scrollToPage(targetIndex)
                }
            } finally {
                if (navJob == myJob) {
                    isNavigating = false
                    if (pagerState.currentPage != targetIndex) {
                        selectedPage = pagerState.currentPage
                    }
                }
            }
        }
    }

    fun syncPage() {
        if (!isNavigating && selectedPage != pagerState.currentPage) {
            selectedPage = pagerState.currentPage
        }
    }
}

@Composable
fun rememberMainPagerState(
    pagerState: PagerState,
    coroutineScope: CoroutineScope = rememberCoroutineScope(),
    animatePageChanges: () -> Boolean = { true },
): MainPagerState {
    val latestAnimate = rememberUpdatedState(animatePageChanges)
    return remember(pagerState, coroutineScope) {
        MainPagerState(pagerState, coroutineScope) { latestAnimate.value() }
    }
}

@Immutable
data class NavigationBadgeState(
    val pendingAuthCount: Int = 0,
    val moduleEnabledCount: Int = 0,
)

@Stable
class NavigationBadgeReporter {
    private val current = mutableStateOf(NavigationBadgeState())

    val state: NavigationBadgeState
        get() = current.value

    fun reportPendingAuthCount(count: Int) {
        if (count != current.value.pendingAuthCount) {
            current.value = current.value.copy(pendingAuthCount = count)
        }
    }

    fun reportEnabledModuleCount(count: Int) {
        if (count != current.value.moduleEnabledCount) {
            current.value = current.value.copy(moduleEnabledCount = count)
        }
    }
}

val LocalNavigationBadgeReporter = staticCompositionLocalOf<NavigationBadgeReporter?> { null }

@Composable
fun rememberNavigationBadgeReporter(): NavigationBadgeReporter = remember { NavigationBadgeReporter() }

internal enum class BadgeTone { Alert, Accent }

@Immutable
internal data class NavBadge(val count: Int, val tone: BadgeTone)

internal fun badgeFor(index: Int, state: NavigationBadgeState): NavBadge? = when (index) {
    BottomBarDestination.Auth.ordinal ->
        state.pendingAuthCount.takeIf { it > 0 }?.let { NavBadge(it, BadgeTone.Alert) }

    BottomBarDestination.Module.ordinal ->
        state.moduleEnabledCount.takeIf { it > 0 }?.let { NavBadge(it, BadgeTone.Accent) }

    else -> null
}

@Composable
fun useNavigationRail(): Boolean = shouldShowSplitPane()

@Composable
fun BottomBar(
    blurBackdrop: LayerBackdrop?,
    backdrop: Backdrop,
    navigationBadge: NavigationBadgeState,
    modifier: androidx.compose.ui.Modifier,
) {
    BottomBarMiuix(
        blurBackdrop = blurBackdrop,
        backdrop = backdrop,
        navigationBadge = navigationBadge,
        modifier = modifier,
    )
}

enum class BottomBarDestination(val label: String, val icon: ImageVector) {
    Home("首页", MiuixIcons.Symbol.HomeScreen.toImageVector()),
    Auth("授权", MiuixIcons.Symbol.PrivacySecurity.toImageVector()),
    Module("模块", MiuixIcons.Symbol.OuterScreenApps.toImageVector(weight = SymbolWeights.Max)),
    Setting("设置", MiuixIcons.Symbol.AppSettings.toImageVector()),
}
