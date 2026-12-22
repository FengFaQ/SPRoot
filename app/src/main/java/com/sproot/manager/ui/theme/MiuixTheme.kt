package com.sproot.manager.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * 全局主题（照抄 KernelSU `ui/theme/MiuixTheme.kt` 的 miuix 分支）。
 *
 * 与 KSU 的差异（均为「只抄 miuix 版」的直接结果）：
 *  - 不引入 materialkolor / material3。KSU 用 material3 的 `dynamicDarkColorScheme`
 *    取系统动态色，本项目用 miuix 自带的 [ColorSchemeMode.MonetSystem] / `MonetLight` / `MonetDark`，
 *    完全等价且不需要额外依赖；
 *  - `ColorSpec` 只有 Spec2021 / Spec2025（miuix 无 SPEC_2026），见 [ColorSpec]；
 *  - 调色板风格按 [AppSettings.paletteStyle] 走，仅在设了强调色时才有可见差异。
 */
@Composable
fun SPRootTheme(
    appSettings: AppSettings = AppSettings(),
    content: @Composable () -> Unit,
) {
    val systemDarkTheme = isSystemInDarkTheme()
    val darkTheme = appSettings.colorMode.isDark ||
        (appSettings.colorMode.isSystem && systemDarkTheme)
    val keyColor = appSettings.keyColor.takeIf { it != 0 }?.let { Color(it) }
    val paletteStyle = appSettings.paletteStyle
    val colorSpec = appSettings.colorSpec.effectiveFor(paletteStyle)

    val controller = remember(appSettings.colorMode, appSettings.keyColor, paletteStyle, colorSpec, darkTheme) {
        ThemeController(
            colorSchemeMode = when (appSettings.colorMode) {
                ColorMode.SYSTEM -> ColorSchemeMode.System
                ColorMode.LIGHT -> ColorSchemeMode.Light
                ColorMode.DARK -> ColorSchemeMode.Dark
                ColorMode.MONET_SYSTEM -> ColorSchemeMode.MonetSystem
                ColorMode.MONET_LIGHT -> ColorSchemeMode.MonetLight
                ColorMode.MONET_DARK -> ColorSchemeMode.MonetDark
            },
            keyColor = keyColor,
            isDark = darkTheme,
            paletteStyle = paletteStyle.toMiuix(),
            colorSpec = colorSpec.toMiuix(),
        )
    }

    MiuixTheme(
        controller = controller,
        content = {
            CompositionLocalProvider(
                LocalContentColor provides MiuixTheme.colorScheme.onBackground,
                LocalColorMode provides appSettings.colorMode.value,
            ) {
                content()
            }
        },
    )
}
