# SPRoot UI 重写契约：数据/核心层公开 API 清单

> 只读分析产物。目标读者：重写 UI 的工程师。**本文档不描述实现，只描述契约。**
> 源码根：`D:\dsh\SPROOT\app\src\main\java\com\sproot\manager\`（另有 `me\sproot\patch\NativeEngine.kt`）。
> 标注 `UNKNOWN` 的地方表示现有代码无法确证，不要凭猜测补全。

## 0. 总览与硬性事实

- 应用包名：`com.sproot.manager`；核心包 `com.sproot.manager.core`；JNI 包 `me.sproot.patch`；UI 包 `com.sproot.manager.ui{,.pages,.components,.theme}`。
- UI 栈是 **miuix-kmp**（`top.yukonga.miuix.kmp.*`），**不是** Material3。所有 `Card/Text/Scaffold/Switch/IconButton/TopAppBar` 都来自 miuix。
- **全核心层零协程**：core 包中没有任何 `suspend`、`Flow`、`StateFlow`、`LiveData`。全部是同步阻塞函数，调用方必须自己切线程（现有 UI 一律 `Thread { ... }.start()`）。
- 唯一的响应式状态只有两处：`AppLog.entries`（Compose `MutableState<List<LogEntry>>`）与 `PatchPipeline.uiState`（Compose `State<PatchUiState>`）。
- 绝大多数 API 的第一个参数是 `Context`，**必须是 appContext/Activity Context**（内部大量 `context.filesDir`、`context.nativeLibraryDir`、`context.assets`、`context.packageManager`）。用 `applicationContext` 最安全；`SecretStore` 会持有传入的 Context。
- 不需要 root 权限即可调用任何 API；root 能力全部通过 `libapd.so` 子进程 + root key 获得。

---

## 1. `com.sproot.manager.core` —— 逐文件公开 API

### 1.1 `Models.kt` —— 全局模型（纯数据，无副作用）

```kotlin
enum class LogLevel { DEBUG, INFO, WARN, ERROR }

data class LogEntry(
    val timeMs: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
)

enum class PatchStage(val title: String) {
    IDLE("就绪"), PREFLIGHT("环境自检"), COPY_INPUT("准备镜像"), UNPACK("解包 boot.img"),
    DECOMPRESS("解压内核"), PATCH_KERNEL("修补内核"), RECOMPRESS("回压内核"),
    REPACK("重打包 boot.img"), VERIFY("校验产物"), DONE("完成"), FAILED("失败"),
}

enum class PatchMode(val label: String, val description: String, val enabled: Boolean = true) {
    EXPORT_ONLY("仅导出",
        "生成修补后的 boot.img 并保存到 Downloads/SPRoot/，不给刷入指引"),
    EXPORT_AND_GUIDE("导出并给出刷入指引",
        "生成产物 + 校验信息 + fastboot 命令模板 + AVB 风险提示"),
    RESTORE_BACKUP("从备份还原",
        "把修补前的 boot.img 还原到 Downloads/SPRoot/（在设置 → 备份中操作）",
        enabled = false),
    UNINSTALL_RESTORE("卸载并还原内核", "需要已部署 AP；本阶段未开放", enabled = false),
}
// UI 应直接读 .label / .description，不要硬编码文案；.enabled=false 的项必须置灰不可选。

data class PatchUiState(
    val stage: PatchStage = PatchStage.IDLE,
    val progress: Float = 0f,
    val phase: String = "",
    val enginePhase: String = "",
    val enginePct: Int = -1,
    val running: Boolean = false,
    val mode: PatchMode = PatchMode.EXPORT_ONLY,
    val sourceUri: String? = null,      val sourceName: String? = null,
    val initBootSourceUri: String? = null, val initBootSourceName: String? = null,
    val initBootOutputPath: String? = null, val initBootOutputSha256: String? = null,
    val initBootBytes: Long = 0L,
    val workDir: String? = null,
    val outputPath: String? = null, val outputSha256: String? = null, val outputBytes: Long = 0L,
    val kernelBytes: Long = 0L, val kernelEqualLength: Boolean = false,
    val backupSha1: String? = null,
    val avbStatus: String = "", val avbFooterPresent: Boolean = false,
    val avbLengthEqual: Boolean = false, val avbVbmetaEqual: Boolean = false,
    val rcInjected: Boolean = false,
    val rcTarget: String = "", val rcReason: String = "", val rcSource: String = "",
    val reportPath: String? = null, val logPath: String? = null, val rootKey: String? = null,
    val errorCode: String? = null, val errorTitle: String? = null, val errorDetail: String? = null,
    val startedAt: Long = 0L, val finishedAt: Long = 0L,
) {
    val hasError: Boolean get() = errorTitle != null || errorDetail != null
}
// 注意：error* 字段只由 reset() 清空，重新 start() 不会清。

data class CapabilityItem(
    val key: String, val label: String, val ok: Boolean,
    val detail: String, val blocking: Boolean = true,
)

object EnginePhase { fun label(phase: String): String }
// 已知 phase 取值 → 中文标签：
// read_input→读取内核, parse_kallsyms→解析 kallsyms 符号表,
// derive_offsets→推导 cred/uid/seccomp 偏移, locate_init_cred→定位 init_cred,
// patch_cfi_huawei→修补 CFI / 华为分支, patch_hooks→写入 hook 跳板,
// embed_key→内嵌 Root 密钥（47 字符 + NUL）, write_output→写出修补后内核, done→完成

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
    fun describe(code: Int): String
}
```

### 1.2 `AppLog.kt` —— 内存 + 文件日志（Compose 可观察）

```kotlin
object AppLog {
    val entries: MutableState<List<LogEntry>>          // Compose 可观察；最多保留 4000 条
    fun init(context: Context)
    fun currentLogFile(): File?
    fun debug(tag: String, message: String)
    fun info(tag: String, message: String)
    fun warn(tag: String, message: String)
    fun error(tag: String, message: String, throwable: Throwable? = null)
    fun write(level: LogLevel, tag: String, message: String)
    fun clearMemory()
    fun dumpText(): String
}
```
线程：全部同步写盘（`filesDir/logs/session-<ts>.log`，逐行 flush），**不要在组合期/主线程高频调用**。`entries` 可直接 `collectAsState` 式读取（`AppLog.entries.value`）。

### 1.3 `SecretStore.kt` —— Root 密钥（Android Keystore / AES-256-GCM）

```kotlin
class SecretStore private constructor(private val context: Context) {
    companion object {
        const val KEY_LENGTH = 47
        const val ENGINE_KEY_LENGTH = 48
        var migratedFromLegacy: Boolean          // 只读语义，表示是否从旧版迁移过
        fun get(context: Context): SecretStore
        fun generateKey(): String
        fun isValidKey(key: String): Boolean
        fun kernelKeyOf(raw: String): String
        fun engineKeyOf(raw: String): String
        fun normalizeEngineKey(raw: String): String
        fun fingerprintOf(key: String): String
    }
    @Synchronized fun getOrCreateRootKey(): String
    @Synchronized fun readRootKey(): String?
    @Synchronized fun saveRootKey(raw: String)
    @Synchronized fun rotate(): String
    fun clear()
    fun exportToFile(target: File, key: String)
}
```
线程：**首次调用会进 Keystore 生成/迁移密钥，可能数百毫秒，绝对不能在组合期或主线程执行**。prefs 名 `sproot_secret`。

### 1.4 `KeyMatch.kt` —— 密钥一致性判定

```kotlin
object KeyMatch {
    enum class Verdict { MATCH, APP_KEY_CHANGED, NO_RECORD, DEPLOYED_KEY_STALE }
    fun currentFingerprint(context: Context): String?      // sha256(key[0:16]) 小写 hex
    fun patchedFingerprint(context: Context): String?
    fun deployedFingerprint(context: Context): String?
    fun check(context: Context): Verdict
    fun escalationExplanation(context: Context): String
}
```
语义：`MATCH` 才能正常提权；`APP_KEY_CHANGED` = 重装/换密钥导致内核内嵌密钥失效，需重新修补；`NO_RECORD` = 还没修补过；`DEPLOYED_KEY_STALE` = 已部署的 apd 与当前密钥不符。**UI 必须把 `NO_RECORD` 与 `APP_KEY_CHANGED` 区分显示，后者是错误态。**

### 1.5 `InstallState.kt` —— 安装/刷入状态机（持久化）

```kotlin
object InstallState {
    enum class Status(val label: String, val hint: String) {
        UNPATCHED("未修补"), PATCHING("修补中"), PATCHED_PENDING_FLASH("已修补 · 待刷入"),
        FLASHED_PENDING_REBOOT("已刷入 · 待重启"), ACTIVE("已激活"),
        EXPORT_FAILED("导出失败"), ERROR("错误"),
    }
    data class Artifact(val label: String, val displayPath: String, val sha256: String, val bytes: Long)
    data class Snapshot(
        val status: Status = Status.UNPATCHED,
        val artifactDisplayPath: String? = null,
        val artifactSha256: String? = null,
        val artifactBytes: Long = 0L,
        val kernelEqualLength: Boolean? = null,
        val updatedAt: Long = 0L,
        val note: String? = null,
        val artifacts: List<Artifact> = emptyList(),
        val keyFingerprint: String? = null,
    ) { val updatedAtText: String }

    fun load(context: Context): Snapshot
    fun save(context: Context, snapshot: Snapshot)
    fun markPatching(context: Context, keyFingerprint: String? = null)
    fun markPatchedPendingFlash(
        context: Context, artifactDisplayPath: String, artifactSha256: String,
        artifactBytes: Long, kernelEqualLength: Boolean, audit: String? = null,
        artifacts: List<Artifact> = emptyList(), keyFingerprint: String? = null,
    )
    fun markActiveDetected(context: Context, evidence: String)   // 唯一能进入 ACTIVE 的入口
    fun markExportFailed(context: Context, reason: String)
    fun reconcileStalePatching(context: Context, staleThresholdMs: Long = 30 * 60 * 1000L): Boolean
    fun markError(context: Context, reason: String)
}
```
UI 注意：`PATCHING` 超过 30 分钟属僵尸态，启动时应调 `reconcileStalePatching()`。`ACTIVE` 只能由运行时证据推导，不能由 UI 直接写。

### 1.6 `Capabilities.kt` —— 环境自检

```kotlin
object Capabilities {
    fun collect(context: Context, inputFile: File? = null): List<CapabilityItem>
    fun blockingFailures(items: List<CapabilityItem>): List<CapabilityItem>
    fun formatBytes(bytes: Long): String
}
```
返回的 `key` 固定为：`abi`、`engine`、`magiskboot`、`storage`、`root_key`、`input`。空闲磁盘阈值 `MIN_FREE_BYTES = 3 GiB`。阻塞：会 dlopen 引擎、读 ELF、查 `nativeLibraryDir`。

### 1.7 `PatchEngine.kt` —— JNI 修补引擎（**不需要 root**）

```kotlin
object PatchEngine {
    const val LIB_NAME = "skrootpatch"
    const val LIB_FILE_NAME = "libskrootpatch.so"
    const val JNI_BINDING_VERSION = 2

    data class EngineStatus(
        val path: String, val present: Boolean, val executable: Boolean,
        val aarch64: Boolean, val loaded: Boolean, val version: String?, val detail: String,
    )
    fun libraryFile(context: Context): File
    @Synchronized fun ensureLoaded(): String?          // null = 成功
    fun version(): String?
    fun status(context: Context): EngineStatus
    fun patch(inFile: File, outFile: File, key: String, genKey: Boolean, jsonFile: File, workDir: File): Int
    fun lastError(): String?
    fun lastRootKey(): String?
}
```
`patch()` 在引擎缺失时抛 `IllegalStateException`。返回值为 `EngineExitCode`。`genKey=true` 时由引擎生成密钥。阻塞且耗时（数十秒级），必须在后台线程。

### 1.8 `PatchPipeline.kt` —— 修补总流程（唯一有状态的门面）

```kotlin
object PatchPipeline {
    val uiState: State<PatchUiState>                   // Compose State，UI 直接读
    fun selectMode(mode: PatchMode)
    fun selectInput(uri: Uri?, displayName: String?)
    fun selectInitBootInput(uri: Uri?, displayName: String?)
    fun reset()
    fun start(context: Context)
    fun sha256(file: File): String
}
```
线程：`start()` 内部自建 `Thread("sproot-patch")`，**立即返回**；用 `AtomicBoolean` 防重入，运行中再调 `start()` 是 no-op。进度只通过 `uiState` 推送。

流程（重写 UI 需要知道的顺序，用于文案映射）：
`Capabilities.collect → BackupStore.backup → MagiskBoot unpack/decompress → PatchEngine.patch (JNI) → recompress/repack → 回读校验 + sha256 + 等长校验 → Exporter.exportToDownloads → InstallState.markPatchedPendingFlash`

- `init_boot` 路径**只注入 rc**（`RcInject`），**不修补内核**（Android 13+ 的 init_boot 无内核段）。
- `RcInject.Result.reason` 取值：`injected | no_ramdisk | no_init_rc | extract_failed | add_init_rc_failed | add_rc_failed | verify_failed`。

### 1.9 `MagiskBoot.kt` —— magiskboot 封装

```kotlin
object MagiskBoot {
    const val LIB_FILE_NAME = "libmagiskboot.so"
    data class BinaryStatus(
        val path: String, val present: Boolean, val executable: Boolean,
        val aarch64: Boolean, val elfMachine: String, val detail: String,
    )
    data class ExecResult(val exitCode: Int, val timedOut: Boolean, val lines: List<String>)
    fun binary(context: Context): File
    fun status(context: Context): BinaryStatus
    fun exec(
        context: Context, args: List<String>, workDir: File,
        timeoutMs: Long = 5 * 60 * 1000L, onLine: (String) -> Unit = {},
    ): ExecResult
    fun version(context: Context): String?
}
```
`exec` 用 ProcessBuilder 的 argv 数组，**不经 `sh -c`**（无注入面）；默认超时 5 分钟；`onLine` 在读取线程上回调，**不能直接改 Compose state 之外的东西**。

### 1.10 `ApdClient.kt` —— apd 守护进程调用（提权入口）

```kotlin
object ApdClient {
    data class Result(
        val exitCode: Int, val stdout: String, val stderr: String,
        val timedOut: Boolean, val argv: List<String>,
    ) { val ok: Boolean; fun describe(): String }

    fun rootExec(
        context: Context, superKey: String, command: List<String>,
        uid: Int? = null, sContext: String? = null, timeoutSec: Int? = null,
        outputLineLimit: Int = 2000,
    ): Result
    fun apdBootstrap(context: Context): File
    fun deployedApd(): File
    fun apdBinary(context: Context): File
    fun status(context: Context): CapabilityItem
    fun deployApd(context: Context, superKey: String, sourceDir: String): Result
    fun apd(
        context: Context, superKey: String, subCommand: List<String>,
        uid: Int? = null, sContext: String? = null, timeoutSec: Int? = null,
    ): Result
    fun bundledApdVersion(context: Context): Map<String, String>
    fun deployedApdVersion(context: Context): Map<String, String>
    fun versionMismatchHint(context: Context): String?
    fun runDirect(context: Context, args: List<String>, timeoutSec: Int = 30): Result
    fun versionProbe(context: Context): Result
}
```
线程/安全：所有调用经 `ReentrantLock` 串行化；外层超时 = `(timeoutSec ?: 60) + 15` 秒；密钥写入 `filesDir/exec-keys` 下的临时文件（0600）并在用后删除。**任何一次调用都会阻塞，必须后台线程。**

### 1.11 `AuthRepository.kt` —— root 授权（superuser）数据源

```kotlin
object AuthRepository {
    const val DEFAULT_STATE_NOTICE: String

    data class ListResult(val ok: Boolean, val message: String, val apps: List<AuthApp>, val raw: String = "")
    data class LogResult(val ok: Boolean, val message: String, val entries: List<AuthLogEntry>, val raw: String = "")
    data class UnifiedResult(
        val ok: Boolean, val authOk: Boolean, val message: String, val apps: List<AuthApp>,
    )

    fun unifiedList(context: Context, superKey: String?): UnifiedResult
    fun installedUserApps(context: Context): List<AuthApp>
    fun list(context: Context, superKey: String?): ListResult
    fun setState(context: Context, superKey: String?, uid: Int, state: AuthState): AuthOpResult
    fun revoke(context: Context, superKey: String?, uid: Int): AuthOpResult
    fun log(context: Context, superKey: String?, limit: Int = 100): LogResult
}
```
后端命令：`apd auth list --json`（60s 超时）。`unifiedList` = 系统已装应用 + apd 授权表合并，**这是授权列表页应该用的唯一入口**（`list` 只返回已记录的）。`setState(ASK)` 返回 `supported = false`。

### 1.12 `AuthModels.kt` —— 授权模型

```kotlin
enum class AuthState(val wire: String, val label: String) {
    ALLOW("allow", "允许"), DENY("deny", "拒绝"),
    ASK("ask", "待询问"), NONE("none", "未授权");
    companion object { fun fromWire(raw: String?): AuthState }
}

data class AuthApp(
    val uid: Int, val packageName: String, val label: String, val state: AuthState,
    val lastGrantAt: Long = 0L, val lastDenyAt: Long = 0L, val requestCount: Int = 0,
    val icon: Drawable? = null, val toUid: Int = 0, val sctx: String = "",
    val exclude: Boolean = false,
)

data class AuthLogEntry(
    val ts: Long,                 // unix 毫秒（apd 给秒，Repository 已换算）
    val iso: String, val uid: Int, val packageName: String?,
    val event: String, val state: String?, val decision: String?,
    val cmdName: String?, val detail: String?,
)

data class AuthOpResult(val ok: Boolean, val supported: Boolean, val message: String, val raw: String = "")
```
`icon` 是 `android.graphics.Drawable`（由 Repository 解析 packageManager 得到，可能为 null）——Compose 需 `rememberDrawablePainter` 或自绘。

### 1.13 `Modules.kt` —— 模块列表 / 启停 / 安装

```kotlin
data class ModuleInfo(
    val id: String, val name: String, val version: String, val versionCode: String,
    val author: String, val description: String, val enabled: Boolean,
    val updatePending: Boolean, val installStatus: String,
) {
    companion object { fun fromMap(map: Map<String, String>): ModuleInfo }
}

data class ModulesResult(
    val ok: Boolean, val exitCode: Int, val message: String,
    val modules: List<ModuleInfo> = emptyList(),
    val rawStdout: String = "", val rawStderr: String = "",
    val hints: List<ModuleFailureHints.Hint> = emptyList(),
    val parsed: Map<String, String> = emptyMap(),
) {
    companion object {
        fun failure(exitCode: Int, message: String, stdout: String, stderr: String, operation: String): ModulesResult
    }
}

object ModuleRepository {
    fun list(context: android.content.Context, superKey: String): ModulesResult            // 60s
    fun setEnabled(context: android.content.Context, superKey: String, moduleId: String, enable: Boolean): ModulesResult
    fun install(context: android.content.Context, superKey: String, zip: java.io.File): ModulesResult  // 300s
    fun uninstall(context: android.content.Context, superKey: String, moduleId: String): ModulesResult  // 120s
    fun validateZip(file: java.io.File): String?   // null = 合法；PK 魔数、≤512MB
}
```
后端命令：`apd module list --json`。**没有模块仓库/在线下载 API。**

### 1.14 `DaemonBootstrap.kt` —— 守护进程拉起

```kotlin
object DaemonBootstrap {
    enum class State { RUNNING, STARTED, NOT_DEPLOYED, FAILED }
    data class Result(val state: State, val message: String, val stage: String, val at: Long) {
        val alive: Boolean
        val isNormalInitial: Boolean
        fun describe(): String
    }
    fun load(context: Context): Result?
    @Synchronized fun ensure(context: Context, source: String): Result
    @Synchronized fun ensure(context: Context, source: String, startAttempts: Int): Result
}
```
`NOT_DEPLOYED` 是**正常初始态**，UI 不能标红。`ensure()` 内部拒绝在主线程执行（会抛）。

### 1.15 `BackupStore.kt` —— 原镜像内容寻址备份

```kotlin
object BackupStore {
    data class Backup(
        val sha1: String, val file: File, val size: Long,
        val createdAt: Long, val sourceName: String,
    )
    fun backup(context: Context, source: File, sourceName: String?): Backup
    fun list(context: Context): List<Backup>
    fun restoreToDownloads(context: Context, backup: Backup): Exporter.Exported
    fun delete(context: Context, backup: Backup): Boolean
    fun digest(file: File, algorithm: String): String
}
```
存储于 `filesDir/backups`，索引 `index.tsv`。按 sha1 去重，重复备份直接复用。

### 1.16 `Exporter.kt` —— 导出到 Downloads

```kotlin
object Exporter {
    data class Exported(val displayPath: String, val absolutePath: String, val bytes: Long)
    fun needsLegacyStoragePermission(context: Context): Boolean
    fun deleteExported(context: Context, exported: Exported): Boolean
    fun exportToDownloads(context: Context, source: File, displayName: String): Exported
}
```
目标目录 `Downloads/SPRoot/`。**API 29+ 走 MediaStore，不需要权限；API ≤ 28 需要 `WRITE_EXTERNAL_STORAGE`**（用 `needsLegacyStoragePermission` 判断后由 UI 申请）。

### 1.17 `ApdSelfTest.kt` —— 端到端自检

```kotlin
object ApdSelfTest {
    data class Result(
        val stage: String, val exitCode: Int, val ok: Boolean,
        val summary: String, val raw: String, val at: Long,
    ) {
        val stageLabel: String
        val isNormalInitialState: Boolean
        fun describe(): String
    }
    fun load(context: Context): Result?
    fun save(context: Context, result: Result)
    fun run(context: Context, timeoutSec: Int = 60): Result   // 阻塞
}
```
`stage` 取值：`undeployed | deployed | daemon_ready | needs_repair | no_ap_binary | escalation_failed | timeout | parse_failed | unknown`。
**`undeployed`(exit 0) 与 `escalation_failed`(exit 125) 是正常初始态，禁止显示为红色错误。**

### 1.18 `ModuleExitCode.kt` / `ModuleFailureHints.kt` —— 模块错误码

```kotlin
object ModuleExitCode {
    const val OK = 0
    const val E_USAGE = 2
    const val E_NOT_FOUND = 110
    const val E_ZIP_CORRUPT = 111
    const val E_PROPFILE_INVALID = 112
    const val E_ZIP_UNSAFE = 113
    const val E_LIMIT_EXCEEDED = 114
    const val E_NO_SPACE = 115
    const val E_ID_CONFLICT = 116
    const val E_INSTALL_SCRIPT = 120
    const val E_UNPACK_IO = 121
    const val E_STATE_WRITE = 122
    const val E_TIMEOUT = 124
    const val E_ESCALATION = 125
    const val E_NOT_EXECUTABLE = 126
    const val E_NOT_DEPLOYED = 127
    fun describe(code: Int): Pair<String, String>?     // (cause, action)
}

object ModuleFailureHints {
    data class Hint(val cause: String, val action: String, val basis: String)
    fun analyze(
        exitCode: Int, stdout: String, stderr: String,
        operation: String, keyHint: String? = null,
    ): List<Hint>
}
```

### 1.19 `RcInject.kt` —— init.rc 注入（init_boot 专用）

```kotlin
object RcInject {
    const val TEMPLATE_ASSET = "init.sproot.rc"
    const val TEMPLATE_SOURCE = "apd/assets/init.sproot.rc"
    data class Result(
        val injected: Boolean, val target: String, val reason: String,
        val idempotentHit: Boolean, val source: String,
    )
    data class VerifyResult(val ok: Boolean, val detail: String)
    fun readTemplate(context: Context): Pair<String, String>
    fun inject(context: Context, workDir: File, ramdisk: File?, target: String): Result
    fun verifyProduct(context: Context, image: File, workDir: File): VerifyResult
    fun rollback(workDir: File, ramdisk: File): Boolean
}
```

### 1.20 `Elf.kt` —— ELF / boot image / AVB 探测

```kotlin
object Elf {
    const val AVB_FOOTER_SIZE = 64
    const val EM_AARCH64 = 183
    const val EM_ARM = 40
    const val EM_X86_64 = 62

    data class Header(val isElf: Boolean, val is64Bit: Boolean, val machine: Int, val machineName: String)
    data class AvbFooter(
        val magic: String, val versionMajor: Long, val versionMinor: Long,
        val originalImageSize: Long, val vbmetaOffset: Long, val vbmetaSize: Long, val fileLength: Long,
    ) { fun vbmetaProblem(): String?; fun vbmetaStart(): Long? }

    fun readHeader(path: String): Header?
    fun isAarch64(path: String): Boolean
    fun machineName(machine: Int): String
    fun compressionFormat(file: File): String?
    fun isAndroidBootImage(file: File): Boolean
    fun hasAvbFooter(file: File): Boolean
    fun readAvbFooter(file: File): AvbFooter?
    fun firstDiffOffset(a: File, b: File, offset: Long, size: Long): Long?
}
```

### 1.21 `MiniJson.kt` —— 极简 JSON 解析

```kotlin
object MiniJson {
    fun string(json: String, key: String): String?
    fun int(json: String, key: String): Int?
    fun long(json: String, key: String): Long?
    fun double(json: String, key: String): Double?
    fun arrayOfObjects(json: String?): List<Map<String, String>>
    fun objectOf(json: String?): Map<String, String>
}
```

### 1.22 `CrashHandler.kt` —— 崩溃记录

```kotlin
object CrashHandler {
    fun install(context: Context)
    fun reports(context: Context): List<File>     // filesDir/crash，最新在前
}
```

### 1.23 `BootReceiver.kt` —— 开机自启

```kotlin
class BootReceiver : BroadcastReceiver() {
    companion object { const val BOOT_BUDGET_MS = 8_000L }
}
```
内部用 `goAsync()` + `CountDownLatch` 在 8 秒预算内调 `DaemonBootstrap.ensure()`。UI 不需要直接调用。

---

## 2. `me.sproot.patch.NativeEngine`（包 `me.sproot.patch`，不在 `com.sproot.manager` 下）

```kotlin
object NativeEngine {
    @JvmStatic external fun patch(
        inPath: String, outPath: String,
        key: String?, jsonSink: String?, workdir: String?,
    ): Int
    @JvmStatic external fun engineVersion(): String
}
```
底层 JNI，UI 层**不要直接调用**，统一走 `PatchEngine.patch()`。

---

## 3. 线程 / 上下文 / 权限规则（重写 UI 必须遵守）

| 类别 | 规则 |
|---|---|
| 协程 | core 层 **没有任何 suspend/Flow**。不要试图 `await` 它们。 |
| 阻塞调用 | `ApdClient.*`、`ModuleRepository.*`、`AuthRepository.*`、`MagiskBoot.exec`、`PatchEngine.patch`、`ApdSelfTest.run`、`DaemonBootstrap.ensure`、`SecretStore.getOrCreateRootKey`、`Capabilities.collect`、`Exporter.exportToDownloads`、`BackupStore.*` 全部阻塞，必须后台线程（现有 UI 用 `Thread {}`）。 |
| 组合期禁令 | **组合期不得**碰 Keystore（`getOrCreateRootKey`）、不得 dlopen（`PatchEngine.ensureLoaded`/`ApdClient.status`）、不得做 ELF 探测。现有三页都用 `LaunchedEffect(isCurrentPage) { Thread { ... } }` 模式。 |
| 唯一响应式 | `AppLog.entries`（Compose State）、`PatchPipeline.uiState`（Compose State）。 |
| 主线程拒绝 | `DaemonBootstrap.ensure()` 显式拒绝主线程。 |
| Context | 一律传 `applicationContext` 或 Activity Context；`SecretStore.get()` 会持有它（用 application 避免泄漏）。 |
| 权限（`AndroidManifest.xml` 实测） | `READ_MEDIA_IMAGES`；`WRITE_EXTERNAL_STORAGE`（`android:maxSdkVersion="28"`，仅旧版导出用）；`RECEIVE_BOOT_COMPLETED`（`BootReceiver`）。**没有 `INTERNET` 权限**——清单注释明确"本 App 修补全程离线，禁止构建期/运行期静默下载"。无 root 权限要求。`POST_NOTIFICATIONS` 未声明。 |
| SAF | 选 boot/init_boot 镜像用 `ActivityResultContracts.OpenDocument` + `takePersistableUriPermission`；`PatchPipeline.selectInput(uri, displayName)` 接收 URI 字符串。 |
| 并发 | `ApdClient` 内部串行（ReentrantLock）；`PatchPipeline.start()` 用 AtomicBoolean 防重入；`PatchEngine.ensureLoaded` 与 `SecretStore` 方法 `@Synchronized`。 |

---

## 4. 现有 UI 组件清单

### 4.1 `ui/components`（全部可复用，包 `com.sproot.manager.ui.components`）

| 文件 | 签名 |
|---|---|
| `Widgets.kt` | `fun Context.copyToClipboard(label: String, text: String)` |
| `Widgets.kt` | `@Composable fun SectionCard(title: String, subtitle: String? = null, modifier: Modifier = Modifier, content: @Composable () -> Unit)` |
| `Widgets.kt` | `@Composable fun InfoRow(label: String, value: String, valueColor: Color = MiuixTheme.colorScheme.onSurfaceContainer, monospace: Boolean = false)` |
| `Widgets.kt` | `@Composable fun StatusBadge(ok: Boolean?, text: String)` |
| `Widgets.kt` | `fun maskSecret(raw: String): String` |
| `Widgets.kt` | `@Composable fun LogPanel(modifier: Modifier = Modifier, maxHeightDp: Int = 280, entries: List<LogEntry> = AppLog.entries.value)` |
| `Widgets.kt` | `@Composable fun ActionRow(modifier: Modifier = Modifier, content: @Composable () -> Unit)` |
| `Widgets.kt` | `@Composable fun HSpacer(dp: Int)` / `@Composable fun VSpacer(dp: Int)` |
| `Widgets.kt` | `@Composable fun BodyText(text: String, color: Color = MiuixTheme.colorScheme.onSurfaceContainer)` |
| `Widgets.kt` | `fun formatTime(ms: Long): String`（`"HH:mm:ss"`） |
| `BottomBar.kt` | `class MainPagerState(pagerState: PagerState, coroutineScope: CoroutineScope, animatePageChanges: Boolean)`：`val selectedPage: Int`(private set)、`val isNavigating: Boolean`(private set)、`fun animateToPage(targetIndex: Int)`、`fun syncPage()` |
| `BottomBar.kt` | `@Composable fun rememberMainPagerState(pagerState: PagerState, coroutineScope: CoroutineScope = rememberCoroutineScope(), animatePageChanges: Boolean = true): MainPagerState` |
| `BottomBar.kt` | `enum class BottomBarDestination(val label: String, val icon: ImageVector) { Home("主页", MiuixIcons.Home), Auth("授权", MiuixIcons.Lock), Module("模块", MiuixIcons.Layers), Setting("设置", MiuixIcons.Settings) }` |
| `BottomBar.kt` | `@Composable fun BottomBarMiuix(blurBackdrop: LayerBackdrop?, mainState: MainPagerState, modifier: Modifier = Modifier)` |
| `BottomBar.kt` | `@Composable fun NavigationRailMiuix(mainState: MainPagerState, modifier: Modifier = Modifier, initialExpanded: Boolean = true)` |
| `BottomBar.kt` | `@Composable fun shouldShowSplitPane(): Boolean`（宽度 ≥840dp，或 ≥600dp 且 h/w < 1.2） |
| `BlurExt.kt` | `@Composable fun rememberBlurBackdrop(enableBlur: Boolean = true): LayerBackdrop?`（API<31 或无 RenderEffect 时返回 null） |
| `BlurExt.kt` | `@Composable fun BlurredBar(backdrop: LayerBackdrop?, blurActive: Boolean = true, content: @Composable () -> Unit)` |
| `ConfirmDialog.kt` | `@Composable fun ConfirmDialog(show: Boolean, title: String, message: String?, onConfirm: () -> Unit, onDismiss: () -> Unit, confirmText: String = "确定", dismissText: String = "取消")` |
| `StatusTag.kt` | `@Composable fun StatusTag(label: String, modifier: Modifier = Modifier, backgroundColor: Color, contentColor: Color)` |
| `WarningCard.kt` | `enum class WarningLevel { Error, Notice }` |
| `WarningCard.kt` | `@Composable fun WarningCard(message: String, modifier: Modifier = Modifier, level: WarningLevel = WarningLevel.Error, onClick: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null)` |

> `WarningCard` 使用铁律：**正常初始态（`undeployed`、`escalation_failed`、`NOT_DEPLOYED`、`NO_RECORD`）必须用 `Notice`，禁止红色 `Error`。**

### 4.2 `ui/theme`

| 文件 | 签名 |
|---|---|
| `Theme.kt` | `enum class ColorMode(val value: Int) { SYSTEM(0), LIGHT(1), DARK(2) }`；companion `fun fromValue(value: Int): ColorMode`；`val isSystem: Boolean`；`val isDark: Boolean` |
| `Theme.kt` | `data class AppSettings(val colorMode: ColorMode = ColorMode.SYSTEM, val keyColor: Int = 0)` |
| `Theme.kt` | `val LocalColorMode = staticCompositionLocalOf { 0 }`；`val LocalEnableBlur = staticCompositionLocalOf { true }` |
| `Theme.kt` | `@Composable @ReadOnlyComposable fun isInDarkTheme(): Boolean` |
| `MiuixTheme.kt` | `@Composable fun SPRootTheme(appSettings: AppSettings = AppSettings(), content: @Composable () -> Unit)`（ThemeController TonalSpot + Spec2025） |
| `ThemePrefs.kt` | `object ThemePrefs`：`fun loadColorMode(context: Context): Int`、`fun saveColorMode(context: Context, value: Int)`、`fun loadKeyColor(context: Context): Int`、`fun saveKeyColor(context: Context, value: Int)`、`fun load(context: Context): AppSettings`（prefs `sproot_theme`） |
| `Colors.kt` | `val keyColorOptions: List<Int>`（15 个 ARGB 主色） |

### 4.3 `ui/pages` —— 现有页面入口（重写时作为行为参照，非复用目标）

| 文件 | 公开入口 |
|---|---|
| `HomePage.kt` | `@Composable fun HomePager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true, onGoPatch: () -> Unit = {})`；`data class HomeSnapshot(val install: InstallState.Snapshot = InstallState.Snapshot(), val engine: PatchEngine.EngineStatus? = null, val keyReady: Boolean = false, val daemon: DaemonBootstrap.Result? = null, val loaded: Boolean = false, val keyVerdict: KeyMatch.Verdict = KeyMatch.Verdict.NO_RECORD)` + `companion object { fun load(context: android.content.Context): HomeSnapshot }`（后台线程，禁主线程） |
| `PatchPage.kt` | `@Composable fun PatchPager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true, onBack: () -> Unit = {})`；读 `PatchPipeline.uiState`；SAF `OpenDocument` + `takePersistableUriPermission` |
| `AuthPage.kt` | `@Composable fun AuthPager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true)`；私有 `enum class AuthFilter(val label: String) { ALL("全部应用"), ALLOWED("已授权"), UNAUTHORIZED("未授权") }` |
| `ModulesPage.kt` | `@Composable fun ModulePager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true)`；私有 `enum class ModuleSort(val label: String) { GROUPED("按启用状态分组"), NAME("按名称排序"), UPDATE("有更新优先") }` |
| `SettingsPage.kt` | `@Composable fun SettingsPager(appSettings: AppSettings, onSettingsChange: (AppSettings) -> Unit, bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true, onOpenAbout: () -> Unit = {})` |
| `AboutPage.kt` | `@Composable fun AboutPager(onBack: () -> Unit = {})`；版本来自 `BuildConfig.VERSION_NAME / VERSION_CODE / BUILD_TYPE`；许可文本读 assets（`NOTICE`、`NOTICE-APK.md`、`licenses/GPL-3.0.txt`、`NOTICE-magiskboot.txt`） |
| `AppRoot.kt` | `@Composable fun AppRoot(modifier: Modifier = Modifier)` —— 唯一公开根入口。4 个 Tab：Home/Auth/Module/Settings；Patch 与 About 是状态驱动的二级全屏页（`rememberSaveable` + `BackHandler`），**不是 Tab**。 |

> 各页私有 composable（`AuthAppRow`、`AppIcon`、`AuthStateRow`、`AuthLogCard`、`SearchCard`、`InfoLine`、`ModuleItemCard`、`ModuleIcon`、`InstallResultCard`、`SectionHeader`、`EmptyState`、`LoadingRow`、`KeyColorRow`、`RootKeyCard`、`BackupCard`、`ApdDeployCard`、`EngineSelfCheckCard`、`WorkdirCard` 等）均为 `private`，**不可复用**，重写时需在 components 层重新落地。

---

## 5. 映射建议（KernelSU 概念 → SPRoot 现有 API）

| KernelSU 概念 | SPRoot 现有 API | 状态 |
|---|---|---|
| **root 授权列表（superuser）** | `AuthRepository.unifiedList(context, superKey): UnifiedResult` → `List<AuthApp>`（含 `state: AuthState`、`lastGrantAt/lastDenyAt`、`requestCount`、`toUid`、`sctx`、`exclude`、`icon`） | ✅ 有 |
| 授权变更（允许/拒绝/撤销） | `AuthRepository.setState(context, superKey, uid, AuthState)` / `AuthRepository.revoke(context, superKey, uid)` → `AuthOpResult` | ✅ 有；`ASK` 不支持（`supported=false`） |
| **授权日志（su log）** | `AuthRepository.log(context, superKey, limit = 100): LogResult` → `List<AuthLogEntry>`（`ts/iso/uid/packageName/event/state/decision/cmdName/detail`） | ⚠️ 有，但它是 **apd 的 auth 事件日志**，不是 KSU 那种逐条 su 命令行审计；`cmdName`/`detail` 是唯一接近字段 |
| **模块列表** | `ModuleRepository.list(context, superKey): ModulesResult` → `List<ModuleInfo>` | ✅ 有 |
| 模块启停 / 卸载 | `ModuleRepository.setEnabled(...)` / `ModuleRepository.uninstall(...)` | ✅ 有 |
| 模块安装（本地 zip） | `ModuleRepository.install(context, superKey, zip: File)` + `validateZip(file): String?` | ✅ 有（仅本地文件，需 SAF 选文件后复制成 `File`） |
| **模块仓库（在线模块）** | —— | ❌ **NO EQUIVALENT**。没有任何网络层、仓库索引、下载、更新检查 API；`AndroidManifest.xml` 甚至未声明 `INTERNET` 权限（注释："本 App 修补全程离线"）。`ModuleInfo.updatePending` 只是 apd 上报的本地状态位，不来自远端仓库。 |
| **安装/修补（install/patch）** | `PatchPipeline`（`selectMode` / `selectInput` / `selectInitBootInput` / `start` / `reset` / `uiState`）+ `PatchEngine`（`status`/`patch`）+ `InstallState`（状态机）+ `Capabilities`（自检）+ `BackupStore`（原镜像备份）+ `Exporter`（导出） | ⚠️ 有，但语义不同：SPRoot **只导出到 Downloads**，不直接刷写分区。`PatchMode.RESTORE_BACKUP` / `UNINSTALL_RESTORE` 存在但 `enabled=false`（未实现）。 |
| 直接刷写 / 分区写 | —— | ❌ **NO EQUIVALENT**。无 `flash` API，无 reboot-to-recovery/fastboot 调用。 |
| **设置（settings）** | `ThemePrefs`（`load/saveColorMode/saveKeyColor/load`）+ `SecretStore`（`getOrCreateRootKey`/`rotate`/`clear`/`exportToFile`）+ `AppLog`（日志）+ `BackupStore.list/delete` + `Exporter.needsLegacyStoragePermission` + `ApdSelfTest.load/run` + `DaemonBootstrap` + `Capabilities.collect` | ✅ 有，但**没有统一的 Settings 数据源对象**，是散装 API；重写需自建 SettingsRepository 聚合。 |
| **关于（about）** | 无 API：直接用 `BuildConfig.VERSION_NAME / VERSION_CODE / BUILD_TYPE` + `context.assets.open(...)` | ⚠️ 有数据来源但无封装 API |
| **WebUI** | —— | ❌ **NO EQUIVALENT**。代码库中不存在任何 WebUI/WebView/端口转发/模块 webroot 相关代码（grep `webui` 无命中）。 |
| su 命令执行（供第三方 App 用） | `ApdClient.rootExec(context, superKey, command, uid?, sContext?, timeoutSec?, outputLineLimit)` | ✅ 有（进程内调用，非 shell 暴露） |
| 守护进程状态 / 修复 | `ApdClient.status` / `deployApd` / `versionMismatchHint` + `DaemonBootstrap.ensure` + `ApdSelfTest.run` | ✅ 有 |
| 密钥/指纹管理 | `SecretStore` + `KeyMatch`（`Verdict`） | ✅ 有（KSU 无对应概念，SPRoot 独有） |

### 5.1 重写 UI 时的三条硬约束

1. **没有网络层**。`AndroidManifest.xml` 未声明 `INTERNET` 权限，代码库无任何 HTTP/Socket 客户端。任何"在线模块/仓库/更新检查"UI 都必须先新增网络数据层，现有代码不能支撑。
2. **没有刷写能力**。安装流程终点是"导出 boot/init_boot 到 `Downloads/SPRoot/` + 给出刷入指引"，UI 文案不能承诺自动刷入。
3. **正常初始态不是错误**：`ApdSelfTest` 的 `undeployed`/`escalation_failed`、`DaemonBootstrap` 的 `NOT_DEPLOYED`、`KeyMatch` 的 `NO_RECORD` 都必须用 `WarningLevel.Notice` 呈现。
