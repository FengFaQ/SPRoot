package com.sproot.manager.ui.theme

import android.content.Context

object ThemePrefs {

    private const val PREFS = "sproot_theme"
    private const val KEY_COLOR_MODE = "color_mode"
    private const val KEY_KEY_COLOR = "key_color"
    private const val KEY_PALETTE_STYLE = "palette_style"
    private const val KEY_COLOR_SPEC = "color_spec"
    private const val KEY_ENABLE_BLUR = "enable_blur"
    private const val KEY_NAVIGATION_RAIL_EXPANDED = "navigation_rail_expanded"
    private const val KEY_MODULE_DESCRIPTION_MAX_LINES = "module_description_max_lines"
    private const val KEY_PAGE_SCALE = "page_scale"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadColorMode(context: Context): Int = prefs(context).getInt(KEY_COLOR_MODE, ColorMode.SYSTEM.value)

    fun saveColorMode(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_COLOR_MODE, value).apply()
    }

    fun loadKeyColor(context: Context): Int = prefs(context).getInt(KEY_KEY_COLOR, 0)

    fun saveKeyColor(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_KEY_COLOR, value).apply()
    }

    fun loadPaletteStyle(context: Context): String =
        prefs(context).getString(KEY_PALETTE_STYLE, PaletteStyle.TonalSpot.name) ?: PaletteStyle.TonalSpot.name

    fun savePaletteStyle(context: Context, value: String) {
        prefs(context).edit().putString(KEY_PALETTE_STYLE, value).apply()
    }

    fun loadColorSpec(context: Context): String =
        prefs(context).getString(KEY_COLOR_SPEC, ColorSpec.SPEC_2025.name) ?: ColorSpec.SPEC_2025.name

    fun saveColorSpec(context: Context, value: String) {
        prefs(context).edit().putString(KEY_COLOR_SPEC, value).apply()
    }

    fun loadEnableBlur(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLE_BLUR, true)

    fun saveEnableBlur(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLE_BLUR, value).apply()
    }

    fun loadNavigationRailExpanded(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NAVIGATION_RAIL_EXPANDED, true)

    fun saveNavigationRailExpanded(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_NAVIGATION_RAIL_EXPANDED, value).apply()
    }

    fun loadModuleDescriptionMaxLines(context: Context): Int =
        prefs(context).getInt(KEY_MODULE_DESCRIPTION_MAX_LINES, DEFAULT_MODULE_DESCRIPTION_MAX_LINES)

    fun saveModuleDescriptionMaxLines(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_MODULE_DESCRIPTION_MAX_LINES, value).apply()
    }

    fun loadPageScale(context: Context): Float = prefs(context).getFloat(KEY_PAGE_SCALE, 1f)

    fun savePageScale(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_PAGE_SCALE, value).apply()
    }

    fun load(context: Context): AppSettings = AppSettings(
        colorMode = ColorMode.fromValue(loadColorMode(context)),
        keyColor = loadKeyColor(context),
        paletteStyle = PaletteStyle.entries.find { it.name == loadPaletteStyle(context) } ?: PaletteStyle.TonalSpot,
        colorSpec = ColorSpec.fromName(loadColorSpec(context)),
        enableBlur = loadEnableBlur(context),
    )

    fun save(context: Context, settings: AppSettings) {
        prefs(context).edit()
            .putInt(KEY_COLOR_MODE, settings.colorMode.value)
            .putInt(KEY_KEY_COLOR, settings.keyColor)
            .putString(KEY_PALETTE_STYLE, settings.paletteStyle.name)
            .putString(KEY_COLOR_SPEC, settings.colorSpec.name)
            .putBoolean(KEY_ENABLE_BLUR, settings.enableBlur)
            .apply()
    }
}
