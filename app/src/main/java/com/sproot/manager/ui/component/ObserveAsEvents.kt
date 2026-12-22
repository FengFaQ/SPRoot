package com.sproot.manager.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.Flow

/**
 * 逐行移植 KernelSU `ui/component/ObserveAsEvents.kt`（27 行）。
 *
 * 生命周期感知的一次性事件收集：只在 >= [minActiveState]（默认 STARTED）期间收集 [events]。
 * 与 `Channel(BUFFERED).receiveAsFlow()` 搭配，暂停期间发出的事件会缓冲、恢复时投递
 * —— SPRoot 的安装/修补进度、Snackbar 提示都应该走这条路，而不是裸 `collect`。
 *
 * 需要 `androidx.lifecycle:lifecycle-runtime-compose`（提供 `LocalLifecycleOwner`）与
 * `lifecycle-runtime-ktx`（提供 `repeatOnLifecycle`）。
 */
@Composable
fun <T> ObserveAsEvents(
    events: Flow<T>,
    minActiveState: Lifecycle.State = Lifecycle.State.STARTED,
    onEvent: suspend (T) -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(events, lifecycleOwner, minActiveState) {
        lifecycleOwner.repeatOnLifecycle(minActiveState) {
            events.collect { onEvent(it) }
        }
    }
}
