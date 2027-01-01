package com.sproot.manager.core

import android.content.Context
import java.io.File
import java.lang.StringBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

object ApdClient {

    private const val TAG = "Apd"

    const val EXIT_OK = 0
    const val EXIT_FAIL = 1
    const val EXIT_USAGE = 2
    const val EXIT_TIMEOUT = 124
    const val EXIT_ESCALATION = 125
    const val EXIT_NOT_EXECUTABLE = 126
    const val EXIT_NOT_FOUND = 127

    const val DEPLOYED_APD_PATH = "/data/adb/apd"

    private val rootLock = ReentrantLock(true)

    data class Result(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val timedOut: Boolean,
        val argv: List<String>,
        val truncated: Boolean = false,
    ) {
        val ok: Boolean get() = exitCode == EXIT_OK && !timedOut

        fun describe(): String = when {
            timedOut -> "AP 调用超时（124）"
            exitCode == EXIT_OK -> "成功"
            exitCode == EXIT_FAIL -> "AP 业务失败（1）"
            exitCode == EXIT_USAGE -> "AP 用法错误（2）——调用参数有问题，属 bug"
            exitCode == EXIT_TIMEOUT -> "AP 内部超时（124）"
            exitCode == EXIT_ESCALATION -> "管理器提权被拒绝或需重新修补（125，内核静默拒绝；请勿自动重试）"
            exitCode == EXIT_NOT_EXECUTABLE -> "目标命令不可执行（126），需重新部署 AP"
            exitCode == EXIT_NOT_FOUND -> "目标命令不存在（127），需重新部署 AP"
            else -> "未知退出码（$exitCode）"
        }
    }

    fun apdBootstrap(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libapd.so")

    fun deployedApd(): File = File(DEPLOYED_APD_PATH)

    fun apdBinary(context: Context): File {
        val bundled = apdBootstrap(context)
        return if (bundled.isFile) bundled else deployedApd()
    }

    fun status(context: Context): CapabilityItem {
        val bin = apdBootstrap(context)
        val present = bin.isFile
        val aarch64 = present && Elf.isAarch64(bin.absolutePath)
        val exec = present && bin.canExecute()
        val deployed = deployedApd()
        return CapabilityItem(
            key = "apd",
            label = "AP 守护二进制（root-exec 唯一入口）",
            ok = present && aarch64 && exec,
            detail = buildString {
                append("引导器=${bin.absolutePath}；存在=$present；可执行=$exec；架构=")
                append(if (present) (Elf.readHeader(bin.absolutePath)?.machineName ?: "非 ELF") else "—")
                append("\n部署目标=").append(deployed.absolutePath).append("（存在=").append(deployed.isFile).append("）")
                if (!present) append("\n首次使用前需完成部署（设置 → 部署 AP）")
            },
            blocking = false,
        )
    }

    fun rootExec(
        context: Context,
        superKey: String,
        command: List<String>,
        uid: Int? = null,
        sContext: String? = null,
        timeoutSec: Int? = null,
        outputLineLimit: Int = 2000,
        onOutputLine: ((String) -> Unit)? = null,
    ): Result {
        require(command.isNotEmpty()) { "root-exec 需要目标命令" }
        return rootLock.withLockCompat {
            val bin = apdBootstrap(context)
            val needCompatFile = command.any { it == "deploy" }
            val keyFile = if (needCompatFile) writeKeyFile(context, superKey) else null
            try {
                val argv = mutableListOf(bin.absolutePath)
                keyFile?.let { argv += listOf("--superkey-file", it.absolutePath) }
                argv += "root-exec"
                uid?.let { argv += listOf("--uid", it.toString()) }
                sContext?.let { argv += listOf("--scontext", it) }
                timeoutSec?.let { argv += listOf("--timeout", it.toString()) }
                argv += "--"
                argv += command

                AppLog.info(TAG, "root-exec: ${argv.joinToString(" ")}")

                val process = runCatching {
                    ProcessBuilder(argv).redirectErrorStream(false).start()
                }.getOrElse {
                    AppLog.error(TAG, "root-exec 无法启动 apd：${it.message}")
                    return@withLockCompat Result(
                        exitCode = EXIT_NOT_EXECUTABLE,
                        stdout = "",
                        stderr = it.message ?: it.javaClass.simpleName,
                        timedOut = false,
                        argv = argv,
                    )
                }
                val stdout = StringBuffer()
                val stderr = StringBuffer()
                val truncated = java.util.concurrent.atomic.AtomicBoolean(false)
                val reader = Thread {
                    runCatching {
                        process.inputStream.bufferedReader().useLines { seq ->
                            var captured = 0
                            seq.forEach { line ->
                                if (captured < outputLineLimit) {
                                    stdout.append(line).append('\n')
                                    AppLog.debug(TAG, "stdout| $line")
                                    onOutputLine?.let { cb -> runCatching { cb(line) } }
                                    captured++
                                } else {
                                    truncated.set(true)
                                }
                            }
                        }
                    }
                }.apply { isDaemon = true; start() }
                val errReader = Thread {
                    runCatching {
                        process.errorStream.bufferedReader().useLines { seq ->
                            var captured = 0
                            seq.forEach { line ->
                                if (captured < outputLineLimit) {
                                    stderr.append(line).append('\n')
                                    AppLog.warn(TAG, "stderr| $line")
                                    onOutputLine?.let { cb -> runCatching { cb(line) } }
                                    captured++
                                } else {
                                    truncated.set(true)
                                }
                            }
                        }
                    }
                }.apply { isDaemon = true; start() }

                val outerTimeout = ((timeoutSec ?: 60) + 5) * 1000L
                val finished = runCatching { process.waitFor(outerTimeout, TimeUnit.MILLISECONDS) }
                    .getOrDefault(false)
                if (!finished) {
                    process.destroy()
                    runCatching { process.waitFor(2, TimeUnit.SECONDS) }
                    process.destroyForcibly()
                }
                runCatching { reader.join(2000) }
                runCatching { errReader.join(2000) }
                if (reader.isAlive || errReader.isAlive) {
                    runCatching { process.inputStream.close() }
                    runCatching { process.errorStream.close() }
                    if (reader.isAlive) reader.interrupt()
                    if (errReader.isAlive) errReader.interrupt()
                    runCatching { reader.join(300) }
                    runCatching { errReader.join(300) }
                }
                val exit = if (finished) runCatching { process.exitValue() }.getOrDefault(EXIT_FAIL)
                else EXIT_TIMEOUT
                if (exit != EXIT_OK) {
                    AppLog.error(TAG, "root-exec 失败：${describeExit(exit)}")
                }
                val primary = Result(
                    exitCode = exit,
                    stdout = stdout.toString(),
                    stderr = stderr.toString(),
                    timedOut = !finished,
                    argv = argv,
                    truncated = truncated.get(),
                )
                if (exit == EXIT_ESCALATION && uid == null && sContext == null) {
                    val viaSu = runSuFallback(command, timeoutSec, outputLineLimit, onOutputLine)
                    if (viaSu != null) {
                        AppLog.info(TAG, "root-exec 125 → su fallback: exit=${viaSu.exitCode} argv=${viaSu.argv.joinToString(" ")}")
                        return@withLockCompat viaSu
                    }
                }
                primary
            } finally {
                if (keyFile != null && !keyFile.delete()) {
                    AppLog.warn(TAG, "兼容临时文件删除失败：${keyFile.absolutePath}（下次启动清理）")
                }
            }
        }
    }

    private fun shellQuote(arg: String): String = "'" + arg.replace("'", "'\\''") + "'"

    private fun suCandidates(): List<File> =
        listOf(File("/system/bin/su"), File("/data/local/tmp/.sproot/su")).filter { it.isFile }

    /**
     * Fallback when `root-exec` returns 125 (kernel manager-UID hook absent,
     * e.g. temporary-root handoff via late-load): run the same command through
     * SPRoot's `su` client (daemon whitelist checked by SO_PEERCRED).
     */
    private fun runSuFallback(
        command: List<String>,
        timeoutSec: Int?,
        outputLineLimit: Int,
        onOutputLine: ((String) -> Unit)?,
    ): Result? {
        val shellCmd = command.joinToString(" ") { shellQuote(it) }
        for (su in suCandidates()) {
            val argv = listOf(su.absolutePath, "-c", shellCmd)
            val process = runCatching {
                ProcessBuilder(argv).redirectErrorStream(false).start()
            }.getOrElse {
                AppLog.warn(TAG, "su fallback 无法启动 ${su.absolutePath}：${it.message}")
                continue
            }
            val stdout = StringBuffer()
            val stderr = StringBuffer()
            val truncated = java.util.concurrent.atomic.AtomicBoolean(false)
            val reader = Thread {
                runCatching {
                    process.inputStream.bufferedReader().useLines { seq ->
                        var captured = 0
                        seq.forEach { line ->
                            if (captured < outputLineLimit) {
                                stdout.append(line).append('\n')
                                AppLog.debug(TAG, "su-stdout| $line")
                                onOutputLine?.let { cb -> runCatching { cb(line) } }
                                captured++
                            } else {
                                truncated.set(true)
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val errReader = Thread {
                runCatching {
                    process.errorStream.bufferedReader().useLines { seq ->
                        var captured = 0
                        seq.forEach { line ->
                            if (captured < outputLineLimit) {
                                stderr.append(line).append('\n')
                                AppLog.warn(TAG, "su-stderr| $line")
                                onOutputLine?.let { cb -> runCatching { cb(line) } }
                                captured++
                            } else {
                                truncated.set(true)
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val outerTimeout = ((timeoutSec ?: 60) + 5) * 1000L
            val finished = runCatching { process.waitFor(outerTimeout, TimeUnit.MILLISECONDS) }
                .getOrDefault(false)
            if (!finished) {
                process.destroy()
                runCatching { process.waitFor(2, TimeUnit.SECONDS) }
                process.destroyForcibly()
            }
            runCatching { reader.join(2000) }
            runCatching { errReader.join(2000) }
            if (reader.isAlive || errReader.isAlive) {
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
                if (reader.isAlive) reader.interrupt()
                if (errReader.isAlive) errReader.interrupt()
                runCatching { reader.join(300) }
                runCatching { errReader.join(300) }
            }
            val exit = if (finished) runCatching { process.exitValue() }.getOrDefault(EXIT_FAIL)
            else EXIT_TIMEOUT
            return Result(
                exitCode = exit,
                stdout = stdout.toString(),
                stderr = stderr.toString(),
                timedOut = !finished,
                argv = argv,
                truncated = truncated.get(),
            )
        }
        return null
    }

    fun deployApd(context: Context, superKey: String, sourceDir: String): Result = rootExec(
        context = context,
        superKey = superKey,
        command = listOf(apdBootstrap(context).absolutePath, "deploy", "--source", sourceDir),
        timeoutSec = 120,
    )

    fun undeployApd(context: Context, superKey: String, keepModules: Boolean): Result = rootExec(
        context = context,
        superKey = superKey,
        command = buildList {
            add(apdBootstrap(context).absolutePath)
            add("undeploy")
            if (keepModules) add("--keep-modules")
        },
        timeoutSec = 120,
    )

    fun apd(
        context: Context,
        superKey: String,
        subCommand: List<String>,
        uid: Int? = null,
        sContext: String? = null,
        timeoutSec: Int? = null,
        onOutputLine: ((String) -> Unit)? = null,
    ): Result = rootExec(
        context = context,
        superKey = superKey,
        command = listOf(apdBinary(context).absolutePath) + subCommand,
        uid = uid,
        sContext = sContext,
        timeoutSec = timeoutSec,
        onOutputLine = onOutputLine,
    )

    fun bundledApdVersion(context: Context): Map<String, String> = runCatching {
        context.assets.open("apd-version.txt").bufferedReader().use { reader ->
            reader.readLines().mapNotNull { line ->
                val i = line.indexOf('=')
                if (i > 0) line.substring(0, i).trim() to line.substring(i + 1).trim() else null
            }.toMap()
        }
    }.getOrDefault(emptyMap())

    fun deployedApdVersion(context: Context): Map<String, String> {
        val result = versionProbe(context)
        return runCatching {
            listOf("version", "commit", "commit_short", "deployed")
                .mapNotNull { key -> MiniJson.string(result.stdout, key)?.let { key to it } }
                .toMap()
        }.getOrDefault(emptyMap())
    }

    fun versionMismatchHint(context: Context): String? {
        val bundled = bundledApdVersion(context)["commit"]?.takeIf { it.isNotBlank() } ?: return null
        val deployed = deployedApdVersion(context)["commit"]?.takeIf { it.isNotBlank() } ?: return null
        if (bundled == deployed) return null
        return "版本不一致：内置 AP ${bundled.take(8)} / 已部署 ${deployed.take(8)} → 请重新部署（设置 → AP 部署）"
    }

    fun runDirect(context: Context, args: List<String>, timeoutSec: Int = 30): Result {
        val bin = apdBootstrap(context)
        val argv = listOf(bin.absolutePath) + args
        if (!bin.isFile) {
            return Result(
                exitCode = EXIT_NOT_FOUND,
                stdout = "",
                stderr = "apd 未部署：${bin.absolutePath}",
                timedOut = false,
                argv = argv,
            )
        }
        return runCatching {
            AppLog.info(TAG, "direct: ${argv.joinToString(" ")}")
            val process = ProcessBuilder(argv).redirectErrorStream(false).start()
            val stdout = StringBuffer()
            val stderr = StringBuffer()
            val t1 = Thread {
                runCatching {
                    var captured = 0
                    process.inputStream.bufferedReader().useLines { seq ->
                        seq.forEach { line ->
                            if (captured < 2000) {
                                stdout.append(line).append('\n')
                                captured++
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val t2 = Thread {
                runCatching {
                    var captured = 0
                    process.errorStream.bufferedReader().useLines { seq ->
                        seq.forEach { line ->
                            if (captured < 2000) {
                                stderr.append(line).append('\n')
                                captured++
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val finished = process.waitFor(timeoutSec.toLong(), TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                runCatching { process.waitFor(2, TimeUnit.SECONDS) }
                process.destroyForcibly()
            }
            runCatching { t1.join(2000) }
            runCatching { t2.join(2000) }
            if (t1.isAlive || t2.isAlive) {
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
                if (t1.isAlive) t1.interrupt()
                if (t2.isAlive) t2.interrupt()
                runCatching { t1.join(300) }
                runCatching { t2.join(300) }
            }
            Result(
                exitCode = if (finished) runCatching { process.exitValue() }.getOrDefault(EXIT_FAIL) else EXIT_TIMEOUT,
                stdout = stdout.toString(),
                stderr = stderr.toString(),
                timedOut = !finished,
                argv = argv,
            )
        }.getOrElse {
            Result(EXIT_FAIL, "", it.stackTraceToString(), false, argv)
        }
    }

    fun versionProbe(context: Context): Result {
        val bin = apdBootstrap(context)
        if (!bin.isFile) {
            return Result(
                exitCode = EXIT_NOT_FOUND,
                stdout = "",
                stderr = "apd 未部署：${bin.absolutePath}",
                timedOut = false,
                argv = listOf(bin.absolutePath, "version", "--json"),
            )
        }
        val argv = listOf(bin.absolutePath, "version", "--json")
        return runCatching {
            val process = ProcessBuilder(argv).redirectErrorStream(true).start()
            val stdout = StringBuffer()
            val reader = Thread {
                runCatching {
                    process.inputStream.bufferedReader().useLines { seq ->
                        seq.take(2000).forEach { line -> stdout.append(line).append('\n') }
                    }
                }
            }.apply { isDaemon = true; start() }
            val finished = process.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                runCatching { process.waitFor(2, TimeUnit.SECONDS) }
                process.destroyForcibly()
            }
            runCatching { reader.join(2000) }
            Result(
                exitCode = if (finished) runCatching { process.exitValue() }.getOrDefault(EXIT_FAIL) else EXIT_TIMEOUT,
                stdout = stdout.toString(),
                stderr = "",
                timedOut = !finished,
                argv = argv,
            )
        }.getOrElse {
            Result(EXIT_FAIL, "", it.stackTraceToString(), false, argv)
        }
    }

    private fun writeKeyFile(context: Context, superKey: String): File {
        require(SecretStore.isValidKey(superKey)) {
            "认证参数必须是 47 字符 [A-Za-z0-9]，实际长度=${superKey.length}"
        }
        val dir = File(context.filesDir, "exec-keys").apply { mkdirs() }
        val file = File(dir, "key-${System.nanoTime()}.tmp")
        file.writeText(superKey)
        val applied = file.setReadable(false, false) &&
            file.setWritable(false, false) &&
            file.setExecutable(false, false)
        file.setReadable(true, true)
        file.setWritable(true, true)
        if (!applied) AppLog.warn(TAG, "设置密钥文件权限失败（尽力而为）：${file.absolutePath}")
        return file
    }

    private fun describeExit(code: Int): String = when (code) {
        EXIT_OK -> "OK"
        EXIT_FAIL -> "一般失败(1)"
        EXIT_USAGE -> "用法错误(2)"
        EXIT_TIMEOUT -> "超时(124)"
        EXIT_ESCALATION -> "提权失败(125)"
        EXIT_NOT_EXECUTABLE -> "不可执行(126)"
        EXIT_NOT_FOUND -> "命令不存在(127)"
        else -> "exit=$code"
    }

    private inline fun <T> ReentrantLock.withLockCompat(block: () -> T): T {
        lock()
        try {
            return block()
        } finally {
            unlock()
        }
    }
}
