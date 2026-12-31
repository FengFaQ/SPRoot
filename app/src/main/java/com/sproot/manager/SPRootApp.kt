package com.sproot.manager

import android.app.Application
import com.sproot.manager.core.AppLog
import com.sproot.manager.core.CrashHandler
import com.sproot.manager.core.DaemonBootstrap

class SPRootApp : Application() {
    override fun onCreate() {
        super.onCreate()
        runCatching { CrashHandler.install(this) }
            .onFailure { android.util.Log.e("SPRootApp", "崩溃兜底安装失败", it) }
        runCatching { AppLog.init(this) }
            .onFailure { android.util.Log.e("SPRootApp", "日志初始化失败", it) }
        runCatching {
            AppLog.info("App", "SPRoot Manager 启动 v${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})")
        }
        runCatching {
            val dir = java.io.File(filesDir, "exec-keys")
            val stale = dir.listFiles()?.filter { it.isFile } ?: emptyList()
            stale.forEach { f ->
                if (!f.delete()) AppLog.warn("App", "临时密钥残留删除失败：${f.absolutePath}")
            }
            if (stale.isNotEmpty()) AppLog.warn("App", "启动清理 exec-keys 残留 ${stale.size} 个")
        }.onFailure { android.util.Log.e("SPRootApp", "exec-keys 启动清理失败", it) }
        runCatching {
            if (com.sproot.manager.core.InstallState.reconcileStalePatching(this)) {
                AppLog.warn("App", "检测到过期的 PATCHING 状态，已调和（详见 InstallState 日志）")
            }
        }.onFailure { android.util.Log.e("SPRootApp", "PATCHING 过期调和失败", it) }
        Thread {
            runCatching {
                com.sproot.manager.core.InstallState.reconcileOrphanedPatching(
                    this,
                    processAlive = com.sproot.manager.core.PatchPipeline.isRunning(),
                )
            }
            runCatching { DaemonBootstrap.ensure(this, "cold_start") }
                .onFailure { AppLog.warn("App", "冷启动自引导/状态探测异常（不影响使用）：${it.message}") }
        }.apply { isDaemon = true }.start()
    }
}
