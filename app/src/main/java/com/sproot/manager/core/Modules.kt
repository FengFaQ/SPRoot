package com.sproot.manager.core

data class ModuleInfo(
    val id: String,
    val name: String,
    val version: String,
    val versionCode: String,
    val author: String,
    val description: String,
    val enabled: Boolean,
    val updatePending: Boolean,
    val installStatus: String,
    val metamodule: Boolean = false,
    val removePending: Boolean = false,
    val hasAction: Boolean = false,
    val hasWebUi: Boolean = false,
) {
    val strikethrough: Boolean get() = removePending

    companion object {
        fun fromMap(map: Map<String, String>): ModuleInfo = ModuleInfo(
            id = map["id"] ?: map["module_id"] ?: map["name"] ?: "",
            name = map["name"] ?: map["id"] ?: "(未命名模块)",
            version = map["version"] ?: map["versionName"] ?: "—",
            versionCode = map["versionCode"] ?: map["version_code"] ?: "—",
            author = map["author"] ?: "—",
            description = map["description"] ?: map["summary"] ?: "",
            enabled = map.bool("enabled", default = true),
            updatePending = map.bool("update_pending", default = false) ||
                map.bool("updatePending", default = false),
            installStatus = map["install_status"] ?: map["installStatus"] ?: "",
            metamodule = map.bool("metamodule", default = false),
            removePending = map.bool("remove", default = false) ||
                map.bool("remove_pending", default = false),
            hasAction = map.bool("action", default = false) ||
                map.bool("has_action", default = false),
            hasWebUi = map.bool("web", default = false) ||
                map.bool("has_webui", default = false),
        )

        private fun Map<String, String>.bool(key: String, default: Boolean): Boolean =
            when (this[key]?.trim()?.lowercase()) {
                null -> default
                "true", "1", "yes", "enabled", "on" -> true
                "false", "0", "no", "disabled", "off" -> false
                else -> default
            }
    }
}

data class ModulesResult(
    val ok: Boolean,
    val exitCode: Int,
    val message: String,
    val modules: List<ModuleInfo> = emptyList(),
    val rawStdout: String = "",
    val rawStderr: String = "",
    val hints: List<ModuleFailureHints.Hint> = emptyList(),
    val parsed: Map<String, String> = emptyMap(),
) {
    companion object {
        fun failure(
            exitCode: Int,
            message: String,
            stdout: String,
            stderr: String,
            operation: String,
        ): ModulesResult = ModulesResult(
            ok = false,
            exitCode = exitCode,
            message = message,
            modules = emptyList(),
            rawStdout = stdout,
            rawStderr = stderr,
            hints = ModuleFailureHints.analyze(exitCode, stdout, stderr, operation),
        )
    }
}

object ModuleRepository {

    private const val TAG = "Modules"

    fun list(context: android.content.Context, superKey: String): ModulesResult {
        val result = run(context, superKey, listOf("module", "list", "--json"), timeoutSec = 60)
        val stdout = result.stdout
        if (result.timedOut) {
            return ModulesResult.failure(ApdClient.EXIT_TIMEOUT, "apd module list 超时（124）：AP 未在 60s 内返回", stdout, result.stderr, "读取列表")
        }
        if (result.exitCode != ApdClient.EXIT_OK) {
            val message = when (result.exitCode) {
                ApdClient.EXIT_ESCALATION ->
                    "提权被内核拒绝（125）。\n" +
                        (runCatching { KeyMatch.escalationExplanation(context) }
                            .getOrElse { "内核未接受管理器提权：请用当前安装的管理器重新修补镜像并刷入（管理器卸载重装后需重新修补），或导出日志反馈。" })
                ApdClient.EXIT_NOT_EXECUTABLE -> "AP 不可执行（126），需重新部署"
                ApdClient.EXIT_NOT_FOUND -> "AP 不存在（127），需先部署"
                ApdClient.EXIT_FAIL -> "apd 业务失败（1）：${result.stderr.take(400).ifBlank { "无 stderr" }}"
                else -> "apd module list 失败（exit=${result.exitCode}）"
            }
            AppLog.error(TAG, "$message；stdout=${stdout.take(500)}")
            return ModulesResult.failure(result.exitCode, message, stdout, result.stderr, "读取列表")
        }
        if (result.truncated) {
            return ModulesResult.failure(0, "apd module list 输出超过捕获上限被截断，拒绝把不完整列表当作有效结果", stdout, result.stderr, "读取列表")
        }
        val parsed = MiniJson.arrayOfObjects(stdout).map { ModuleInfo.fromMap(it) }
        if (parsed.isEmpty()) {
            val looksEmpty = stdout.trim().isEmpty() || stdout.contains("[]")
            if (!looksEmpty) {
                AppLog.warn(TAG, "apd module list 输出无法解析为对象数组，原始输出：${stdout.take(1000)}")
                return ModulesResult(
                    ok = false,
                    exitCode = 0,
                    message = "输出无法解析为模块数组（schema 不符），已保留原始输出",
                    modules = emptyList(),
                    rawStdout = stdout,
                    rawStderr = result.stderr,
                    hints = listOf(
                        ModuleFailureHints.Hint(
                            cause = "apd 输出与客户端 schema 不一致",
                            action = "把原始输出发给开发者（客户端按 sys-guard 定稿的 v1 schema 解析；可能是 apd 版本不一致，先重新部署 AP）",
                            basis = "JSON 解析失败",
                        ),
                    ),
                )
            }
        }
        AppLog.info(TAG, "模块列表：${parsed.size} 个")
        val enriched = enrichWebUi(context, superKey, parsed)
        return ModulesResult(true, 0, "共 ${enriched.size} 个模块", enriched, stdout, result.stderr)
    }

    private fun enrichWebUi(
        context: android.content.Context,
        superKey: String,
        modules: List<ModuleInfo>,
    ): List<ModuleInfo> {
        if (modules.isEmpty()) return modules
        val script = "for d in /data/adb/modules/*/webroot/index.html; do " +
            "[ -f \"\$d\" ] || continue; " +
            "d=\$(dirname \"\$d\"); b=\$(basename \"\$d\"); echo \"\$b\"; done"
        val probe = runCatching {
            ApdClient.rootExec(
                context = context,
                superKey = superKey,
                command = listOf("/system/bin/sh", "-c", script),
                timeoutSec = 10,
            )
        }.getOrNull()
        if (probe == null || !probe.ok) {
            AppLog.warn(TAG, "WebUI webroot 兜底扫描未完成（保留 apd 字段结果）")
            return modules
        }
        val ids = probe.stdout.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toSet()
        return modules.map { m ->
            val flag = m.hasWebUi || m.id in ids
            if (flag != m.hasWebUi) m.copy(hasWebUi = flag) else m
        }
    }

    fun setEnabled(context: android.content.Context, superKey: String, moduleId: String, enable: Boolean): ModulesResult {
        val action = if (enable) "enable" else "disable"
        val result = run(context, superKey, listOf("module", action, moduleId), timeoutSec = 60)
        val ok = !result.timedOut && result.exitCode == ApdClient.EXIT_OK
        AppLog.info(TAG, "module $action $moduleId → exit=${result.exitCode} ${result.describe()}")
        return ModulesResult(
            ok = ok,
            exitCode = if (result.timedOut) ApdClient.EXIT_TIMEOUT else result.exitCode,
            message = if (ok) "已${if (enable) "启用" else "禁用"} $moduleId" else result.describe(),
            rawStdout = result.stdout,
            rawStderr = result.stderr,
            hints = if (ok) emptyList() else ModuleFailureHints.analyze(
                result.exitCode, result.stdout, result.stderr, if (enable) "启用" else "禁用",
                keyHint(context, result),
            ),
        )
    }

    fun install(
        context: android.content.Context,
        superKey: String,
        zip: java.io.File,
        onOutputLine: ((String) -> Unit)? = null,
    ): ModulesResult {
        val result = run(
            context,
            superKey,
            listOf("module", "install", zip.absolutePath, "--json"),
            timeoutSec = 300,
            onOutputLine = onOutputLine,
        )
        val obj = MiniJson.objectOf(result.stdout)
        val serverOk = obj["ok"]?.toBooleanStrictOrNull()
        val ok = !result.timedOut && result.exitCode == ApdClient.EXIT_OK && serverOk != false
        val message = when {
            result.timedOut -> "安装超时（124）：apd 未在 300s 内完成，请查看日志"
            ok -> buildString {
                append("安装完成")
                obj["id"]?.let { append("：id=").append(it) }
                obj["version"]?.let { append("，version=").append(it) }
                obj["active_after_reboot"]?.let { append("，重启后生效=").append(it) }
                obj["update_pending"]?.let { append("，update_pending=").append(it) }
                obj["avb_untouched"]?.let { append("，AVB 未触碰=").append(it) }
            }
            else -> "安装失败（exit=${result.exitCode}）：" +
                (obj["error"] ?: result.stderr.take(500).ifBlank { "无 stderr" })
        }
        AppLog.info(TAG, "module install exit=${result.exitCode} ok=$ok")
        return ModulesResult(
            ok = ok,
            exitCode = if (result.timedOut) ApdClient.EXIT_TIMEOUT else result.exitCode,
            message = message,
            rawStdout = result.stdout,
            rawStderr = result.stderr,
            hints = if (ok) emptyList() else ModuleFailureHints.analyze(
                if (result.timedOut) ApdClient.EXIT_TIMEOUT else result.exitCode,
                result.stdout, result.stderr, "安装",
                keyHint(context, result),
            ),
            parsed = obj,
        )
    }

    fun uninstall(context: android.content.Context, superKey: String, moduleId: String): ModulesResult {
        val result = run(context, superKey, listOf("module", "uninstall", moduleId, "--json"), timeoutSec = 120)
        val obj = MiniJson.objectOf(result.stdout)
        val ok = !result.timedOut && result.exitCode == ApdClient.EXIT_OK && obj["ok"]?.toBooleanStrictOrNull() != false
        AppLog.info(TAG, "module uninstall $moduleId → exit=${result.exitCode} ${result.describe()}")
        return ModulesResult(
            ok = ok,
            exitCode = if (result.timedOut) ApdClient.EXIT_TIMEOUT else result.exitCode,
            message = when {
                result.timedOut -> "卸载超时（124）"
                ok -> buildString {
                    append("已卸载 $moduleId")
                    obj["remove_pending"]?.let { append("（remove_pending=").append(it).append("）") }
                    obj["applied_after_reboot"]?.let { append("，重启后生效=").append(it) }
                }
                else -> "卸载失败（exit=${result.exitCode}）：" + (obj["error"] ?: result.describe())
            },
            rawStdout = result.stdout,
            rawStderr = result.stderr,
            hints = if (ok) emptyList() else ModuleFailureHints.analyze(
                result.exitCode, result.stdout, result.stderr, "卸载",
                keyHint(context, result),
            ),
            parsed = obj,
        )
    }

    fun undoUninstall(context: android.content.Context, superKey: String, moduleId: String): ModulesResult {
        val result = run(context, superKey, listOf("module", "undo-uninstall", moduleId), timeoutSec = 60)
        val obj = MiniJson.objectOf(result.stdout)
        val ok = !result.timedOut && result.exitCode == ApdClient.EXIT_OK &&
            obj["ok"]?.toBooleanStrictOrNull() != false
        AppLog.info(TAG, "module undo-uninstall $moduleId → exit=${result.exitCode} ${result.describe()}")
        return ModulesResult(
            ok = ok,
            exitCode = if (result.timedOut) ApdClient.EXIT_TIMEOUT else result.exitCode,
            message = when {
                result.timedOut -> "撤销卸载超时（124）"
                ok -> "已撤销卸载 $moduleId（下次重启不会删除）"
                else -> "撤销卸载失败（exit=${result.exitCode}）：" +
                    (obj["error"] ?: result.stderr.take(500).ifBlank { "无 stderr" })
            },
            rawStdout = result.stdout,
            rawStderr = result.stderr,
            hints = if (ok) emptyList() else ModuleFailureHints.analyze(
                result.exitCode, result.stdout, result.stderr, "撤销卸载",
                keyHint(context, result),
            ),
            parsed = obj,
        )
    }

    fun runAction(context: android.content.Context, superKey: String, moduleId: String): ModulesResult {
        val result = run(context, superKey, listOf("module", "action", moduleId), timeoutSec = 180)
        val ok = !result.timedOut && result.exitCode == ApdClient.EXIT_OK
        AppLog.info(TAG, "module action $moduleId → exit=${result.exitCode} ${result.describe()}")
        return ModulesResult(
            ok = ok,
            exitCode = if (result.timedOut) ApdClient.EXIT_TIMEOUT else result.exitCode,
            message = when {
                result.timedOut -> "action 脚本超时（124）：apd 未在 180s 内完成"
                ok -> "action 已执行（exit=0）"
                else -> "action 执行失败（exit=${result.exitCode}）：" +
                    result.stderr.take(500).ifBlank { result.stdout.take(500).ifBlank { "无输出" } }
            },
            rawStdout = result.stdout,
            rawStderr = result.stderr,
            hints = if (ok) emptyList() else ModuleFailureHints.analyze(
                result.exitCode, result.stdout, result.stderr, "运行 action",
                keyHint(context, result),
            ),
        )
    }

    fun validateZip(file: java.io.File): String? {
        if (!file.isFile) return "文件不存在"
        if (file.length() <= 0) return "文件为空"
        if (file.length() > 512L * 1024 * 1024) return "文件过大（>512MB）"
        val ok = runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val buf = ByteArray(4)
                raf.readFully(buf)
                buf[0] == 0x50.toByte() && buf[1] == 0x4B.toByte() &&
                    (buf[2] == 0x03.toByte() || buf[2] == 0x05.toByte() || buf[2] == 0x07.toByte())
            }
        }.getOrDefault(false)
        return if (ok) null else "不是有效 zip（缺少 PK 头；模块包应为 .zip）"
    }

    private fun run(
        context: android.content.Context,
        superKey: String,
        subCommand: List<String>,
        timeoutSec: Int,
        onOutputLine: ((String) -> Unit)? = null,
    ): ApdClient.Result = ApdClient.apd(
        context = context,
        superKey = superKey,
        subCommand = subCommand,
        timeoutSec = timeoutSec,
        onOutputLine = onOutputLine,
    )

    private fun keyHint(context: android.content.Context, result: ApdClient.Result): String? =
        if (result.exitCode == ApdClient.EXIT_ESCALATION) {
            runCatching { KeyMatch.escalationExplanation(context) }.getOrNull()
        } else {
            null
        }
}
