package com.sproot.manager.ui.util

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density

/**
 * 移植自 KernelSU `ui/util/WindowSize.kt`（22 行）。
 *
 * 判定是否用「侧边导航栏 + 内容右移」的分屏布局。KSU 的阈值是 **840dp 可用宽度**
 * （扣掉左右安全区后的真实宽度），比 SPRoot 旧实现里的 `widthDp >= 840 || (widthDp >= 600 && h/w < 1.2)`
 * 更贴近 Material 3 的 expand 断点。复刻以 KSU 为准。
 */
@Composable
fun shouldShowSplitPane(): Boolean {
    val density = Density(LocalResources.current.displayMetrics.density)
    val direction = LocalLayoutDirection.current
    val safeInsets = WindowInsets.systemBars.union(WindowInsets.captionBar).union(WindowInsets.displayCutout)
    val availableWidth = LocalWindowInfo.current.containerSize.width -
        safeInsets.getLeft(density, direction) - safeInsets.getRight(density, direction)
    return availableWidth >= 840f * density.density
}
