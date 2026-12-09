package com.sproot.manager.ui.component

import androidx.compose.runtime.Stable

/**
 * 逐行移植 KernelSU `ui/component/SearchStatus.kt`（17 行）。
 *
 * 页面级搜索状态机：一个 `label`（提示语）+ `searchText`（查询串）+ `current`（展开态）
 * + `resultStatus`（结果区状态）。KSU 的每个列表页（模块/超级用户/设置）都把这一个对象
 * 放在 ViewModel 里，`Scaffold` 的标题栏、`SearchPager` 的覆盖层共用它，避免两套状态漂移。
 */
@Stable
data class SearchStatus(
    val label: String,
    val searchText: String = "",
    val current: Status = Status.COLLAPSED,
    val resultStatus: ResultStatus = ResultStatus.DEFAULT,
) {
    fun isCollapsed() = current == Status.COLLAPSED
    fun shouldExpand() = current == Status.EXPANDED
}

enum class Status {
    EXPANDED,
    COLLAPSED,
}

enum class ResultStatus {
    DEFAULT,
    EMPTY,
    LOAD,
    SHOW,
}
