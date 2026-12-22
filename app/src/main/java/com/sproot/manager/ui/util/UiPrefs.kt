package com.sproot.manager.ui.util

import android.content.Context

/**
 * 页面级「视图偏好」的持久化 —— 排序维度、反向排序、筛选档位这类**用户选完就该记住**的选择。
 *
 * 为什么必须落盘而不是只放在 `remember { mutableStateOf(...) }` 里：
 * 主分页用 `HorizontalPager(beyondViewportPageCount = 1)`，离开两屏之外的页面会被回收
 * （composition 销毁），`remember` 的状态随之丢失 —— 用户在第 3 页选了「按 UID 排序」，
 * 滚到第 1 页再回来就变回默认值。KSU 把这类选择存在 `SettingsRepository` 里（见
 * `SuperUserViewModel` 的 `superuserSortOption` / `showSystemApps` 等键），SPRoot 用本对象对应。
 *
 * 与 [com.sproot.manager.ui.theme.ThemePrefs] 分开是刻意的：主题偏好属于「外观」，
 * 换主题时整棵 UI 重算；这里是「列表怎么摆」，两者语义与生命周期都不同，混在一个
 * SharedPreferences 里会让 `AppSettings` 这个数据类越来越胖。
 *
 * 枚举一律**按名字**存取（不按序号）：枚举增删成员时旧值不会错位成另一个成员。
 * 读出来的名字由调用方用 `entries.firstOrNull { it.name == raw }` 自行匹配，
 * 匹配不上就回落默认值 —— 这样本对象不必知道各页面的私有枚举类型。
 *
 * 所有 setter 都是 `apply()`（异步落盘、内存立即生效），可直接写在点击回调里。
 */
object UiPrefs {

    private const val PREFS = "sproot_ui"

    // ---- 授权页（AuthPager）：排序维度 / 反向 / 显示系统应用 ----
    private const val KEY_AUTH_SORT = "auth_sort"
    private const val KEY_AUTH_SORT_REVERSED = "auth_sort_reversed"
    private const val KEY_AUTH_SHOW_SYSTEM = "auth_show_system_apps"

    // ---- 模块页（ModulePager）：KSU 的两个独立排序开关 ----
    private const val KEY_MODULE_SORT_ENABLED_FIRST = "module_sort_enabled_first"
    private const val KEY_MODULE_SORT_ACTION_FIRST = "module_sort_action_first"
    /** 旧版单选排序键：仅用于迁移已落盘偏好，不再写入。 */
    private const val KEY_MODULE_SORT = "module_sort"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------------------------------------------------------------- 授权页

    /** 返回上次选的排序维度名；从未选过返回 null（调用方回落默认项）。 */
    fun loadAuthSortName(context: Context): String? =
        prefs(context).getString(KEY_AUTH_SORT, null)

    fun saveAuthSortName(context: Context, name: String) {
        prefs(context).edit().putString(KEY_AUTH_SORT, name).apply()
    }

    /** 反向排序；KSU 把它并进 `superuserSortOption` 的低位，这里拆成独立键更直观。 */
    fun loadAuthSortReversed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTH_SORT_REVERSED, false)

    fun saveAuthSortReversed(context: Context, reversed: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTH_SORT_REVERSED, reversed).apply()
    }

    /**
     * 是否在授权列表里同时显示系统应用（KSU `superuserShowSystemApps`，默认 false）。
     *
     * 默认关：一个正常手机 200+ 系统应用，全列出来会把用户真正要处理的几个用户应用淹没。
     * 但已授权的系统应用不受此开关影响（见 [com.sproot.manager.core.AuthRepository.unifiedList]）——
     * 「授权过的」必须永远可见，否则用户撤不掉。
     */
    fun loadAuthShowSystemApps(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTH_SHOW_SYSTEM, false)

    fun saveAuthShowSystemApps(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTH_SHOW_SYSTEM, show).apply()
    }

    // ---------------------------------------------------------------- 模块页

    /**
     * 「已启用优先」/「可执行优先」—— 照抄 KSU `SettingsRepositoryImpl` 的两个布尔偏好，
     * 默认都是 false（与 KSU 一致：默认仅按 id 排序，已启用的元模块置顶）。
     * 旧版单选值 `ENABLED_FIRST` 迁移为 enabled=true，避免升级后丢用户选择。
     */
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
