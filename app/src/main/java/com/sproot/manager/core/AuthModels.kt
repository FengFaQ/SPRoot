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
 * - 设置：`apd auth set --uid <uid> --state allow|deny|ask --json` →
 *   `{ok, uid, state, previous, package, changed}`
 * - 撤销：`apd auth revoke --uid <uid> --json` → 同结构
 * - 日志：`apd auth log --json --limit N` → 裸数组（最新在前），每项
 *   `{ts, iso, uid, package, event, state, decision, previous, cmd_name, cmd_args, cmd_sha256, detail}`
 *
 * ## 三态语义
 * - `allow`：允许提权；
 * - `deny`：拒绝；
 * - `ask`：询问用户。daemon 把请求挂到 root-only 文件卷（`auth_pending/<id>.json`），
 *   管理器前台轮询 `apd auth pending --json` 并用 [AuthRepository.respond] 回答；
 *   60 秒内无人应答或管理器不在前台时按 `ask_pending` 拒绝，绝不默认放行。
 *
 * ## 默认态
 * 默认授权态是 `ask` → 新安装应用第一次请求 root 会触发管理器询问；
 * 管理器不在前台或超时未答则被拒。
 */
enum class AuthState(val wire: String, val label: String) {
    ALLOW("allow", "允许"),
    DENY("deny", "拒绝"),
    ASK("ask", "待询问"),

    /** 客户端展示态：apd auth list 里没有该应用 → 未授权（默认态）；不对应任何 wire 值。 */
    NONE("none", "未授权");

    companion object {
        /** 宽容解析：缺失/空 → [NONE]（未授权）；未知非空值 → [DENY]（最保守），原始值仍写日志便于排查。 */
        fun fromWire(raw: String?): AuthState {
            val v = raw?.trim()?.lowercase()
            if (v.isNullOrEmpty() || v == "null") return NONE
            return entries.firstOrNull { it.wire == v } ?: DENY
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
    /** allow | deny | ask | null */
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

/** `apd auth pending --json` 的一条待确认 Root 请求（时间已换算为 unix 毫秒）。 */
data class PendingAuthRequest(
    val id: String,
    val uid: Int,
    val packageName: String?,
    val command: String,
    val createdAt: Long,
    val expiresAt: Long,
)
