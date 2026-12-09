package com.sproot.manager.ui.util

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 移植自 KernelSU `ui/util/TopAppBarScroll.kt`（24 行）。
 *
 * `GlassTopAppBar` 的 `isContentScrolled` 用它判断「内容是否已经顶到栏下面 / 是否在回弹」，
 * 从而平滑切换标题栏底色与阴影。
 */
@Composable
internal fun rememberTopBarOverlap(
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    hasList: Boolean = true,
) = remember(listState, scrollBehavior, hasList) {
    derivedStateOf {
        (hasList && listState.canScrollBackward) || scrollBehavior.state.overscrollOffset < -1f
    }
}

/** 列表过滚时把偏移喂给 TopAppBarState，让标题栏跟随下拉回弹。 */
@Composable
internal fun Modifier.overScrollTopAppBar(scrollBehavior: ScrollBehavior): Modifier {
    val state = scrollBehavior.state
    val onOffsetChanged: (Float) -> Unit = remember(state) { { state.overscrollOffset = it } }
    return overScrollVertical(onOffsetChanged = onOffsetChanged)
}
