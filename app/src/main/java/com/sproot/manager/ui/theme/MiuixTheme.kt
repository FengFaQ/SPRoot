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
