package com.sproot.manager.core

import android.content.Context
import me.sproot.patch.NativeEngine
import java.io.File

object PatchEngine {

    const val LIB_NAME = "skrootpatch"
    const val LIB_FILE_NAME = "lib$LIB_NAME.so"

    const val JNI_BINDING_VERSION = 2

    @Volatile
    private var loadFailure: String? = null
    @Volatile
    private var loaded = false
    @Volatile
    private var lastReportFile: File? = null
    @Volatile
    private var lastAttemptedKey: String? = null

    data class EngineStatus(
        val path: String,
        val present: Boolean,
        val executable: Boolean,
        val aarch64: Boolean,
        val loaded: Boolean,
        val version: String?,
        val detail: String,
    )

    fun libraryFile(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, LIB_FILE_NAME)

    @Synchronized
    fun ensureLoaded(): String? {
        if (loaded) return null
        loadFailure?.let { return it }
        val failure: String? = try {
            System.loadLibrary(LIB_NAME)
            loaded = true
            null
        } catch (t: Throwable) {
            "加载 lib$LIB_NAME.so 失败：${t.javaClass.simpleName}: ${t.message}\n" +
                "常见原因：①APK 内缺 arm64-v8a/$LIB_FILE_NAME（CI 未拉到 skroot-engine-arm64 artifact）；" +
                "②ABI 不匹配（非 arm64 设备）；③符号缺失（引擎 JNI 入口应为 " +
                "Java_me_sproot_patch_NativeEngine_patch / _engineVersion）。"
        }
        loadFailure = failure
        return failure
    }

    fun version(): String? =
        if (ensureLoaded() == null) runCatching { NativeEngine.engineVersion() }.getOrNull() else null

    fun status(context: Context): EngineStatus {
        val file = libraryFile(context)
        val present = file.isFile
        val executable = present && file.canExecute()
        val aarch64 = present && Elf.isAarch64(file.absolutePath)
        val failure = ensureLoaded()
        val versionValue = if (failure == null) version() else null
        val detail = when {
            !present -> "APK 内缺少 arm64-v8a/$LIB_FILE_NAME（CI 未拉到 skroot-engine-arm64 artifact）"
            !aarch64 -> "文件存在但不是 AArch64 ELF（可能打入了错误架构产物）"
            failure != null -> failure
            versionValue == null -> "已加载，但 engineVersion() 未返回版本（ABI 不符）"
            else -> "已加载，引擎版本 $versionValue，JNI ABI v$JNI_BINDING_VERSION"
        }
        return EngineStatus(
            path = file.absolutePath,
            present = present,
            executable = executable,
            aarch64 = aarch64,
            loaded = failure == null,
            version = versionValue,
            detail = detail,
        )
    }

    fun patch(
        inFile: File,
        outFile: File,
        managerUid: Int,
        jsonFile: File,
        workDir: File,
    ): Int {
        ensureLoaded()?.let { throw IllegalStateException(it) }
        lastReportFile = File(outFile.absolutePath + ".report.json")
        lastAttemptedKey = null
        return NativeEngine.patch(
            inPath = inFile.absolutePath,
            outPath = outFile.absolutePath,
            managerUid = managerUid,
            jsonSink = jsonFile.absolutePath,
            workdir = workDir.absolutePath,
        )
    }

    fun lastError(): String? {
        val report = lastReportFile?.takeIf { it.isFile } ?: return null
        val text = runCatching { report.readText() }.getOrNull() ?: return null
        return extractField(text, "errors")
            ?: text.take(2000)
    }

    fun lastRootKey(): String? {
        val report = lastReportFile?.takeIf { it.isFile } ?: return null
        val text = runCatching { report.readText() }.getOrNull() ?: return null
        return MiniJson.string(text, "root_key") ?: lastAttemptedKey
    }

    private fun extractField(json: String, key: String): String? {
        val idx = json.indexOf("\"$key\"")
        if (idx < 0) return null
        val start = json.indexOf('[', idx).let { if (it < 0) json.indexOf(':', idx) else it }
        if (start < 0) return null
        val end = json.indexOf(']', start).let { if (it < 0) json.length else it }
        if (end <= start) return null
        val raw = json.substring(start, (end + 1).coerceAtMost(json.length)).trim()
        return raw.takeIf { it.isNotEmpty() && it != "[]" }
    }
}
