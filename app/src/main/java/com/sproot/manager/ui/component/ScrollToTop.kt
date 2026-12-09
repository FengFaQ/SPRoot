package com.sproot.manager.ui.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

private const val LIST_QUIET_MILLIS = 250L
private const val LIST_SETTLE_TIMEOUT_MS = 3000L

private class KeysRef {
    var value: List<Any?>? = null
}

/**
 * 逐行移植 KernelSU `ui/component/ScrollToTop.kt`（90 行）。
 *
 * 排序/筛选/搜索词变化时**无闪烁**地把列表顶回首项。为什么不是简单 `scrollToTop()`：
 * LazyColumn 用 key 做位置恢复，数据源换序后会在若干帧里持续把旧 key 的位置"拽回来"，
 * 单次 `scrollToItem(0)` 会被后续帧覆盖，于是用户看到列表先跳到中间再弹回顶部。
 * 这里连续 N 帧钉住 position 0，直到列表安静（[LIST_QUIET_MILLIS] 内无变化）且
 * 不再忙碌（[isBusy]），另有 [LIST_SETTLE_TIMEOUT_MS] 兜底。
 *
 * 首次组合与导航返回不会触发（NavDisplay 重建屏幕会重置 remember），所以从二级页返回
 * 不会莫名滚到顶部。对不改变排序的动作（如下拉刷新）传一个只在此时自增的 token。
 */
@Composable
fun ScrollToTopOnChange(
    listState: LazyListState,
    vararg keys: Any?,
    onScrolledToTop: () -> Unit = {},
    isBusy: () -> Boolean = { false },
    observedList: () -> Any?,
) {
    val keysList = keys.asList()
    val sideRef = remember { KeysRef() }
    SideEffect {
        val prev = sideRef.value
        if (prev != null && prev != keysList) {
            listState.requestScrollToItem(0)
        }
        sideRef.value = keysList
    }
    val effectRef = remember { KeysRef() }
    LaunchedEffect(*keys) {
        val prev = effectRef.value
        effectRef.value = keysList
        if (prev != null && prev != keysList) {
            scrollToTopAfterListSettles(listState, isBusy = isBusy, observedList = observedList)
            onScrolledToTop()
        }
    }
}

/**
 * 每帧把列表钉在顶部，直到 [observedList] 安静 [LIST_QUIET_MILLIS] 且 [isBusy]() 为 false
 * （总时长受 [LIST_SETTLE_TIMEOUT_MS] 限制），用来压过 LazyColumn 基于 key 的位置恢复。
 * [observedList] 必须读一个可被 snapshot 追踪的 State（ViewModel 的 uiState 用
 * rememberUpdatedState 桥接），否则安静检测退化为固定超时。
 */
suspend fun scrollToTopAfterListSettles(
    listState: LazyListState,
    isBusy: () -> Boolean = { false },
    observedList: () -> Any?,
): Unit = coroutineScope {
    var settled = false
    val watcher = launch {
        while (true) {
            val changed = withTimeoutOrNull(LIST_QUIET_MILLIS.milliseconds) {
                snapshotFlow(observedList).drop(1).first()
            }
            if (changed == null && !isBusy()) break
        }
        settled = true
    }
    withTimeoutOrNull(LIST_SETTLE_TIMEOUT_MS.milliseconds) {
        while (!settled) {
            listState.requestScrollToItem(0)
            withFrameNanos { }
        }
    }
    watcher.cancel()
    listState.requestScrollToItem(0)
}
