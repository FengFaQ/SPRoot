package com.sproot.manager.core

import android.content.Context

object ApdSelfTest {

    private const val PREFS = "sproot_apd_selftest"
    private const val TAG = "ApdSelfTest"

    data class Check(
        val name: String,
        val ok: Boolean,
        val critical: Boolean,
        val status: String,
        val detail: String,
    ) {
        val statusLabel: String
            get() = when (status) {
                "ok" -> "通过"
                "fail" -> "未通过"
                "unknown" -> "无法判定"
                "pending" -> "待部署"
                else -> if (ok) "通过" else "未通过"
            }
    }

    data class Result(
        val stage: String,
        val exitCode: Int,
        val ok: Boolean,
        val summary: String,
        val raw: String,
        val at: Long,
        val checksRaw: String = "",
    ) {
        val stageLabel: String
            get() = when (stage) {
                "undeployed" -> "AP 未部署"
                "deployed" -> "已部署"
                "daemon_ready" -> "守护已就绪"
                "needs_repair" -> "需修复（重新部署）"
                "no_ap_binary" -> "AP 二进制缺失"
                "escalation_failed" -> "尚未部署 AP 守护（需先刷入修补后的镜像）"
                "timeout" -> "自检超时"
                "parse_failed" -> "自检输出无法解析"
                "unknown" -> "未知状态"
                else -> stage.ifBlank { "未知" }
            }

        val isNormalInitialState: Boolean
            get() = stage == "undeployed" || stage == "escalation_failed"

        val checks: List<Check> by lazy { ApdSelfTest.parseChecks(checksRaw) }

        fun check(name: String): Check? = checks.firstOrNull { it.name == name }

        fun describe(): String = buildString {
            append("stage=").append(stage).append("（").append(stageLabel).append("），exit=")
            append(exitCode).append("，")
            append(
                when {
                    isNormalInitialState -> "正常初始态（无需处理；刷入修补镜像并部署 AP 后可用）"
                    ok -> "自检通过"
                    else -> "自检未通过"
                },
            )
            append("，").append(summary)
        }
    }

    fun load(context: Context): Result? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stage = prefs.getString("stage", null) ?: return null
        return Result(
            stage = stage,
            exitCode = prefs.getInt("exit", -1),
            ok = prefs.getBoolean("ok", false),
            summary = prefs.getString("summary", "") ?: "",
            raw = prefs.getString("raw", "") ?: "",
            at = prefs.getLong("at", 0L),
            checksRaw = prefs.getString("checks", "") ?: "",
        )
    }

    fun save(context: Context, result: Result) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("stage", result.stage)
            .putInt("exit", result.exitCode)
            .putBoolean("ok", result.ok)
            .putString("summary", result.summary)
            .putString("raw", result.raw)
            .putLong("at", result.at)
            .putString("checks", result.checksRaw)
            .apply()
    }

    fun run(context: Context, timeoutSec: Int = 60): Result {
        val key = runCatching { SecretStore.get(context).readRootKey() }.getOrNull()
        val viaRootExec = key != null
        val execResult = if (key != null) {
            ApdClient.rootExec(
                context = context,
                superKey = key,
                command = listOf(ApdClient.apdBinary(context).absolutePath, "selftest", "--json"),
                timeoutSec = timeoutSec,
            )
        } else {
            ApdClient.runDirect(context, listOf("selftest", "--json"), timeoutSec = minOf(timeoutSec, 10))
        }
        val interpreted = interpret(execResult, viaRootExec)
        val enriched = if (interpreted.stage == "escalation_failed") {
            val hint = runCatching { KeyMatch.escalationExplanation(context) }.getOrNull()
            if (hint != null) interpreted.copy(summary = hint.take(500)) else interpreted
        } else {
            interpreted
        }
        save(context, enriched)
        AppLog.info(TAG, enriched.describe())
        return enriched
    }

    private fun interpret(result: ApdClient.Result, viaRootExec: Boolean): Result {
        val stdout = result.stdout
        val fields = MiniJson.objectOf(stdout)
        val rawStage = fields["stage"]
        val stage = when {
            rawStage == "deployed" || rawStage == "undeployed" ->
                fields["summary"]?.takeIf { it.isNotBlank() } ?: rawStage
            rawStage != null -> rawStage
            result.timedOut -> "timeout"
            result.exitCode == ApdClient.EXIT_NOT_FOUND -> "no_ap_binary"
            result.exitCode == ApdClient.EXIT_ESCALATION && viaRootExec -> "escalation_failed"
            stdout.isBlank() -> "parse_failed"
            else -> "unknown"
        }
        val ok = when {
            result.timedOut -> false
            stage == "undeployed" -> true
            result.exitCode == ApdClient.EXIT_OK -> true
            else -> false
        }
        val summary = fields["summary"] ?: fields["detail"] ?: result.describe()
        return Result(
            stage = stage,
            exitCode = if (result.timedOut) ApdClient.EXIT_TIMEOUT else result.exitCode,
            ok = ok,
            summary = summary.take(500),
            raw = (stdout + if (result.stderr.isNotBlank()) "\n[stderr]\n" + result.stderr else "").take(4000),
            at = System.currentTimeMillis(),
            checksRaw = extractChecksArray(stdout),
        )
    }

    internal fun extractChecksArray(stdout: String): String {
        val key = stdout.indexOf("\"checks\"")
        if (key < 0) return ""
        val open = stdout.indexOf('[', key)
        if (open < 0) return ""
        var depth = 0
        var inString = false
        var escaped = false
        for (i in open until stdout.length) {
            val c = stdout[i]
            when {
                escaped -> escaped = false
                inString && c == '\\' -> escaped = true
                c == '"' -> inString = !inString
                inString -> Unit
                c == '[' -> depth++
                c == ']' -> {
                    depth--
                    if (depth == 0) return stdout.substring(open, i + 1)
                }
            }
        }
        return ""
    }

    private fun parseChecks(checksRaw: String): List<Check> =
        MiniJson.arrayOfObjects(checksRaw).map { row ->
            Check(
                name = row["name"] ?: "",
                ok = row["ok"].equals("true", ignoreCase = true),
                critical = row["critical"].equals("true", ignoreCase = true),
                status = row["status"] ?: "",
                detail = row["detail"] ?: "",
            )
        }.filter { it.name.isNotBlank() }
}
