package com.sproot.manager.core

import android.content.Context
import java.io.File

/**
 * App 自引导启动 AP 守护（人类指令 A，2026-11-10）。
 *
 * ## 为什么不需要 init_boot 自启注入
 * SP 的提权**不依赖 daemon**（内核直接比对密钥）；但 daemon 负责模块 service 阶段、
 * uid-listener、授权 socket、userspace boot-completed —— 需要有人把它拉起来。
 * SK 引擎没有 `call_usermodehelper` 之类的启动器，旧方案靠 init_boot ramdisk 的 rc
 * 拉起 daemon，属于绕路（APatch/SK 都不需要改 init_boot）。
 *
 * 因此改为：**App 自己通过 root-exec 提权把 daemon 拉起来**：
 * ```
 * App 冷启动 / 收到 BOOT_COMPLETED
 *   → apd selftest --json 探测（stage=daemon_ready 即在跑）
 *   → 不在跑且已部署 → apd root-exec -- /data/adb/apd --superkey-file /data/adb/sproot/key daemon
 *     （daemon 是常驻进程，root-exec 父进程不等待 → 启动确认后销毁父进程，daemon 留在后台）
 * ```
 *
 * 幂等：daemon 自身有 flock 单实例锁；App 侧也先探测，已在跑就不重复启动。
 * 失败必须可见：结果落 SharedPreferences，主页读取后以错误卡显示原因（不静默）。
 * init_boot 注入代码保留为**高级选项**，不再是自启的必要条件。
 */
object DaemonBootstrap {

    private const val TAG = "Bootstrap"
    private const val PREFS = "sproot_daemon_bootstrap"
    private const val DEPLOYED_DAEMON = "/data/adb/apd"
    private const val DEPLOYED_KEY = "/data/adb/sproot/key"

    /** 两次自动尝试的最小间隔（冷启动 + 切回前台可能连续触发） */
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

    /** 最近一次结果（主页只读展示；无记录返回 null）。 */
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

    /**
     * 幂等确保 AP 守护在运行（**阻塞**，调用方放后台线程）。
     *
     * @param source 触发来源（cold_start / boot_completed / manual），仅用于日志
     */
    /** 探测/拉起用的 root-exec 超时（只是问一句"daemon 在跑吗"，绝不等 60s） */
    private const val PROBE_TIMEOUT_SEC = 5

    @Synchronized
    fun ensure(context: Context, source: String): Result = ensure(context, source, startAttempts = 6)

    /**
     * 带预算的幂等自引导。
     *
     * @param startAttempts 拉起后的确认轮询次数（每轮 sleep(400) + 一次 5s 超时探测）。
     *   冷启动路径（无时限约束）用默认 6 次（最坏 ~2 分钟）；
     *   BOOT_COMPLETED 广播路径必须用 2 次——goAsync 时限约 10s，
     *   否则 receiver 超时被系统冻结，pending.finish() 迟迟不执行（ANR 记录）。
     */
    @Synchronized
    fun ensure(context: Context, source: String, startAttempts: Int): Result {
        // 人类真机反馈：冷启动路径绝不能有同步 root-exec（慢设备会 ANR/被杀 → "首次打开闪退"）。
        // 调用方已在后台线程；这里再兜一层，误用直接返回失败而不是阻塞主线程。
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            AppLog.error(TAG, "内部错误：DaemonBootstrap.ensure 不允许在主线程执行（已跳过，不阻塞 UI）")
            return Result(State.FAILED, "自引导被跳过：不允许在主线程执行", "main_thread_guard", System.currentTimeMillis())
        }
        val now = System.currentTimeMillis()
        val cached = load(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastAt = prefs.getLong("at", 0L)
        // 刚确认过在跑 → 不重复探测（省掉一次 apd 进程）
        if (cached?.state == State.RUNNING && now - lastAt in 0..MIN_INTERVAL_MS) {
            return cached
        }

        // ① 探测：apd selftest 的 stage 权威判定（daemon_ready = 在跑）
        // 首次探测：5s 超时（仅探测 daemon 是否在跑；真正执行用户命令时才用长超时）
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
                return save(context, Result(State.RUNNING, "AP 守护已在运行", probe.stage, now))
            }
            "undeployed", "no_ap_binary" -> {
                // 自动配置：首次使用/部署物缺失时由管理器自行完成部署，用户无需在设置页操作。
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
                // 125 = 当前密钥被内核拒绝：给 KeyMatch 的精确诊断（密钥不一致 → 重新修补刷入），
                // 不再笼统标 NOT_DEPLOYED。NOT_DEPLOYED 态不标红（isNormalInitial），错误态更诚实。
                Result(State.FAILED, KeyMatch.escalationExplanation(context).take(300), probe.stage, now),
            )
        }

        // ② 已部署才拉起（/data/adb/apd 是 deploy 产物）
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
            return save(context, Result(State.FAILED, "无可用 root 密钥：请到设置页重新生成", probe.stage, now))
        }

        // ③ 拉起：daemon 常驻，root-exec 父进程不等待 → 确认后销毁父进程（daemon 在独立进程组存活）
        val keyFile = writeKeyFile(context, key)
        var proc: Process? = null
        var lastProbe: ApdSelfTest.Result = effectiveProbe
        try {
            val argv = listOf(
                // 引导器：app 域只能 exec nativeLibraryDir；/data/adb/apd 仅作为 root 的目标命令
                ApdClient.apdBootstrap(context).absolutePath,
                "--superkey-file", keyFile.absolutePath,
                // root 侧硬超时：普通 app 无法 kill 已提权子进程，必须由 root-exec 自己兜底。
                "root-exec", "--timeout", "25", "--",
                // --detach：root 侧 fork 新 session，最多等 10s 就绪；超时由 root 杀整个
                // 新 session 并回收，不会留下持 daemon.lock 的半启动进程。
                DEPLOYED_DAEMON, "--superkey-file", DEPLOYED_KEY, "daemon", "--detach",
            )
            AppLog.info(TAG, "启动 AP 守护（source=$source）：apd root-exec -- $DEPLOYED_DAEMON ... daemon")
            val builder = ProcessBuilder(argv)
            // 不用 Redirect.DISCARD（API 级别不保证可用）：丢弃输出到 /dev/null
            val devNull = File("/dev/null")
            builder.redirectOutput(ProcessBuilder.Redirect.to(devNull))
            builder.redirectError(ProcessBuilder.Redirect.to(devNull))
            proc = builder.start()

            // 轮询确认（次数由 startAttempts 决定；--detach 已由 root 侧完成有界启动与清理）
            repeat(startAttempts.coerceIn(1, 6)) { index ->
                Thread.sleep(400)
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
            // daemon 在独立进程组：销毁 root-exec 父进程不影响 daemon
            runCatching { proc?.destroy() }
            runCatching { if (keyFile.exists() && !keyFile.delete()) AppLog.warn(TAG, "临时密钥文件删除失败：${keyFile.absolutePath}") }
        }
    }

    /** daemon 就绪 = 设备运行在修补后的内核 → 安装状态置 ACTIVE（主页「已安装」的唯一来源）。 */
    private fun markInstalled(context: Context, probe: ApdSelfTest.Result) {
        runCatching {
            InstallState.markActiveDetected(context, "AP 守护就绪（真实探测：stage=${probe.stage}）")
        }.onFailure { AppLog.warn(TAG, "写入 ACTIVE 状态失败（不影响运行）：${it.message}") }
    }

    /** 0600 临时密钥文件（与 ApdClient.rootExec 同一 ABI：47 字符明文）。 */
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
