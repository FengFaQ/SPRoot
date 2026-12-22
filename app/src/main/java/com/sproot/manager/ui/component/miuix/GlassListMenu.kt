package com.sproot.manager.ui.component.miuix

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.sproot.manager.ui.util.LocalPageBackdrop
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.MiuixIndication

/**
 * 逐行移植 KernelSU `ui/component/miuix/GlassListMenu.kt`（236 行）。
 *
 * 解决的问题：Compose 弹层（`GlassTransformPopup` / 搜索覆盖层）必须画在**页面内容之上**，
 * 但如果它在列表 item 的 composition 里就地声明，会被 LazyColumn 裁剪、被相邻页遮住。
 * KSU 的做法是把弹层「提升」到顶层宿主：
 *
 * ```
 * GlassMenuHost {                     ← MainScreen 里包住全部页面
 *     page {                          ← 任意深度的页面
 *         GlassMenuButton(...)        ← 只注册入口 + 锚点
 *             └ GlassMenuLayer(menu)  ← DisposableEffect 把 content 注册进 host.entries
 *     }
 * }
 * ```
 *
 * 宿主按 `entries` 顺序在顶层重新组合这些 content，用 `zIndex` 保证「最新打开的菜单」在最上，
 * 并用 `focusProperties { canFocus = false }` 关掉未打开菜单的焦点，避免无障碍/键盘跳到隐藏层。
 *
 * [GlassSearchHost] / [GlassSearchLayer] 是同一机制的搜索版本：搜索覆盖层比菜单更大，
 * 必须能盖住整个页面（含 TopAppBar），所以单独一条局部量链，不跟菜单抢 zIndex。
 *
 * [GlassMenuState] 由宿主统一管理「同时只开一个菜单」：新菜单 `open()` 时先把上一个 `dismiss()`。
 */
private val LocalGlassMenus = staticCompositionLocalOf<GlassMenuHostState?> { null }
private val LocalGlassSearchLayers = staticCompositionLocalOf<MutableList<@Composable BoxScope.() -> Unit>?> { null }

private class GlassMenuEntry(val menu: GlassMenuState, val content: @Composable BoxScope.() -> Unit)

private class GlassMenuHostState {
    val entries = mutableStateListOf<GlassMenuEntry>()
    var latest by mutableStateOf<GlassMenuState?>(null)
        private set

    fun open(menu: GlassMenuState) {
        if (latest === menu) return
        latest?.dismiss()
        latest = menu
    }

    fun remove(entry: GlassMenuEntry) {
        entries.remove(entry)
        if (latest === entry.menu) latest = null
    }
}

internal class GlassMenuState(private val onOpen: (GlassMenuState) -> Unit) {
    var isOpen by mutableStateOf(false)
        private set

    fun open() {
        onOpen(this)
        isOpen = true
    }

    fun dismiss() {
        isOpen = false
    }
}

@Composable
internal fun rememberGlassMenuState(): GlassMenuState {
    val host = LocalGlassMenus.current
    return remember(host) { GlassMenuState { host?.open(it) } }
}

@Composable
internal fun GlassMenuHost(content: @Composable () -> Unit) {
    val host = remember { GlassMenuHostState() }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalGlassMenus provides host, content = content)
        host.entries.forEach { entry ->
            key(entry) {
                Box(
                    modifier = Modifier
                        .zIndex(if (host.latest === entry.menu) 1f else 0f)
                        .focusProperties { if (!entry.menu.isOpen) canFocus = false },
                    content = entry.content,
                )
            }
        }
    }
}

@Composable
internal fun GlassSearchHost(content: @Composable () -> Unit) {
    val layers = remember { mutableStateListOf<@Composable BoxScope.() -> Unit>() }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalGlassSearchLayers provides layers, content = content)
        layers.forEach { layer -> key(layer) { layer() } }
    }
}

@Composable
internal fun GlassMenuLayer(menu: GlassMenuState, content: @Composable BoxScope.() -> Unit) {
    val host = LocalGlassMenus.current
    if (host == null) {
        Box(Modifier.focusProperties { if (!menu.isOpen) canFocus = false }, content = content)
        return
    }
    val currentContent by rememberUpdatedState(content)
    val entry = remember(menu) { GlassMenuEntry(menu) { currentContent() } }
    DisposableEffect(host, entry) {
        host.entries.add(entry)
        onDispose { host.remove(entry) }
    }
}

@Composable
internal fun GlassSearchLayer(content: @Composable BoxScope.() -> Unit) {
    val layers = LocalGlassSearchLayers.current
    if (layers == null) {
        Box(content = content)
        return
    }
    val currentContent by rememberUpdatedState(content)
    val entry: @Composable BoxScope.() -> Unit = remember { { currentContent() } }
    DisposableEffect(layers, entry) {
        layers.add(entry)
        onDispose { layers.remove(entry) }
    }
}

/**
 * 标题栏右侧的玻璃菜单按钮（排序菜单等）：一个圆形玻璃按钮 + 锚定其下的玻璃弹层。
 * `glassPopupAnchor *` 三个修饰符负责把弹层锚在按钮正下方，并在按钮/弹层之间做锚点联动。
 */
@Composable
internal fun GlassMenuButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tint: Color = MiuixTheme.colorScheme.onSurface,
    content: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
) {
    val anchor = rememberGlassPopupAnchor()
    val menu = rememberGlassMenuState()
    val dismiss = remember(menu) { menu::dismiss }
    val backdrop = LocalPageBackdrop.current
    GlassMenuLayer(menu) {
        GlassTransformPopup(
            show = menu.isOpen,
            onDismissRequest = dismiss,
            anchor = anchor,
            backdrop = backdrop,
            anchorContent = { Icon(icon, null, Modifier.size(28.dp), tint = tint) },
        ) { content(dismiss) }
    }
    GlassIconButton(
        onClick = { if (menu.isOpen) menu.dismiss() else menu.open() },
        modifier = modifier.glassPopupAnchor(anchor, GlassTopAppBarDefaults.ButtonSize / 2, floating = true),
    ) {
        Icon(icon, contentDescription, Modifier.size(28.dp).glassPopupAnchorContent(anchor), tint = tint)
    }
}

/**
 * 菜单项。[selected] 为 null 时是普通按钮（`Role.Button`），非 null 时是单选项（`Role.RadioButton`，
 * 右侧勾选标记 + primary 高亮）。按压水波纹用 miuix 的 `MiuixIndication`，
 * 内边距通过 `ItemPressInset` 外扩再内缩，使水波纹圆角比文字区域大一圈。
 */
@Composable
internal fun GlassMenuItem(text: String, selected: Boolean? = null, onClick: () -> Unit) {
    val color = if (selected == true) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceContainer
    val pressedColor = GlassPopupDefaults.itemPressedColor()
    val interaction = remember { MutableInteractionSource() }
    val indication = remember(pressedColor) {
        MiuixIndication(color = pressedColor.copy(alpha = 1f), pressAlpha = pressedColor.alpha)
    }
    val action = if (selected == null) {
        Modifier.clickable(
            interactionSource = interaction,
            indication = indication,
            role = Role.Button,
            onClick = onClick,
        )
    } else {
        Modifier.selectable(
            selected = selected,
            interactionSource = interaction,
            indication = indication,
            role = Role.RadioButton,
            onClick = onClick,
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = GlassPopupDefaults.ItemMinHeight)
            .padding(horizontal = GlassPopupDefaults.ItemPressInset)
            .squircleClip(GlassPopupDefaults.ItemPressRadius)
            .then(action)
            .padding(
                horizontal = GlassPopupDefaults.ItemPaddingHorizontal - GlassPopupDefaults.ItemPressInset,
                vertical = GlassPopupDefaults.ItemPaddingVertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            fontSize = MiuixTheme.textStyles.body1.fontSize,
            fontWeight = FontWeight.Medium,
            color = color,
        )
        if (selected != null) {
            Icon(
                imageVector = MiuixIcons.Symbol.Ok.toImageVector(weight = SymbolWeights.Max),
                contentDescription = null,
                modifier = Modifier
                    .padding(start = GlassPopupDefaults.ItemIconGap)
                    .size(GlassPopupDefaults.ItemTickSize),
                tint = if (selected) color else Color.Transparent,
            )
        }
    }
}
