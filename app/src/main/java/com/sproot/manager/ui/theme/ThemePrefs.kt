package com.sproot.manager.ui.theme

import android.content.Context

/**
 * 主题与界面偏好持久化（SharedPreferences）。
 *
 * 与 KernelSU 的 `SettingsRepository` 等价，但只存 UI 需要的几项：
 *  - [loadColorMode]/[saveColorMode]：跟随系统 / 浅色 / 深色；
 *  - [loadKeyColor]/[saveKeyColor]：强调色 ARGB（0 = 默认）；
 *  - [loadEnableBlur]/[saveEnableBlur]：是否启用玻璃模糊；
 *  - [loadNavigationRailExpanded]/[saveNavigationRailExpanded]：平板侧栏是否展开；
 *  - [loadModuleDescriptionMaxLines]/[saveModuleDescriptionMaxLines]：模块简介默认行数。
 */
object ThemePrefs {

    private const val PREFS = "sproot_theme"
    private const val KEY_COLOR_MODE = "color_mode"
    private const val KEY_KEY_COLOR = "key_color"
    private const val KEY_ENABLE_BLUR = "enable_blur"
    private const val KEY_NAVIGATION_RAIL_EXPANDED = "navigation_rail_expanded"
    private const val KEY_MODULE_DESCRIPTION_MAX_LINES = "module_description_max_lines"

    fun loadColorMode(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_COLOR_MODE, ColorMode.SYSTEM.value)

    fun saveColorMode(context: Context, value: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_COLOR_MODE, value).apply()
    }

    fun loadKeyColor(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_KEY_COLOR, 0)

    fun saveKeyColor(context: Context, value: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_KEY_COLOR, value).apply()
    }

    fun loadEnableBlur(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLE_BLUR, true)

    fun saveEnableBlur(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLE_BLUR, value).apply()
    }

    fun loadNavigationRailExpanded(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_NAVIGATION_RAIL_EXPANDED, true)

    fun saveNavigationRailExpanded(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_NAVIGATION_RAIL_EXPANDED, value)
            .apply()
    }

    fun loadModuleDescriptionMaxLines(context: Context): Int = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getInt(KEY_MODULE_DESCRIPTION_MAX_LINES, DEFAULT_MODULE_DESCRIPTION_MAX_LINES)

    fun saveModuleDescriptionMaxLines(context: Context, value: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_MODULE_DESCRIPTION_MAX_LINES, value).apply()
    }

    fun load(context: Context): AppSettings = AppSettings(
        colorMode = ColorMode.fromValue(loadColorMode(context)),
        keyColor = loadKeyColor(context),
        enableBlur = loadEnableBlur(context),
    )
}
