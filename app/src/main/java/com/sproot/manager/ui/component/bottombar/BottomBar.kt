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

/** 由 `AppRoot` 提供，供底栏 / 侧栏读取当前分页状态。 */
val LocalMainPagerState = staticCompositionLocalOf<MainPagerState> {
    error("LocalMainPagerState not provided")
}

/**
 * 逐行移植 KernelSU `ui/component/bottombar/BottomBar.kt` 的 [MainPagerState]。
 *
 * `selectedPage` 自己管，不直接读 `pagerState.currentPage`：点击切换时先乐观更新选中态，
 * 动画/瞬移结束后再用 pager 的真实页码校准。这样"手指惯性滑动"和"点击切页"不会互相打断，
 * 也不会出现指示器来回跳。
 */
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

/**
 * 导航项角标数据。
 *
 * 与 KSU `NavigationBadgeState` 的字段差异不是随便改的：
 *  - KSU 的 `superuserCount` 是「已授权应用数」（信息性，用 Accent 强调色）；
 *  - SPRoot 的授权模型里 `AuthState.ASK` 才是「用户该去处理」的状态，
 *    所以这里上报的是**待授权数**，用 Alert 色，与 KSU 的
 *    `moduleUpdatableCount`（有更新待处理）同色调语义；
 *  - KSU 有 `moduleUpdatableCount`（在线仓库可更新数），SPRoot 无 INTERNET，
 *    模块没有「可更新」概念，直接去掉。
 */
@Immutable
data class NavigationBadgeState(
    val pendingAuthCount: Int = 0,
    val moduleEnabledCount: Int = 0,
)

/**
 * 角标计数的「上报器」：各页在自己拿到数据后写进来，底栏 / 侧栏订阅读出去。
 *
 * 为什么不把计数提升到 `AppRoot` 统一拉：授权页与模块页各自持有自己的
 * `snapshot`（一次 `apd` 调用 + PM 枚举，几十到几百毫秒），让 `AppRoot` 再拉一遍
 * 等于把最贵的两次 IO 做双份。上报器只做状态传递，不触发任何 IO。
 */
@Stable
class NavigationBadgeReporter {
    private val current = mutableStateOf(NavigationBadgeState())

    val state: NavigationBadgeState
        get() = current.value

    /** 待授权应用数（`AuthState.ASK` 的 uid 数）——用户需要处理，用 Alert 色。 */
    fun reportPendingAuthCount(count: Int) {
        if (count != current.value.pendingAuthCount) {
            current.value = current.value.copy(pendingAuthCount = count)
        }
    }

    /** 已启用模块数。 */
    fun reportEnabledModuleCount(count: Int) {
        if (count != current.value.moduleEnabledCount) {
            current.value = current.value.copy(moduleEnabledCount = count)
        }
    }
}

/**
 * 由 `AppRoot` 提供。页面在数据到达后调用 `reportXxx()`；
 * 取不到时（如二级页、预览环境）为 null，页面侧一律 `?.reportXxx()` 跳过。
 */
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

/**
 * 底部导航目的地。SPRoot 把 KSU 的「超级用户」换成「授权」（root 授权名单），
 * 其余三个（首页 / 模块 / 设置）一一对应。图标全部来自 miuix symbol 可变字重集。
 */
enum class BottomBarDestination(val label: String, val icon: ImageVector) {
    Home("首页", MiuixIcons.Symbol.HomeScreen.toImageVector()),
    Auth("授权", MiuixIcons.Symbol.PrivacySecurity.toImageVector()),
    Module("模块", MiuixIcons.Symbol.OuterScreenApps.toImageVector(weight = SymbolWeights.Max)),
    Setting("设置", MiuixIcons.Symbol.AppSettings.toImageVector()),
}
