package com.sproot.manager.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Process

object AuthRepository {

    private const val TAG = "Auth"

    const val DEFAULT_STATE_NOTICE =
        "白名单模式：默认拒绝所有应用的 root 请求，且默认「排除模块影响」（不挂载任何模块）。" +
            "点开应用手动设为「允许」后会放行 root 并自动取消模块排除；改回「拒绝」会恢复默认排除"

    data class ListResult(
        val ok: Boolean,
        val message: String,
        val apps: List<AuthApp>,
        val raw: String = "",
    )

    data class LogResult(
        val ok: Boolean,
        val message: String,
        val entries: List<AuthLogEntry>,
        val raw: String = "",
    )


    data class UnifiedResult(
        val ok: Boolean,
        val authOk: Boolean,
        val message: String,
        val apps: List<AuthApp>,
    )

    fun unifiedList(
        context: Context,
        superKey: String?,
        includeSystemApps: Boolean = false,
    ): UnifiedResult {
        var enumError: String? = null
        val installed = runCatching { installedUserApps(context, includeSystemApps) }.getOrElse { error ->
            AppLog.error(TAG, "枚举已安装应用失败", error)
            enumError = "${error.javaClass.simpleName}: ${error.message}"
            emptyList()
        }
        val authResult = list(context, superKey)
        val byUid = authResult.apps.associateBy { it.uid }
        val merged = installed.map { app ->
            val auth = byUid[app.uid]
            if (auth == null) {
                // Apps never seen in the auth table default to "exclude from modules"
                // unless explicitly granted root.
                app.copy(exclude = true)
            } else {
                app.copy(
                    state = auth.state,
                    lastGrantAt = auth.lastGrantAt,
                    lastDenyAt = auth.lastDenyAt,
                    requestCount = auth.requestCount,
                    toUid = auth.toUid,
                    sctx = auth.sctx,
                    exclude = auth.exclude,
                )
            }
        }
        val installedUids = installed.map { it.uid }.toSet()
        val extras = authResult.apps.filter { it.uid !in installedUids }
        val all = (merged + extras).sortedWith(
            compareByDescending<AuthApp> { it.state == AuthState.ALLOW }
                .thenBy { it.label.lowercase() },
        )
        AppLog.info(TAG, "统一授权列表：已安装=${installed.size} apd=${authResult.apps.size} 合并=${all.size}")
        val allOk = authResult.ok && enumError == null
        return UnifiedResult(
            ok = allOk,
            authOk = authResult.ok,
            message = when {
                enumError != null -> "枚举已安装应用失败：$enumError（请检查应用列表可见性权限）"
                !authResult.ok -> authResult.message
                installed.isEmpty() && all.isNotEmpty() ->
                    "仅显示授权表中的 ${all.size} 个应用（本机应用枚举为 0，若未开启「显示系统应用」属部分正常；否则请检查包可见性）"
                else -> "共 ${all.size} 个应用（已安装 ${installed.size}，授权表 ${authResult.apps.size}）"
            },
            apps = all,
        )
    }

    fun installedUserApps(context: Context, includeSystemApps: Boolean = false): List<AuthApp> {
        val pm = context.packageManager
        val selfUid = Process.myUid()
        return pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .asSequence()
            .filter { it.uid != selfUid }
            .filter { ai ->
                includeSystemApps ||
                    (ai.flags and ApplicationInfo.FLAG_SYSTEM) == 0 ||
                    (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            }
            .map { ai ->
                val label = runCatching { pm.getApplicationLabel(ai).toString() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: ai.packageName
                val icon = runCatching { pm.getApplicationIcon(ai) }.getOrNull()
                val pkgInfo = runCatching { pm.getPackageInfo(ai.packageName, 0) }.getOrNull()
                AuthApp(
                    uid = ai.uid,
                    packageName = ai.packageName,
                    label = label,
                    state = AuthState.NONE,
                    firstInstallTime = pkgInfo?.firstInstallTime ?: 0L,
                    lastUpdateTime = pkgInfo?.lastUpdateTime ?: 0L,
                    icon = icon,
                )
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun list(context: Context, superKey: String?): ListResult {
        if (superKey.isNullOrBlank()) {
            return ListResult(false, "管理器自动认证初始化失败：请重新打开管理器后重试", emptyList())
        }
        val result = exec(context, superKey, listOf("auth", "list", "--json"), 60)
        if (!result.ok) {
            return ListResult(false, explain(context, result), emptyList(), rawOf(result))
        }
        if (result.truncated) {
            return ListResult(false, "apd auth list 输出超过捕获上限被截断，拒绝把不完整列表当作有效结果", emptyList(), result.stdout)
        }
        val rows = parseObjectArray(result.stdout)
        if (rows.isEmpty() && result.stdout.trim().let { it.isNotEmpty() && it != "[]" }) {
            return ListResult(
                false,
                "apd auth list 输出无法解析（契约不一致，请上报）：\n${result.stdout.take(800)}",
                emptyList(),
                result.stdout,
            )
        }
        val apps = rows.mapNotNull { parseApp(context, it) }
        AppLog.info(TAG, "授权列表：${apps.size} 条（apd auth list --json）")
        return ListResult(true, "共 ${apps.size} 条（apd auth list --json）", apps, result.stdout)
    }

    private fun parseApp(context: Context, row: Map<String, String>): AuthApp? {
        val uid = row["uid"]?.toIntOrNull() ?: return null
        val pkg = row["package"].orNullValue()
        val state = AuthState.fromWire(row["state"])
        val (label, icon) = resolveAppInfo(context, pkg, uid)
        return AuthApp(
            uid = uid,
            packageName = pkg ?: "",
            label = label,
            state = state,
            lastGrantAt = (row["last_grant_at"]?.toLongOrNull() ?: 0L) * 1000L,
            lastDenyAt = (row["last_deny_at"]?.toLongOrNull() ?: 0L) * 1000L,
            requestCount = row["request_count"]?.toIntOrNull() ?: 0,
            icon = icon,
            toUid = row["to_uid"]?.toIntOrNull() ?: 0,
            sctx = row["sctx"].orNullValue() ?: "",
            exclude = row["exclude"] == "true",
        )
    }

    private fun resolveAppInfo(
        context: Context,
        pkg: String?,
        uid: Int,
    ): Pair<String, Drawable?> {
        if (pkg.isNullOrBlank()) return "uid=$uid" to null
        val pm = context.packageManager
        return runCatching {
            val info = pm.getApplicationInfo(pkg, 0)
            val label = pm.getApplicationLabel(info).toString().ifBlank { pkg }
            label to runCatching { pm.getApplicationIcon(info) }.getOrNull()
        }.getOrElse { error ->
            AppLog.warn(TAG, "解析应用信息失败（package=$pkg）：${error.javaClass.simpleName}: ${error.message}")
            pkg to null
        }
    }


    fun setState(context: Context, superKey: String?, uid: Int, state: AuthState): AuthOpResult {
        if (state != AuthState.ALLOW && state != AuthState.DENY) {
            return AuthOpResult(false, false, "严格白名单只支持「允许」或「拒绝」")
        }
        if (superKey.isNullOrBlank()) {
            return AuthOpResult(false, false, "管理器自动认证初始化失败：请重新打开管理器后重试")
        }
        val result = exec(
            context,
            superKey,
            listOf("auth", "set", "--uid", uid.toString(), "--state", state.wire, "--json"),
            60,
        )
        return opResult(context, result, state)
    }

    fun revoke(context: Context, superKey: String?, uid: Int): AuthOpResult {
        if (superKey.isNullOrBlank()) {
            return AuthOpResult(false, false, "管理器自动认证初始化失败：请重新打开管理器后重试")
        }
        val result = exec(context, superKey, listOf("auth", "revoke", "--uid", uid.toString(), "--json"), 60)
        return opResult(context, result, AuthState.DENY)
    }

    fun setExclude(context: Context, superKey: String?, uid: Int, exclude: Boolean): AuthOpResult {
        if (superKey.isNullOrBlank()) {
            return AuthOpResult(false, false, "管理器自动认证初始化失败：请重新打开管理器后重试")
        }
        val result = exec(
            context,
            superKey,
            listOf("auth", "set", "--uid", uid.toString(), "--exclude", exclude.toString(), "--json"),
            60,
        )
        if (!result.ok) {
            return AuthOpResult(false, result.exitCode != 2, explain(context, result), rawOf(result))
        }
        val fields = MiniJson.objectOf(result.stdout)
        val jsonOk = fields["ok"]?.equals("true", ignoreCase = true) == true
        val changed = fields["changed"]?.equals("true", ignoreCase = true) == true
        val message = buildString {
            append(if (jsonOk) (if (exclude) "已排除模块影响" else "已恢复模块影响") else "apd 返回 ok=false")
            if (!jsonOk) append("：").append(result.stdout.take(400))
            if (jsonOk && !changed) append(" · 状态未变化")
        }
        AppLog.info(TAG, "auth set exclude → uid=$uid exclude=$exclude ok=$jsonOk changed=$changed")
        return AuthOpResult(jsonOk, true, message, rawOf(result))
    }

    private fun opResult(context: Context, result: ApdClient.Result, target: AuthState): AuthOpResult {
        if (!result.ok) {
            return AuthOpResult(false, result.exitCode != 2, explain(context, result), rawOf(result))
        }
        val fields = MiniJson.objectOf(result.stdout)
        val jsonOk = fields["ok"]?.equals("true", ignoreCase = true) == true
        val previous = fields["previous"].orNullValue()
        val changed = fields["changed"]?.equals("true", ignoreCase = true) == true
        val message = buildString {
            append(if (jsonOk) "已设为「${target.label}」" else "apd 返回 ok=false")
            if (!previous.isNullOrBlank()) append("（原状态：$previous）")
            if (!jsonOk) append("：").append(result.stdout.take(400))
            if (!changed) append(" · 状态未变化")
        }
        AppLog.info(TAG, "auth set/revoke → uid=${fields["uid"] ?: "?"} state=$target ok=$jsonOk changed=$changed")
        return AuthOpResult(jsonOk, true, message, rawOf(result))
    }


    fun log(context: Context, superKey: String?, limit: Int = 100): LogResult {
        if (superKey.isNullOrBlank()) {
            return LogResult(false, "管理器自动认证初始化失败：请重新打开管理器后重试", emptyList())
        }
        val result = exec(context, superKey, listOf("auth", "log", "--json", "--limit", limit.toString()), 60)
        if (!result.ok) {
            return LogResult(false, explain(context, result), emptyList(), rawOf(result))
        }
        val rows = parseObjectArray(result.stdout)
        val entries = rows.mapNotNull { row ->
            val uid = row["uid"]?.toIntOrNull() ?: return@mapNotNull null
            AuthLogEntry(
                ts = (row["ts"]?.toLongOrNull() ?: 0L) * 1000L,
                iso = row["iso"].orNullValue() ?: "",
                uid = uid,
                packageName = row["package"].orNullValue(),
                event = row["event"].orNullValue() ?: "unknown",
                state = row["state"].orNullValue(),
                decision = row["decision"].orNullValue(),
                cmdName = row["cmd_name"].orNullValue(),
                detail = row["detail"].orNullValue(),
            )
        }
        AppLog.info(TAG, "授权日志：${entries.size} 条（apd auth log --json）")
        return LogResult(true, "共 ${entries.size} 条（最新在前）", entries, result.stdout)
    }


    private fun exec(
        context: Context,
        superKey: String,
        args: List<String>,
        timeoutSec: Int,
    ): ApdClient.Result = ApdClient.rootExec(
        context = context,
        superKey = superKey,
        command = listOf(ApdClient.apdBootstrap(context).absolutePath) + args,
        timeoutSec = timeoutSec,
    )

    private fun rawOf(result: ApdClient.Result): String =
        (result.stdout + if (result.stderr.isNotBlank()) "\n[stderr]\n" + result.stderr else "").trim()

    private fun explain(context: Context, result: ApdClient.Result): String = when {
        result.timedOut -> "apd auth 调用超时（124），请重试"
        result.exitCode == ApdClient.EXIT_ESCALATION ->
            "提权被内核拒绝（125）。\n" +
                (runCatching { KeyMatch.escalationExplanation(context) }
                    .getOrElse { "内核未接受管理器提权：请用当前安装的管理器重新修补镜像并刷入（管理器卸载重装后需重新修补），或导出日志反馈。" })
        result.exitCode == ApdClient.EXIT_USAGE ->
            "apd auth 参数与客户端不一致（2，契约不匹配，请上报 apd-dev）：${result.stderr.take(300)}"
        result.exitCode == ApdClient.EXIT_NOT_EXECUTABLE || result.exitCode == ApdClient.EXIT_NOT_FOUND ->
            "AP 调不起来（${result.exitCode}）：请到「设置 → AP 部署」重新部署"
        else -> result.describe() + if (result.stderr.isNotBlank()) "：${result.stderr.take(300)}" else ""
    }

    private fun String?.orNullValue(): String? =
        this?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

    private fun parseObjectArray(json: String?): List<Map<String, String>> {
        if (json.isNullOrBlank()) return emptyList()
        val text = json.trim()
        val start = text.indexOf('[')
        if (start < 0) return emptyList()
        val objects = mutableListOf<Map<String, String>>()
        var depth = 0
        var inString = false
        var escaped = false
        var objectStart = -1
        var i = start
        while (i < text.length) {
            val c = text[i]
            when {
                escaped -> escaped = false
                inString && c == '\\' -> escaped = true
                c == '"' -> inString = !inString
                inString -> Unit
                c == '{' -> {
                    if (depth == 0) objectStart = i
                    depth++
                }

                c == '}' -> {
                    depth--
                    if (depth == 0 && objectStart >= 0) {
                        objects += MiniJson.objectOf(text.substring(objectStart, i + 1))
                        objectStart = -1
                    }
                }

                c == ']' && depth == 0 -> return objects
            }
            i++
        }
        return objects
    }
}
