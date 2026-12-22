package com.sproot.manager.core

import android.content.Context

/**
 * AP 首启自检（`apd selftest --json`）的结果模型与缓存。
 *
 * 语义（契约 v1.1 + sys-guard 自检约定）：
 *  - `stage=undeployed` 时进程 **exit 0**（"AP 未部署" 是正常状态，不是错误）→ UI 显示"未部署"；
 *  - **exit 125（提权被内核静默拒绝）在首启时同样是正常初始态**：说明内核尚未刷入修补镜像，
 *    不是"自检失败"。文案必须是「尚未部署 AP 守护（需先刷入修补后的镜像）」，且不得标红；
 *  - 其它 stage（如 `deployed` / `daemon_ready` / `needs_repair`）按 stage 原样展示；
 *  - 失败（非 0 且非上述正常初始态）→ 显示"自检失败"并保留原始输出。
 *
 * 结果写入 SharedPreferences，供主页/设置页**只读展示**（避免每次进页面都起进程）。
 */
object ApdSelfTest {

    private const val PREFS = "sproot_apd_selftest"
    private const val TAG = "ApdSelfTest"

    /**
     * 单条自检项（`apd selftest --json` 的 `checks[]` 元素）。
     *
     * `status` 是 apd 给的**四态**（见 `apd/src/selftest.rs` 顶部注释）：
     *  - `ok`      通过；
     *  - `fail`    未通过；
     *  - `unknown` 无法判定 —— **不是通过**（"could not be determined — not a pass"）；
     *  - `pending` 尚未适用（`stage=undeployed` 时），此时 `ok=true` 但要显示成"待部署"，
     *              不能画成绿色对勾，否则用户以为组件已经在工作。
     */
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
        /**
         * `checks[]` 的原始 JSON 数组子串。
         *
         * 为什么不从 [raw] 里解析：`raw` 被截断到 4000 字符（含 stderr），而 apd 一次自检
         * 有 21 条检查项、detail 里带完整路径，装不下。这里单独留一份原文，
         * [checks] 再惰性解析，两处互不干扰。
         */
        val checksRaw: String = "",
    ) {
        val stageLabel: String
            get() = when (stage) {
                "undeployed" -> "AP 未部署"
                "deployed" -> "已部署"
                "daemon_ready" -> "守护已就绪"
                "needs_repair" -> "需修复（重新部署）"
                "no_ap_binary" -> "AP 二进制缺失"
                // 首启最常见：客户端有密钥但内核未刷补丁镜像 → apd root-exec 返回 125。
                // 这是**正常初始态**，不能写成"密钥无效/失败"。
                "escalation_failed" -> "尚未部署 AP 守护（需先刷入修补后的镜像）"
                "timeout" -> "自检超时"
                "parse_failed" -> "自检输出无法解析"
                "unknown" -> "未知状态"
                else -> stage.ifBlank { "未知" }
            }

        /** 正常初始态：AP 未部署（exit 0）或内核未刷补丁导致提权被拒（exit 125） */
        val isNormalInitialState: Boolean
            get() = stage == "undeployed" || stage == "escalation_failed"

        /**
         * 解析后的检查项列表。
         *
         * 惰性：设置页只在展开「Zygisk 组件」时读它，且 [load] 从 SharedPreferences
         * 反序列化时不该付解析成本。[checksRaw] 为空（旧记录 / 非 JSON 输出）→ 空列表。
         */
        val checks: List<Check> by lazy { ApdSelfTest.parseChecks(checksRaw) }

        /** 按名字取一条检查项，找不到返回 null（apd 版本不同会有增删，调用方必须容忍） */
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

    /**
     * 执行自检（阻塞，调用方放后台线程）。
     * 有密钥时经 root-exec（完整能力）；无密钥/未部署时回退直接 exec（只读探测）。
     */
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
        // escalation_failed（125）时把 KeyMatch 的精确诊断并入 summary：
        // 用户看到的是"密钥不一致 → 重新修补刷入"而不是笼统的"密钥无效"。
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
        val stage = fields["stage"] ?: when {
            result.timedOut -> "timeout"
            result.exitCode == ApdClient.EXIT_NOT_FOUND -> "no_ap_binary"
            result.exitCode == ApdClient.EXIT_ESCALATION && viaRootExec -> "escalation_failed"
            stdout.isBlank() -> "parse_failed"
            else -> "unknown"
        }
        val ok = when {
            result.timedOut -> false
            // 契约：未部署是正常状态（exit 0），不是错误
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

    /**
     * 从 `selftest --json` 输出里截出 `"checks": [ … ]` 的数组子串。
     *
     * 不能直接 `MiniJson.objectOf(stdout)["checks"]`：`parseFlatObject` 会**跳过嵌套**，
     * 见 `MiniJson.kt:172`（`if (rawValue.startsWith("{") || rawValue.startsWith("[")) return@forEach`）。
     * 所以先按括号配平手工切出来，再交给 `MiniJson.arrayOfObjects`。
     *
     * 找不到 `checks` 键（apd 版本旧了、或输出根本不是 JSON）→ 返回空串，UI 走"未提供检查项"分支。
     */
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
        // 没配平（输出被截断）→ 宁可返回空，也不要把半截数组塞给解析器
        return ""
    }

    private fun parseChecks(checksRaw: String): List<Check> =
        MiniJson.arrayOfObjects(checksRaw).map { row ->
            Check(
                name = row["name"] ?: "",
                // apd 用 serde 写布尔，MiniJson 的 parseFlatObject 只按标量取 → 得到的是 "true"/"false"
                ok = row["ok"].equals("true", ignoreCase = true),
                critical = row["critical"].equals("true", ignoreCase = true),
                status = row["status"] ?: "",
                detail = row["detail"] ?: "",
            )
        }.filter { it.name.isNotBlank() }
}
