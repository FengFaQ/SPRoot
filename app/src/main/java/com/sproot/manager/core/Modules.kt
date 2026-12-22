package com.sproot.manager.core

/**
 * 模块列表模型与解析（`apd module list --json`）。
 *
 * ## Schema v1 定稿（sys-guard 2026-11-08 确认，v2 commit 8b28e87）
 * ```json
 * [
 *   {
 *     "id": "magisk-module-id",
 *     "name": "显示名",
 *     "version": "1.2.3",
 *     "versionCode": 12,
 *     "author": "作者",
 *     "description": "一句话描述",
 *     "enabled": true,
 *     "update_pending": false,
 *     "install_status": "installed"   // v2 待定字段（客户端占位解析，缺失忽略）
 *   }
 * ]
 * ```
 * 解析策略：**容忍缺字段**（缺失显示 "—"），未知字段忽略；解析失败时把**原始 stdout 全文**
 * 展示给用户（绝不静默吞掉，旧版"闪一下"的反面）。
 *
 * ## 写操作（契约 v1.1 §8.3 + sys-guard 计划中的子命令）
 * - `apd module install <zip路径> [--json]`（路径由 App 复制到私有 cache 后传入）
 * - `apd module uninstall <id> [--json]`
 * - `apd module enable|disable <id>`
 * 全部经 `root-exec`；子命令的 `--json` 输出 schema 未定稿时，客户端**只依赖 exit code**
 * 并把原始 stdout/stderr 常驻展示（schema 定稿后再解析进度/失败码）。
 */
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
    /**
     * `module.prop` 带 `metamodule=1|true`（契约 v1.1 §3.1.1）。
     *
     * 管理器用它给模块行打 `META` 徽章、并在卸载时给出「元模块被移除会导致所有模块挂载失效」
     * 的额外警告。默认 false：v1.0 后端不下发此键时按普通模块处理（安全方向 —— 少打一个
     * 徽章，胜过把普通模块误标成元模块）。
     */
    val metamodule: Boolean = false,
    /**
     * 已写 `remove` 标志文件 —— 卸载已排期，**下次重启生效**，此刻模块仍在运行。
     *
     * 这是 UI 上「卸载」与「撤销卸载」的**唯一正确判据**。v1.0 后端没有这个键，早期实现只能
     * 拿 `install_status` 字符串里是否含 "remove" 去猜，而真实 `apd module list --json`
     * 从不下发 `install_status`（该字段恒为空串）→ 撤销卸载入口永远不出现。
     */
    val removePending: Boolean = false,
    /**
     * 模块目录里有 `action.sh` 或 `<id>.lua`，即 `apd module action <id>` 有东西可跑。
     *
     * 没有它就无法判断是否渲染「运行 action」按钮；对无脚本模块调用 `module action`
     * 必然失败，所以宁可不下发按钮。
     */
    val hasAction: Boolean = false,
) {
    /** 行文需要删除线（卸载已排期）时的统一判据，避免各处各自拼字符串。 */
    val strikethrough: Boolean get() = removePending

    companion object {
        /** 从 apd 的 JSON 对象解析；缺字段不外抛 */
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

/** 模块操作（列表/安装/卸载/启停）统一结果；成功失败都带原始输出与中文可操作提示 */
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

/**
 * 模块仓库：唯一入口是 `apd module ...`（经 root-exec，契约 v1.1 §8.3）。
 * App 不直接读写 /data/adb，不猜路径。
 */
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
                            .getOrElse { "当前密钥与内核不匹配：请重新修补镜像并刷入（用当前密钥），或导出日志反馈。" })
                ApdClient.EXIT_NOT_EXECUTABLE -> "AP 不可执行（126），需重新部署"
                ApdClient.EXIT_NOT_FOUND -> "AP 不存在（127），需先部署"
                ApdClient.EXIT_FAIL -> "apd 业务失败（1）：${result.stderr.take(400).ifBlank { "无 stderr" }}"
                else -> "apd module list 失败（exit=${result.exitCode}）"
            }
            AppLog.error(TAG, "$message；stdout=${stdout.take(500)}")
            return ModulesResult.failure(result.exitCode, message, stdout, result.stderr, "读取列表")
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
        return ModulesResult(true, 0, "共 ${parsed.size} 个模块", parsed, stdout, result.stderr)
    }

    /** 启用/禁用（root-exec） */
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

    /**
     * 安装模块（zip 已由调用方复制到 App 私有 cache 并校验过）。
     * 大模块安装可能耗时数十秒，超时 300s；进度依赖 apd 的 --json（schema 待定，暂只显示阶段文案）。
     */
    fun install(context: android.content.Context, superKey: String, zip: java.io.File): ModulesResult {
        val result = run(
            context,
            superKey,
            listOf("module", "install", zip.absolutePath, "--json"),
            timeoutSec = 300,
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

    /** 卸载模块（root-exec） */
    fun uninstall(context: android.content.Context, superKey: String, moduleId: String): ModulesResult {
        val result = run(context, superKey, listOf("module", "uninstall", moduleId), timeoutSec = 120)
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

    /**
     * 撤销已排期的卸载（`apd module undo-uninstall <id>`）。
     *
     * 为什么需要单独一个入口：`uninstall` 只写 `remove` 标志文件，真正的删除发生在**下次
     * post-fs-data**。在重启之前模块仍然完好运行，此时再点「卸载」只会重复写同一个标志，
     * 唯一有意义且不可替代的动作是**撤销**。UI 靠 [ModuleInfo.removePending] 判断该显示哪个按钮。
     */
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

    /**
     * 运行模块自带的 action 脚本（`apd module action <id>`，即 `action.sh` 或 `<id>.lua`）。
     *
     * `module action` 本身**不输出 JSON**（脚本输出就是输出），所以这里不做 schema 解析，
     * 只依赖 exit code 并把 stdout/stderr 原样带回给调用方展示 —— 脚本可能跑几十秒，
     * 超时给到 180s。UI 用 [ModuleInfo.hasAction] 决定是否渲染入口。
     */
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

    /** 校验用户选择的 zip：魔数 PK\x03\x04、非空、大小上限 */
    fun validateZip(file: java.io.File): String? {
        if (!file.isFile) return "文件不存在"
        if (file.length() <= 0) return "文件为空"
        if (file.length() > 512L * 1024 * 1024) return "文件过大（>512MB）"
        val ok = runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val buf = ByteArray(4)
                raf.readFully(buf)
                buf[0] == 0x50.toByte() && buf[1] == 0x4B.toByte() && // 'P' 'K'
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
    ): ApdClient.Result = ApdClient.apd(
        context = context,
        superKey = superKey,
        subCommand = subCommand,
        timeoutSec = timeoutSec,
    )

    /** 125 时的 KeyMatch 精确诊断（裁决②）；非 125 / 诊断异常返回 null（退回通用文案）。 */
    private fun keyHint(context: android.content.Context, result: ApdClient.Result): String? =
        if (result.exitCode == ApdClient.EXIT_ESCALATION) {
            runCatching { KeyMatch.escalationExplanation(context) }.getOrNull()
        } else {
            null
        }
}
