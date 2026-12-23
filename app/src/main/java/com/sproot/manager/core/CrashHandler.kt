package com.sproot.manager.core

import android.content.Context
import android.os.Build
import android.os.Looper
import android.util.Log
import com.sproot.manager.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashHandler {

    private const val TAG = "Crash"
    private const val DIR = "crash"

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val report = runCatching { writeReport(app, thread, error) }.getOrNull()
            runCatching {
                AppLog.error(TAG, "未捕获异常（thread=${thread.name}）证据=${report?.absolutePath ?: "写入失败"}", error)
            }
            val isMain = thread === Looper.getMainLooper().thread
            if (!isMain) {
                return@setDefaultUncaughtExceptionHandler
            }
            previous?.uncaughtException(thread, error)
        }
        installed = true
        AppLog.info(TAG, "崩溃兜底已安装（后台线程异常只记录不闪退；证据写入 filesDir/crash 并尽力导出 Downloads/SPRoot）")
    }

    fun reports(context: Context): List<File> =
        File(context.filesDir, DIR).listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    private fun writeReport(app: Context, thread: Thread, error: Throwable): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
        val text = buildString {
            append("SPRoot Manager 崩溃报告\n")
            append("时间: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())).append('\n')
            append("线程: ").append(thread.name).append('\n')
            append("版本: ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.BUILD_TYPE).append(")\n")
            append("机型: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            append("ABI: ").append(Build.SUPPORTED_ABIS.joinToString(",")).append('\n')
            append("\n--- 堆栈 ---\n")
            append(Log.getStackTraceString(error))
            append("\n--- 最近日志（最多 200 行）---\n")
            append(
                runCatching {
                    AppLog.currentLogFile()?.readLines()?.takeLast(200)?.joinToString("\n")
                }.getOrNull() ?: "（AppLog 不可用）",
            )
        }
        val dir = File(app.filesDir, DIR).apply { mkdirs() }
        val local = File(dir, "crash-$stamp.txt").apply { writeText(text) }
        runCatching { Exporter.exportToDownloads(app, local, "crash-$stamp.txt") }
        return local
    }
}
