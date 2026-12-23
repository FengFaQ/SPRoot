package com.sproot.manager.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

enum class ColorMode(val value: Int) {
    SYSTEM(0),
    LIGHT(1),
    DARK(2),
    MONET_SYSTEM(3),
    MONET_LIGHT(4),
    MONET_DARK(5);

    companion object {
        fun fromValue(value: Int): ColorMode = entries.find { it.value == value } ?: SYSTEM
    }

    val isSystem: Boolean get() = value == 0 || value == 3
    val isDark: Boolean get() = value == 2 || value == 5
    val isMonet: Boolean get() = value >= 3

    fun toNonMonetMode(): Int = when (this) {
        MONET_SYSTEM -> SYSTEM.value
        MONET_LIGHT -> LIGHT.value
        MONET_DARK -> DARK.value
        else -> value
    }

    fun toMonetMode(): Int = when (this) {
        SYSTEM -> MONET_SYSTEM.value
        LIGHT -> MONET_LIGHT.value
        DARK -> MONET_DARK.value
        else -> value
    }
}

enum class PaletteStyle {
    TonalSpot,
    Neutral,
    Vibrant,
    Expressive,
    Rainbow,
    FruitSalad,
    Monochrome,
    Fidelity,
    Content,
    Cmf;

    fun toMiuix(): ThemePaletteStyle = when (this) {
        TonalSpot -> ThemePaletteStyle.TonalSpot
        Neutral -> ThemePaletteStyle.Neutral
        Vibrant -> ThemePaletteStyle.Vibrant
        Expressive -> ThemePaletteStyle.Expressive
        Rainbow -> ThemePaletteStyle.Rainbow
        FruitSalad -> ThemePaletteStyle.FruitSalad
        Monochrome -> ThemePaletteStyle.Monochrome
        Fidelity -> ThemePaletteStyle.Fidelity
        Content -> ThemePaletteStyle.Content
        Cmf -> ThemePaletteStyle.Cmf
    }
}

enum class ColorSpec {
    SPEC_2021,
    SPEC_2025;

    fun toMiuix(): ThemeColorSpec = when (this) {
        SPEC_2021 -> ThemeColorSpec.Spec2021
        SPEC_2025 -> ThemeColorSpec.Spec2025
    }

    companion object {
        fun fromName(name: String): ColorSpec =
            entries.find { it.name == name } ?: SPEC_2025
    }
}

val PaletteStyle.supportsSpec2025: Boolean
    get() = this == PaletteStyle.TonalSpot ||
        this == PaletteStyle.Neutral ||
        this == PaletteStyle.Vibrant ||
        this == PaletteStyle.Expressive
fun ColorSpec.effectiveFor(style: PaletteStyle): ColorSpec =
    if (this == ColorSpec.SPEC_2025 && !style.supportsSpec2025) ColorSpec.SPEC_2021 else this

data class AppSettings(
    val colorMode: ColorMode = ColorMode.SYSTEM,
    val keyColor: Int = 0,
    val paletteStyle: PaletteStyle = PaletteStyle.TonalSpot,
    val colorSpec: ColorSpec = ColorSpec.SPEC_2025,
    val enableBlur: Boolean = true,
)

val LocalColorMode = staticCompositionLocalOf { 0 }

val LocalEnableBlur = staticCompositionLocalOf { true }

val LocalModuleDescriptionMaxLines = staticCompositionLocalOf { DEFAULT_MODULE_DESCRIPTION_MAX_LINES }

const val DEFAULT_MODULE_DESCRIPTION_MAX_LINES = 4

@Composable
@ReadOnlyComposable
fun isInDarkTheme(): Boolean {
    return when (LocalColorMode.current) {
        ColorMode.LIGHT.value, ColorMode.MONET_LIGHT.value -> false
        ColorMode.DARK.value, ColorMode.MONET_DARK.value -> true
        else -> isSystemInDarkTheme()
    }
}
