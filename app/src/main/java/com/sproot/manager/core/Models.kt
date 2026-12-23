package com.sproot.manager.core

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

data class LogEntry(
    val timeMs: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
)

enum class PatchStage(val title: String) {
    IDLE("就绪"),
    PREFLIGHT("环境自检"),
    COPY_INPUT("准备镜像"),
    UNPACK("解包 boot.img"),
    DECOMPRESS("解压内核"),
    PATCH_KERNEL("修补内核"),
    RECOMPRESS("回压内核"),
    REPACK("重打包 boot.img"),
    VERIFY("校验产物"),
    DONE("完成"),
    FAILED("失败"),
}

enum class PatchMode(val label: String, val description: String, val enabled: Boolean = true) {
    EXPORT_ONLY(
        "仅导出",
        "生成修补后的 boot.img 并保存到 Downloads/SPRoot/，不给刷入指引",
    ),
    EXPORT_AND_GUIDE(
        "导出并给出刷入指引",
        "生成产物 + 校验信息 + fastboot 命令模板 + AVB 风险提示",
    ),
    UNINSTALL_RESTORE(
        "卸载并还原内核",
        "需要已部署 AP；本阶段未开放",
        enabled = false,
    ),
}

data class PatchUiState(
    val stage: PatchStage = PatchStage.IDLE,
    val progress: Float = 0f,
    val phase: String = "",
    val enginePhase: String = "",
    val enginePct: Int = -1,
    val running: Boolean = false,
    val mode: PatchMode = PatchMode.EXPORT_ONLY,
    val sourceUri: String? = null,
    val sourceName: String? = null,
    val initBootSourceUri: String? = null,
    val initBootSourceName: String? = null,
    val initBootOutputPath: String? = null,
    val initBootOutputSha256: String? = null,
    val initBootBytes: Long = 0L,
    val workDir: String? = null,
    val outputPath: String? = null,
    val outputInternalPath: String? = null,
    val outputSha256: String? = null,
    val outputBytes: Long = 0L,
    val kernelBytes: Long = 0L,
    val kernelEqualLength: Boolean = false,
    val backupSha1: String? = null,
    val avbStatus: String = "",
    val avbFooterPresent: Boolean = false,
    val avbLengthEqual: Boolean = false,
    val avbVbmetaEqual: Boolean = false,
    val rcInjected: Boolean = false,
    val rcTarget: String = "",
    val rcReason: String = "",
    val rcSource: String = "",
    val reportPath: String? = null,
    val logPath: String? = null,
    val rootKey: String? = null,
    val errorCode: String? = null,
    val errorTitle: String? = null,
    val errorDetail: String? = null,
    val startedAt: Long = 0L,
    val finishedAt: Long = 0L,
) {
    val hasError: Boolean get() = errorTitle != null || errorDetail != null
}

data class CapabilityItem(
    val key: String,
    val label: String,
    val ok: Boolean,
    val detail: String,
    val blocking: Boolean = true,
)

object EnginePhase {
    fun label(phase: String): String = when (phase) {
        "read_input" -> "读取内核"
        "parse_kallsyms" -> "解析 kallsyms 符号表"
        "derive_offsets" -> "推导 cred/uid/seccomp 偏移"
        "locate_init_cred" -> "定位 init_cred"
        "patch_cfi_huawei" -> "修补 CFI / 华为分支"
        "patch_hooks" -> "写入 hook 跳板"
        "embed_key" -> "内嵌 Root 密钥（47 字符 + NUL）"
        "write_output" -> "写出修补后内核"
        "done" -> "完成"
        else -> phase
    }
}

object EngineExitCode {
    const val OK = 0
    const val E_USAGE = 101
    const val E_INPUT = 102
    const val E_KALLSYMS = 201
    const val E_SYMBOL_MISSING = 202
    const val E_OFFSET_DERIVE = 210
    const val E_INIT_CRED_NOT_FOUND = 211
    const val E_NO_HOOK_SPACE = 220
    const val E_UNSUPPORTED_VERSION = 230
    const val E_WRITE = 240
    const val E_INTERNAL = 250

    fun describe(code: Int): String = when (code) {
        OK -> "成功"
        E_USAGE -> "E_USAGE($code)：调用参数错误（引擎实现或调用方 bug）"
        E_INPUT -> "E_INPUT($code)：输入内核不可读 / 仍是 .img/.gz / 非 arm64 Image"
        E_KALLSYMS -> "E_KALLSYMS($code)：kallsyms 解析失败，该内核暂不支持"
        E_SYMBOL_MISSING -> "E_SYMBOL_MISSING($code)：关键符号缺失，该内核暂不支持"
        E_OFFSET_DERIVE -> "E_OFFSET_DERIVE($code)：cred/uid/seccomp 偏移推导失败"
        E_INIT_CRED_NOT_FOUND -> "E_INIT_CRED_NOT_FOUND($code)：init_cred 模式搜索失败"
        E_NO_HOOK_SPACE -> "E_NO_HOOK_SPACE($code)：shellcode 空间不足（die/cfi 区域过小）"
        E_UNSUPPORTED_VERSION -> "E_UNSUPPORTED_VERSION($code)：内核版本超出 3.10~6.18 支持域"
        E_WRITE -> "E_WRITE($code)：输出写失败（磁盘/权限）"
        E_INTERNAL -> "E_INTERNAL($code)：引擎内部未分类错误"
        else -> "E_UNKNOWN($code)：引擎返回了契约外的退出码"
    }
}
