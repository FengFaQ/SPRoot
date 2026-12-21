package com.sproot.manager.core

import android.graphics.drawable.Drawable

/**
 * Root 授权模型（D：授权管理页）。
 *
 * ## 权威契约（apd commit d6c9ecb，apd-dev 已落地）
 * - 列表：`apd auth list --json` → **裸数组**，每项字段
 *   `{uid, package, label, app_icon_path, state, last_grant_at, last_deny_at,
 *     request_count, to_uid, sctx, exclude}`
 *   - `label`/`app_icon_path` 恒为 `null`（apd 侧无 PackageManager）→ **App 侧按 package 解析**
 *   - `last_grant_at`/`last_deny_at` 为 **unix 秒**
 * - 设置：`apd auth set --uid <uid> --state allow|deny --json` →
 *   `{ok, uid, state, previous, package, changed}`
 * - 撤销：`apd auth revoke --uid <uid> --json` → 同结构
 * - 日志：`apd auth log --json --limit N` → 裸数组（最新在前），每项
 *   `{ts, iso, uid, package, event, state, decision, previous, cmd_name, cmd_args, cmd_sha256, detail}`
 *
 * ## 严格白名单语义（对齐 KernelSU / APatch）
 * - `allow`：允许提权；
 * - `deny` / 没有记录：静默拒绝，不弹窗、不自动询问、绝不隐式放行。
 * - 只有用户在授权管理中手动把应用设为「允许」，该应用才进入白名单。
 *   管理器自身通过 Keystore 密钥 + root-exec 工作，不依赖本表。
 * - 旧版本落盘的 `ask` 在 apd 侧迁移为 `deny`；管理器遇到历史 `ask` 也按拒绝显示。
 *
 * ## 默认态
 * 默认授权态是拒绝：新应用不会因为安装、运行或请求 root 而获得任何权限。
 */
enum class AuthState(val wire: String, val label: String) {
    ALLOW("allow", "允许"),
    DENY("deny", "拒绝"),

    /** 客户端展示态：apd auth list 里没有该应用 → 未授权（默认态）；不对应任何 wire 值。 */
    NONE("none", "未授权");

    companion object {
        /** 宽容解析：缺失/空 → [NONE]；历史 `ask` 与任何未知非空值 → [DENY]（最保守）。 */
        fun fromWire(raw: String?): AuthState {
            val v = raw?.trim()?.lowercase()
            if (v.isNullOrEmpty() || v == "null") return NONE
            return when (v) {
                "allow" -> ALLOW
                "deny", "ask" -> DENY
                else -> DENY
            }
        }
    }
}

/** 单个被管理的应用（uid + 包名 + 当前授权态 + 统计 + App 侧解析出的名称/图标）。 */
data class AuthApp(
    val uid: Int,
    val packageName: String,
    val label: String,
    val state: AuthState,
    /**
     * PackageManager 的 `firstInstallTime` / `lastUpdateTime`（unix 毫秒）。
     *
     * apd 只维护授权表，不感知应用安装时间；这两个字段由管理器在枚举已安装应用时补齐。
     * 仅存在于 apd 授权表、PackageManager 已枚举不到的历史 uid 保持 0L。
     * 用于复刻 KSU 授权页的「安装时间 / 更新时间」排序与「最近安装」默认搜索页。
     */
    val firstInstallTime: Long = 0L,
    val lastUpdateTime: Long = 0L,
    /** unix 毫秒（apd 给的是秒，Repository 已换算） */
    val lastGrantAt: Long = 0L,
    val lastDenyAt: Long = 0L,
    val requestCount: Int = 0,
    /** App 侧 PackageManager 解析的应用图标；解析不到（包不存在）为 null → UI 用通用图标 */
    val icon: Drawable? = null,
    val toUid: Int = 0,
    val sctx: String = "",
    val exclude: Boolean = false,
)

/** 审计日志条目（apd 只给脱敏信息：无完整命令、无密钥；UI 不补全不猜测）。 */
data class AuthLogEntry(
    /** unix 毫秒 */
    val ts: Long,
    val iso: String,
    val uid: Int,
    val packageName: String?,
    /** request | set_state | revoke | grant | migrate */
    val event: String,
    /** allow | deny | ask（历史日志）| null */
    val state: String?,
    /** allow | deny | ask_pending | null */
    val decision: String?,
    val cmdName: String?,
    val detail: String?,
)

/** 授权操作（set/revoke）的返回；[supported] 区分"契约不匹配/未接入"与"业务失败"。 */
data class AuthOpResult(
    val ok: Boolean,
    val supported: Boolean,
    val message: String,
    val raw: String = "",
)
