package com.sproot.manager.core

import android.content.Context
import java.io.File

object DaemonBootstrap {

    private const val TAG = "Bootstrap"
    private const val PREFS = "sproot_daemon_bootstrap"
    private const val DEPLOYED_DAEMON = "/data/adb/apd"
    private const val DEPLOYED_KEY = "/data/adb/sproot/key"

    private const val MIN_INTERVAL_MS = 15_000L

    enum class State { RUNNING, STARTED, NOT_DEPLOYED, FAILED }

    data class Result(
        val state: State,
        val message: String,
        val stage: String,
        val at: Long,
    ) {
        val alive: Boolean get() = state == State.RUNNING || state == State.STARTED
        val isNormalInitial: Boolean get() = state == State.NOT_DEPLOYED

        fun describe(): String = "state=${state.name} stage=$stage：$message"
    }

    fun load(context: Context): Result? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val state = prefs.getString("state", null) ?: return null
        val parsed = runCatching { State.valueOf(state) }.getOrNull() ?: return null
        return Result(
            state = parsed,
            message = prefs.getString("message", "") ?: "",
            stage = prefs.getString("stage", "") ?: "",
            at = prefs.getLong("at", 0L),
        )
    }

    private fun save(context: Context, result: Result): Result {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("state", result.state.name)
            .putString("message", result.message)
            .putString("stage", result.stage)
            .putLong("at", result.at)
            .apply()
        AppLog.info(TAG, "daemon 自引导：${result.describe()}")
        return result
    }

    private const val PROBE_TIMEOUT_SEC = 5

    @Synchronized
    fun ensure(context: Context, source: String): Result = ensure(context, source, startAttempts = 6)

    @Synchronized
    fun ensure(context: Context, source: String, startAttempts: Int): Result {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            AppLog.error(TAG, "内部错误：DaemonBootstrap.ensure 不允许在主线程执行（已跳过，不阻塞 UI）")
            return Result(State.FAILED, "自引导被跳过：不允许在主线程执行", "main_thread_guard", System.currentTimeMillis())
        }
        val now = System.currentTimeMillis()
        val cached = load(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastAt = prefs.getLong("at", 0L)
        if (cached?.state == State.RUNNING && now - lastAt in 0..MIN_INTERVAL_MS) {
            return cached
        }

        val probe = runCatching { ApdSelfTest.run(context, timeoutSec = PROBE_TIMEOUT_SEC) }.getOrElse { error ->
            return save(
                context,
                Result(
                    State.FAILED,
                    "自检异常：${error.javaClass.simpleName}: ${error.message}",
                    "unknown",
                    now,
                ),
            )
        }
        var effectiveProbe = probe
        when (probe.stage) {
            "daemon_ready" -> {
                markInstalled(context, probe)
                syncDeployedBinaryIfSkewed(context)
                return save(context, Result(State.RUNNING, "AP 守护已在运行", probe.stage, now))
            }
            "undeployed", "no_ap_binary", "needs_repair" -> {
                val autoKey = runCatching { SecretStore.get(context).getOrCreateRootKey() }.getOrNull()
                    ?: return save(context, Result(State.FAILED, "自动认证初始化失败", probe.stage, now))
                val sourceDir = context.applicationInfo.nativeLibraryDir
                AppLog.info(TAG, "自动配置 SPRoot：deploy --source $sourceDir")
                val dep = ApdClient.deployApd(context, autoKey, sourceDir)
                if (!dep.ok) {
                    return save(
                        context,
                        Result(
                            State.FAILED,
                            "自动部署失败：${dep.describe()} ${dep.stderr.take(240)}",
                            probe.stage,
                            System.currentTimeMillis(),
                        ),
                    )
                }
                effectiveProbe = ApdSelfTest.run(context, timeoutSec = PROBE_TIMEOUT_SEC)
                if (effectiveProbe.stage == "daemon_ready") {
                    markInstalled(context, effectiveProbe)
                    return save(
                        context,
                        Result(State.RUNNING, "已自动配置并启动 SPRoot", effectiveProbe.stage, System.currentTimeMillis()),
                    )
                }
            }
            "escalation_failed" -> return save(
                context,
                Result(State.FAILED, KeyMatch.escalationExplanation(context).take(300), probe.stage, now),
            )
        }

        if (!File(DEPLOYED_DAEMON).isFile) {
            return save(
                context,
                Result(State.NOT_DEPLOYED, "AP 未部署（$DEPLOYED_DAEMON 不存在）", effectiveProbe.stage, now),
            )
        }
        val key = runCatching { SecretStore.get(context).readRootKey() }
            .getOrNull()
            ?: runCatching { SecretStore.get(context).getOrCreateRootKey() }.getOrNull()
        if (key == null) {
            return save(context, Result(State.FAILED, "管理器自动认证初始化失败：请重新打开管理器后重试", probe.stage, now))
        }

        val keyFile = writeKeyFile(context, key)
        var proc: Process? = null
        var lastProbe: ApdSelfTest.Result = effectiveProbe
        try {
            val argv = listOf(
                ApdClient.apdBootstrap(context).absolutePath,
                "--superkey-file", keyFile.absolutePath,
                "root-exec", "--timeout", "25", "--",
                DEPLOYED_DAEMON, "--superkey-file", DEPLOYED_KEY, "daemon", "--detach",
            )
            AppLog.info(TAG, "启动 AP 守护（source=$source）：apd root-exec -- $DEPLOYED_DAEMON ... daemon")
            val builder = ProcessBuilder(argv)
            val devNull = File("/dev/null")
            builder.redirectOutput(ProcessBuilder.Redirect.to(devNull))
            builder.redirectError(ProcessBuilder.Redirect.to(devNull))
            proc = builder.start()

            // 即使调用方只给一次机会（BootReceiver），也给分离守护足够的上线窗口；
            // 固定 400ms 单次探测会把仍在执行 service 脚本的守护误判为 FAILED。
            repeat(startAttempts.coerceIn(1, 12)) { index ->
                Thread.sleep(300)
                val p = runCatching { ApdSelfTest.run(context, timeoutSec = PROBE_TIMEOUT_SEC) }.getOrNull() ?: return@repeat
                lastProbe = p
                if (p.stage == "daemon_ready") {
                    markInstalled(context, p)
                    return save(context, Result(State.STARTED, "已自引导启动 AP 守护（pid 见自检）", p.stage, System.currentTimeMillis()))
                }
                if (p.stage == "escalation_failed" || p.stage == "no_ap_binary") {
                    return save(context, Result(State.NOT_DEPLOYED, p.stageLabel, p.stage, System.currentTimeMillis()))
                }
            }
            return save(
                context,
                Result(
                    State.FAILED,
                    "已尝试拉起 AP 守护，但自检仍为 ${lastProbe.stageLabel}（${lastProbe.summary}）；" +
                        "下次启动/开机将自动重试",
                    lastProbe.stage,
                    System.currentTimeMillis(),
                ),
            )
        } catch (t: Throwable) {
            return save(
                context,
                Result(
                    State.FAILED,
                    "拉起 AP 守护失败：${t.javaClass.simpleName}: ${t.message}",
                    lastProbe.stage,
                    System.currentTimeMillis(),
                ),
            )
        } finally {
            runCatching { proc?.destroy() }
            runCatching { if (keyFile.exists() && !keyFile.delete()) AppLog.warn(TAG, "临时密钥文件删除失败：${keyFile.absolutePath}") }
        }
    }

    private fun markInstalled(context: Context, probe: ApdSelfTest.Result) {
        runCatching {
            InstallState.markActiveDetected(context, "AP 守护就绪（真实探测：stage=${probe.stage}）")
        }.onFailure { AppLog.warn(TAG, "写入 ACTIVE 状态失败（不影响运行）：${it.message}") }
    }

    private fun syncDeployedBinaryIfSkewed(context: Context) {
        runCatching {
            val bundled = ApdClient.bundledApdVersion(context)["commit"]?.takeIf { it.isNotBlank() } ?: return
            val key = SecretStore.get(context).readRootKey() ?: return
            val probe = ApdClient.rootExec(
                context,
                key,
                listOf(DEPLOYED_DAEMON, "version", "--json"),
                timeoutSec = 10,
            )
            val deployedCommit = if (probe.ok) MiniJson.string(probe.stdout, "commit") else null
            if (deployedCommit != bundled) {
                AppLog.info(TAG, "内置 apd (${bundled.take(8)}) 与已部署 (${deployedCommit?.take(8) ?: "未知"}) 不一致，自动重新部署更新")
                val r = ApdClient.deployApd(context, key, context.applicationInfo.nativeLibraryDir)
                if (!r.ok) {
                    AppLog.warn(TAG, "自动同步部署新 apd 失败：${r.describe()}")
                }
            }
        }.onFailure {
            AppLog.warn(TAG, "同步检查已部署 apd 版本异常：${it.message}")
        }
    }

    private fun writeKeyFile(context: Context, superKey: String): File {
        val dir = File(context.filesDir, "exec-keys").apply { mkdirs() }
        val file = File(dir, "bootstrap-${System.nanoTime()}.key")
        file.writeText(superKey)
        file.setReadable(false, false)
        file.setWritable(false, false)
        file.setExecutable(false, false)
        file.setReadable(true, true)
        file.setWritable(true, true)
        return file
    }
}
