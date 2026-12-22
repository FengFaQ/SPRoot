package com.sproot.manager.ui.util

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * 移植自 KernelSU `ui/util/ContentPadding.kt`（37 行，逐行对齐）。
 *
 * Scaffold 的 insets 会随窗口变化，直接 `PaddingValues(innerPadding.calculateTopPadding() + 6.dp, …)`
 * 会把「变化中的 insets」拍成定值，导致分屏/旋转后留白错位。用委托对象覆写单个方法，
 * 保留 insets 的惰性读取，只在旧值上叠加固定间距。
 */
@Composable
internal fun PaddingValues.withContentPadding(extraTop: Dp = 0.dp, bottom: Dp? = null): PaddingValues {
    val insets = this
    return remember(insets, extraTop, bottom) {
        object : PaddingValues by insets {
            override fun calculateTopPadding() = insets.calculateTopPadding() + extraTop
            override fun calculateBottomPadding() = bottom ?: insets.calculateBottomPadding()
        }
    }
}

// PullToRefresh 把下拉头居中在自己的边界里，只吃 top content padding。
@Composable
internal fun PaddingValues.horizontalOnly(): PaddingValues = remember(this) {
    object : PaddingValues by this {
        override fun calculateTopPadding() = 0.dp
        override fun calculateBottomPadding() = 0.dp
    }
}

@Composable
internal fun PaddingValues.verticalOnly(): PaddingValues = remember(this) {
    object : PaddingValues by this {
        override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
        override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
    }
}
