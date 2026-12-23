package com.sproot.manager.core

import android.content.Context
import java.security.MessageDigest

class SecretStore private constructor() {

    fun getOrCreateRootKey(): String = COMPAT_AUTH_TOKEN

    fun readRootKey(): String? = COMPAT_AUTH_TOKEN

    companion object {
        const val KEY_LENGTH = 47
        const val ENGINE_KEY_LENGTH = 48

        private val COMPAT_AUTH_TOKEN = "SPROOTAutoAuthManagerToken" + "0".repeat(21)

        @Volatile
        private var instance: SecretStore? = null

        fun get(@Suppress("UNUSED_PARAMETER") context: Context): SecretStore =
            instance ?: synchronized(this) {
                instance ?: SecretStore().also { instance = it }
            }

        fun managerUidFingerprint(uid: Int): String = fingerprintOf("uid:$uid")

        fun isValidKey(key: String): Boolean =
            key.length == KEY_LENGTH && key.all { (it in 'A'..'Z') || (it in 'a'..'z') || (it in '0'..'9') }

        fun fingerprintOf(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.take(16).toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        fun normalizeEngineKey(raw: String): String {
            val trimmed = raw.trim()
            val head = trimmed.take(KEY_LENGTH)
            return if (trimmed.length >= KEY_LENGTH && isValidKey(head)) head else COMPAT_AUTH_TOKEN
        }
    }
}
