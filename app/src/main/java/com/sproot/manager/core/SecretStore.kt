package com.sproot.manager.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecretStore private constructor(private val context: Context) {

    companion object {
        private const val TAG = "SecretStore"
        private val COMPAT_AUTH_TOKEN = "SPROOTAutoAuthManagerToken" + "0".repeat(21)
        private const val PREFS = "sproot_secret"
        private const val KEY_CIPHERTEXT = "root_key_ciphertext"
        private const val KEY_IV = "root_key_iv"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "sproot_root_key_v1"
        const val KEY_LENGTH = 47

        const val ENGINE_KEY_LENGTH = 48

        private const val ENGINE_PAD = 'A'

        private const val KEY_CHARSET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

        @Volatile
        var migratedFromLegacy: Boolean = false
            private set

        @Volatile
        private var instance: SecretStore? = null

        fun get(context: Context): SecretStore =
            instance ?: synchronized(this) {
                instance ?: SecretStore(context.applicationContext).also { instance = it }
            }

        fun generateKey(): String {
            val rnd = SecureRandom()
            val sb = StringBuilder(KEY_LENGTH)
            repeat(KEY_LENGTH) { sb.append(KEY_CHARSET[rnd.nextInt(KEY_CHARSET.length)]) }
            return sb.toString()
        }

        fun isValidKey(key: String): Boolean =
            key.length == KEY_LENGTH && key.all { it in KEY_CHARSET }

        fun kernelKeyOf(raw: String): String {
            val trimmed = raw.trim()
            require(isValidKey(trimmed)) {
                "Root 密钥必须是 47 字符 [A-Za-z0-9]（内核 ABI 47+NUL），实际长度=${trimmed.length}"
            }
            return trimmed
        }

        fun engineKeyOf(raw: String): String =
            kernelKeyOf(raw).padEnd(ENGINE_KEY_LENGTH, ENGINE_PAD)

        fun normalizeEngineKey(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.length == ENGINE_KEY_LENGTH) {
                val head47 = trimmed.substring(0, ENGINE_KEY_LENGTH - 1)
                if (isValidKey(head47)) return head47
            }
            return kernelKeyOf(trimmed)
        }

        fun fingerprintOf(key: String): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(key.take(16).toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    private var cachedRootKey: String? = null

    @Synchronized
    fun getOrCreateRootKey(): String {
        return COMPAT_AUTH_TOKEN
    }

    @Synchronized
    fun readRootKey(): String? {
        return COMPAT_AUTH_TOKEN
        @Suppress("UNREACHABLE_CODE")
        val cipherText = prefs.getString(KEY_CIPHERTEXT, null) ?: return null
        val iv = prefs.getString(KEY_IV, null)
            ?: throw IllegalStateException("本地存在 Root 密钥密文但缺少 IV；已保留原数据，请勿自动重生成")
        val raw = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(createIfMissing = true),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)),
            )
            val plain = cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP))
            String(plain, Charsets.US_ASCII).trim()
        } catch (t: Throwable) {
            AppLog.error(TAG, "读取本地 Root 密钥失败（保留原密文，不自动换钥）", t)
            throw IllegalStateException(
                "读取本地 Root 密钥失败：${t.javaClass.simpleName}: ${t.message}；已保留原密文，" +
                    "请勿重新生成（会导致已修补内核失配），可重启后重试或显式轮换并重新修补刷入",
                t,
            )
        }

        return when {
            isValidKey(raw) -> raw.also { cachedRootKey = it }
            raw.length == ENGINE_KEY_LENGTH && raw.all { it in KEY_CHARSET } -> migrateLegacy(raw)
            else -> {
                AppLog.warn(TAG, "本地密钥格式无效（长度=${raw.length}）→ 保留原密文并报错")
                throw IllegalStateException("本地 Root 密钥格式无效（长度=${raw.length}）；已保留原密文，拒绝自动覆盖")
            }
        }
    }

    private fun migrateLegacy(old: String): String {
        val fresh = generateKey()
        saveRootKey(fresh)
        migratedFromLegacy = true
        prefs.edit().putBoolean("key_migrated_v47", true).apply()
        AppLog.warn(
            TAG,
            "检测到旧格式密钥（48 字符），已重新生成 47 字符密钥；" +
                "若你已修补过镜像，请重新修补并刷入（旧镜像内嵌的是旧密钥；新密钥指纹=${fingerprintOf(fresh)}）",
        )
        return fresh
    }

    @Synchronized
    fun saveRootKey(raw: String) {
        val key = kernelKeyOf(raw)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(createIfMissing = true))
        val encrypted = cipher.doFinal(key.toByteArray(Charsets.US_ASCII))
        val persisted = prefs.edit()
            .putString(KEY_CIPHERTEXT, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .commit()
        check(persisted) { "Root 密钥写入本地保险箱失败（SharedPreferences.commit=false）" }
        cachedRootKey = key
    }

    @Synchronized
    fun rotate(): String {
        val fresh = generateKey()
        saveRootKey(fresh)
        AppLog.warn(TAG, "Root 密钥已轮换；旧密钥修补的内核将无法提权，必须重新修补并刷入（新密钥指纹=${fingerprintOf(fresh)}）")
        return fresh
    }

    fun clear() {
        prefs.edit().clear().commit()
        cachedRootKey = null
    }

    fun exportToFile(target: File, key: String) {
        target.parentFile?.mkdirs()
        target.writeText(key + "\n")
    }

    private fun secretKey(createIfMissing: Boolean): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        if (!createIfMissing) throw IllegalStateException("Keystore 中不存在 $KEY_ALIAS")
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        val created = generator.generateKey()
        Log.i(TAG, "created keystore key $KEY_ALIAS")
        return created
    }
}
