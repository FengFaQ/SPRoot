package com.sproot.manager.ui.component

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager

/**
 * 逐行移植 KernelSU `ui/component/KeyEventBlocker.kt`（46 行）。
 *
 * `moveFocusOnTab`：物理键盘 Tab 键在 Android 上默认不进 Compose 焦点系统，导致搜索框里
 * 按 Tab 无法跳到下一个可聚焦元素。这里在 PreView 阶段拦截并手动 `moveFocus`。
 *
 * `KeyEventBlocker`：抢走焦点的空 Box，让对话框/弹层展开期间按键（尤其 Esc/Enter）
 * 不被下层页面消费。
 */
@Composable
internal fun Modifier.moveFocusOnTab(): Modifier {
    val focusManager = LocalFocusManager.current
    return onPreviewKeyEvent { event ->
        if (event.key != Key.Tab || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        focusManager.moveFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
        true
    }
}

@Composable
fun KeyEventBlocker(predicate: (KeyEvent) -> Boolean) {
    val requester = remember { FocusRequester() }
    Box(
        Modifier
            .onKeyEvent {
                predicate(it)
            }
            .focusRequester(requester)
            .focusable()
    )
    LaunchedEffect(Unit) {
        requester.requestFocus()
    }
}
