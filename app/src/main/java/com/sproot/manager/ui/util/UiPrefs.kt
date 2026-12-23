package com.sproot.manager.ui.util

import android.content.Context

object UiPrefs {

    private const val PREFS = "sproot_ui"

    private const val KEY_AUTH_SORT = "auth_sort"
    private const val KEY_AUTH_SORT_REVERSED = "auth_sort_reversed"
    private const val KEY_AUTH_SHOW_SYSTEM = "auth_show_system_apps"

    private const val KEY_MODULE_SORT_ENABLED_FIRST = "module_sort_enabled_first"
    private const val KEY_MODULE_SORT_ACTION_FIRST = "module_sort_action_first"
    private const val KEY_MODULE_SORT = "module_sort"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)


    fun loadAuthSortName(context: Context): String? =
        prefs(context).getString(KEY_AUTH_SORT, null)

    fun saveAuthSortName(context: Context, name: String) {
        prefs(context).edit().putString(KEY_AUTH_SORT, name).apply()
    }

    fun loadAuthSortReversed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTH_SORT_REVERSED, false)

    fun saveAuthSortReversed(context: Context, reversed: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTH_SORT_REVERSED, reversed).apply()
    }

    fun loadAuthShowSystemApps(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTH_SHOW_SYSTEM, false)

    fun saveAuthShowSystemApps(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTH_SHOW_SYSTEM, show).apply()
    }


    fun loadModuleSortEnabledFirst(context: Context): Boolean {
        val p = prefs(context)
        if (p.contains(KEY_MODULE_SORT_ENABLED_FIRST)) {
            return p.getBoolean(KEY_MODULE_SORT_ENABLED_FIRST, false)
        }
        return p.getString(KEY_MODULE_SORT, null) == "ENABLED_FIRST"
    }

    fun saveModuleSortEnabledFirst(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_MODULE_SORT_ENABLED_FIRST, enabled).apply()
    }

    fun loadModuleSortActionFirst(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MODULE_SORT_ACTION_FIRST, false)

    fun saveModuleSortActionFirst(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_MODULE_SORT_ACTION_FIRST, enabled).apply()
    }
}
