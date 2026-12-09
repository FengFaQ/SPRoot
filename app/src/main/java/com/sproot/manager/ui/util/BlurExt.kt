package com.sproot.manager.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 逐行移植 KernelSU `ui/util/BlurExt.kt`（16 行）。
 *
 * [LocalPageBackdrop] 是玻璃弹层（`GlassPopup` / `GlassMenuButton` / `GlassTransformPopup`）
 * 取模糊源的统一入口：页面级 backdrop 由 `MainScreen` 提供一次，弹层各处 `LocalPageBackdrop.current`
 * 读取后再交给 `GlassPopup`。没有它，弹层在无 RenderEffect 设备上会拿到 null 并退化成纯色，
 * 这正是 SPRoot 旧实现里弹层「不透玻璃」的根因。
 *
 * 与旧版 `com.sproot.manager.ui.components.rememberBlurBackdrop` 的差异：
 *  - 守卫换成 `isRuntimeShaderSupported()`（KSU 用这个；`isRenderEffectSupported()` 只覆盖
 *    RenderEffect 一条路径，miuix 0.9.5 的玻璃流水线走 RuntimeShader，用旧的守卫会导致
 *    支持玻璃的设备被误判为不支持）。
 *  - backdrop 背景色用 `rememberLayerBackdrop(backgroundColor = …)` 参数传入，而不是在
 *    draw lambda 里 `drawRect`，与 KSU 一致（避免首帧闪黑）。
 */
val LocalPageBackdrop = compositionLocalOf<LayerBackdrop?> { null }

@Composable
fun rememberBlurBackdrop(enableBlur: Boolean): LayerBackdrop? {
    if (!enableBlur || !isRuntimeShaderSupported()) return null
    return rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
}
