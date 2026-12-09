package com.sproot.manager.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

/**
 * 主题模式（照抄 KernelSU `ui/theme/Theme.kt` 的取值集合）。
 *
 * 与 KSU 的差异：
 *  - 去掉 `DARK_AMOLED`：KSU 的 miuix 分支并不使用它（没有任何页面写入 6），
 *    保留一个永远选不到的枚举值只会误导；
 *  - Monet 取色不依赖 materialkolor / material3 —— miuix 自带
 *    `ColorSchemeMode.MonetSystem/MonetLight/MonetDark`，因此 Monet 是「模式」的一部分，
 *    与 KSU 的语义（monet 是色系来源，与非 monet 模式一一对应）保持一致。
 */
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

    /** 切到「非 Monet」的对应模式（System→System、Light→Light、Dark→Dark）。 */
    fun toNonMonetMode(): Int = when (this) {
        MONET_SYSTEM -> SYSTEM.value
        MONET_LIGHT -> LIGHT.value
        MONET_DARK -> DARK.value
        else -> value
    }

    /** 切到「Monet」的对应模式，用于「启用 Monet」开关。 */
    fun toMonetMode(): Int = when (this) {
        SYSTEM -> MONET_SYSTEM.value
        LIGHT -> MONET_LIGHT.value
        DARK -> MONET_DARK.value
        else -> value
    }
}

/**
 * 调色板风格（对应 miuix `ThemePaletteStyle`，取值一一对齐，含 `Cmf`）。
 */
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

/**
 * 色彩规范版本（对应 miuix `ThemeColorSpec`）。
 *
 * KSU 用的是 materialkolor 的 `ColorSpec.SpecVersion`（含 SPEC_2026），
 * miuix 只提供 Spec2021 / Spec2025 —— 这里退化为两值；
 * `Cmf` 风格在 miuix 里没有专门的规范，退到 Spec2021（见 [effectiveFor]）。
 */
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

/** 只有 Spec2025 完整支持的调色板；其余风格退回 Spec2021（对齐 KSU `supportsSpec2025`）。 */
val PaletteStyle.supportsSpec2025: Boolean
    get() = this == PaletteStyle.TonalSpot ||
        this == PaletteStyle.Neutral ||
        this == PaletteStyle.Vibrant ||
        this == PaletteStyle.Expressive
/** 把用户选的色彩规范夹到该风格真正支持的那一档。 */
fun ColorSpec.effectiveFor(style: PaletteStyle): ColorSpec =
    if (this == ColorSpec.SPEC_2025 && !style.supportsSpec2025) ColorSpec.SPEC_2021 else this

/** 设置项「主题」的完整状态。 */
data class AppSettings(
    val colorMode: ColorMode = ColorMode.SYSTEM,
    /** ARGB；0 = 不使用固定强调色（miuix 默认灰阶） */
    val keyColor: Int = 0,
    /** 调色板风格；仅 `keyColor != 0` 时生效 */
    val paletteStyle: PaletteStyle = PaletteStyle.TonalSpot,
    /** 色彩规范；仅 `keyColor != 0` 时生效 */
    val colorSpec: ColorSpec = ColorSpec.SPEC_2025,
    /** 玻璃模糊开关（对应 KernelSU 的「启用模糊效果」） */
    val enableBlur: Boolean = true,
)

val LocalColorMode = staticCompositionLocalOf { 0 }

/** 顶栏/底栏毛玻璃开关（由 AppSettings.enableBlur 驱动；低版本自动退化，见 util/BlurExt）。 */
val LocalEnableBlur = staticCompositionLocalOf { true }

/** 模块简介默认展开行数（对应 KernelSU 的 `LocalModuleDescriptionMaxLines`）。 */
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
