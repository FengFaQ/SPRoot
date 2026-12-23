package com.sproot.manager.ui.component.bottombar

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sproot.manager.ui.theme.LocalEnableBlur
import com.sproot.manager.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun BottomBarMiuix(
    blurBackdrop: LayerBackdrop?,
    backdrop: Backdrop,
    navigationBadge: NavigationBadgeState,
    modifier: Modifier,
) {
    val mainState = LocalMainPagerState.current
    val items = BottomBarDestination.entries.map { destination ->
        Pair(destination.icon, destination.label)
    }
    val guardedModifier = modifier.pointerInput(Unit) {
        detectTapGestures { }
    }
    GlassNavigationBar(
        items = items.mapIndexed { index, item ->
            GlassNavigationItem(
                icon = item.first,
                label = item.second,
                badge = rememberNavigationBadge(index, navigationBadge),
            )
        },
        selectedIndex = mainState.selectedPage,
        onSelect = { mainState.animateToPage(it) },
        backdrop = blurBackdrop.takeIf { isRuntimeShaderSupported() },
        modifier = guardedModifier.padding(horizontal = 24.dp).widthIn(max = 400.dp),
    )
}

@Composable
internal fun rememberNavigationBadge(
    index: Int,
    state: NavigationBadgeState,
): (@Composable () -> Unit)? {
    if (index != BottomBarDestination.Auth.ordinal && index != BottomBarDestination.Module.ordinal) return null
    val currentState by rememberUpdatedState(state)
    return remember(index) { { navigationBadgeFor(index, currentState)?.invoke() } }
}

internal fun navigationBadgeFor(
    index: Int,
    state: NavigationBadgeState,
): (@Composable () -> Unit)? {
    val badge = badgeFor(index, state) ?: return null
    return when (badge.tone) {
        BadgeTone.Alert -> {
            {
                Badge {
                    Text(badge.count.toString())
                }
            }
        }

        BadgeTone.Accent -> {
            {
                Badge(
                    containerColor = MiuixTheme.colorScheme.primary,
                    contentColor = MiuixTheme.colorScheme.onPrimary,
                ) {
                    Text(badge.count.toString())
                }
            }
        }
    }
}
