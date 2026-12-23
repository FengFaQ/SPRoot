package com.sproot.manager.core

import android.graphics.drawable.Drawable

enum class AuthState(val wire: String, val label: String) {
    ALLOW("allow", "允许"),
    DENY("deny", "拒绝"),

    NONE("none", "未授权");

    companion object {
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

data class AuthApp(
    val uid: Int,
    val packageName: String,
    val label: String,
    val state: AuthState,
    val firstInstallTime: Long = 0L,
    val lastUpdateTime: Long = 0L,
    val lastGrantAt: Long = 0L,
    val lastDenyAt: Long = 0L,
    val requestCount: Int = 0,
    val icon: Drawable? = null,
    val toUid: Int = 0,
    val sctx: String = "",
    val exclude: Boolean = false,
)

data class AuthLogEntry(
    val ts: Long,
    val iso: String,
    val uid: Int,
    val packageName: String?,
    val event: String,
    val state: String?,
    val decision: String?,
    val cmdName: String?,
    val detail: String?,
)

data class AuthOpResult(
    val ok: Boolean,
    val supported: Boolean,
    val message: String,
    val raw: String = "",
)
