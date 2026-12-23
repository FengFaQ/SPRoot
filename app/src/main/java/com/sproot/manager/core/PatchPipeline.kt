package com.sproot.manager.core

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

object PatchPipeline {

    private const val TAG = "Pipeline"

    private val state = mutableStateOf(PatchUiState())
    val uiState: State<PatchUiState> = state

    private val busy = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    private var stageStartedAt = 0L
    private val stageDurations = mutableListOf<Pair<String, Long>>()

    fun selectMode(mode: PatchMode) {
        if (state.value.running) return
        if (!mode.enabled) {
            AppLog.warn(TAG, "模式「${mode.label}」尚未开放：${mode.description}")
            return
        }
        state.value = state.value.copy(mode = mode)
        AppLog.info(TAG, "修补模式：${mode.label}")
    }

    fun selectInput(uri: Uri?, displayName: String?) {
        val current = state.value
        if (current.running) {
            AppLog.warn(TAG, "修补进行中，忽略重新选择镜像的请求")
            return
        }
        state.value = current.copy(
            sourceUri = uri?.toString(),
            sourceName = displayName,
            stage = PatchStage.IDLE,
            progress = 0f,
            phase = "",
            enginePhase = "",
            enginePct = -1,
        )
        AppLog.info(TAG, "已选择镜像：${displayName ?: "<未命名>"} uri=$uri")
    }

    fun selectInitBootInput(uri: Uri?, displayName: String?) {
        val current = state.value
        if (current.running) {
            AppLog.warn(TAG, "修补进行中，忽略重新选择 init_boot 的请求")
            return
        }
        state.value = current.copy(
            initBootSourceUri = uri?.toString(),
            initBootSourceName = displayName,
        )
        AppLog.info(TAG, "已选择 init_boot：${displayName ?: "<未选择>"} uri=$uri")
    }

    fun reset() {
        if (state.value.running) {
            AppLog.warn(TAG, "修补进行中，禁止重置")
            return
        }
        val mode = state.value.mode
        state.value = PatchUiState(mode = mode)
        stageDurations.clear()
        AppLog.info(TAG, "修补页状态已重置")
    }

    fun start(context: Context) {
        val current = state.value
        if (current.running || !busy.compareAndSet(false, true)) {
            AppLog.warn(TAG, "已有修补任务在运行，忽略重复点击")
            return
        }
        val uriString = current.sourceUri
        if (uriString.isNullOrBlank()) {
            state.value = current.copy(
                stage = PatchStage.FAILED,
                errorTitle = "尚未选择镜像",
                errorDetail = "请先点击「选择 boot.img」并选中你手机的 boot 分区镜像（不是 kernel 本体、不是压缩包）。",
            )
            busy.set(false)
            return
        }

        val appContext = context.applicationContext
        this.appContext = appContext
        AppLog.init(appContext)
        val logFile = AppLog.currentLogFile()

        state.value = current.copy(
            running = true,
            stage = PatchStage.PREFLIGHT,
            progress = 0f,
            phase = "准备中",
            enginePhase = "",
            enginePct = -1,
            startedAt = System.currentTimeMillis(),
            finishedAt = 0L,
            outputPath = null,
            outputInternalPath = null,
            outputSha256 = null,
            outputBytes = 0L,
            initBootOutputPath = null,
            initBootOutputSha256 = null,
            initBootBytes = 0L,
            kernelBytes = 0L,
            kernelEqualLength = false,
            backupSha1 = null,
            reportPath = null,
            rootKey = null,
            errorCode = null,
            errorTitle = null,
            errorDetail = null,
            logPath = logFile?.absolutePath,
            mode = current.mode,
        )
        stageDurations.clear()
        val keyFp = runCatching { SecretStore.get(appContext).readRootKey() }
            .getOrNull()?.let { SecretStore.fingerprintOf(it) }
        InstallState.markPatching(appContext, keyFp)
        AppLog.info(TAG, "修补开始：密钥指纹=${keyFp ?: "<不可用>"}")

        Thread({ execute(appContext, Uri.parse(uriString)) }, "sproot-patch").start()
    }

    private fun execute(context: Context, sourceUri: Uri) {
        var workDir: File? = null
        var rcResult: RcInject.Result? = null
        var initBootProduct: Exporter.Exported? = null
        var initBootSha: String? = null
        var initBootBytesOut = 0L
        var initBootRcInjected = false
        var bootRcInjected = false
        var rcTarget = "boot"
        val initBootUriString = state.value.initBootSourceUri

        try {
            val key = runCatching { SecretStore.get(context).getOrCreateRootKey() }.getOrElse {
                finishFailure(
                    title = "无法初始化管理器认证",
                    detail = "管理器自动认证初始化失败：${it.javaClass.simpleName}: ${it.message}\n" +
                        "请重新打开管理器后再试。",
                    code = null,
                )
                return
            }

            stage(PatchStage.PREFLIGHT, 2f, "检查 ABI / 引擎 / magiskboot / 存储")
            val caps = Capabilities.collect(context)
            val blocking = Capabilities.blockingFailures(caps)
            if (blocking.isNotEmpty()) {
                finishFailure(
                    title = "环境自检未通过（${blocking.size} 项）",
                    detail = blocking.joinToString("\n\n") { "■ ${it.label}\n${it.detail}" },
                    code = null,
                )
                return
            }
            stage(PatchStage.PREFLIGHT, 5f, "环境自检通过")

            stage(PatchStage.COPY_INPUT, 8f, "复制镜像到应用私有工作目录")
            workDir = newWorkDir(context)
            state.value = state.value.copy(workDir = workDir.absolutePath)
            val bootImg = File(workDir, "boot.img")
            val copied = copyUriToFile(context, sourceUri, bootImg)
            AppLog.info(TAG, "输入镜像已落地：${bootImg.absolutePath}（${Capabilities.formatBytes(copied)}）")
            if (copied <= 0L) {
                finishFailure("输入镜像读取失败", "从 URI 读到的字节数为 0。请确认文件可读（不是被其他 App 独占的在线文件）。", null)
                return
            }
            val inputSha = sha256(bootImg)
            AppLog.info(TAG, "输入 boot.img sha256=$inputSha")

            val inputCap = Capabilities.collect(context, bootImg).last()
            if (!inputCap.ok) {
                finishFailure("镜像校验未通过", inputCap.detail, null)
                return
            }

            stage(PatchStage.UNPACK, 12f, "magiskboot unpack")
            val unpack = MagiskBoot.exec(context, listOf("unpack", "boot.img"), workDir!!) { line ->
                AppLog.debug("magiskboot", line)
            }
            if (unpack.timedOut) {
                finishFailure("解包超时", "magiskboot unpack 超过 5 分钟未结束，已强制终止。", null)
                return
            }
            if (unpack.exitCode != 0) {
                finishFailure(
                    "解包失败（magiskboot exit=${unpack.exitCode}）",
                    buildString {
                        append("命令：magiskboot unpack boot.img\n工作目录：${workDir!!.absolutePath}\n")
                        append("完整输出：\n")
                        append(unpack.lines.joinToString("\n").ifBlank { "<无输出>" })
                        append("\n\n提示：常见原因是镜像不是标准 boot.img（可能是 vendor_boot / init_boot），")
                        append("或该机型 boot 头格式不被 magiskboot 支持。")
                    },
                    null,
                )
                return
            }
            val kernel = File(workDir, "kernel")
            if (!kernel.isFile || kernel.length() == 0L) {
                val produced = workDir!!.listFiles()?.joinToString(", ") { it.name } ?: "<空目录>"
                finishFailure(
                    "解包后没有 kernel",
                    "magiskboot unpack 退出码=0，但工作目录缺少 kernel 文件。\n实际产出：$produced\n" +
                        "可能该 boot.img 是 init_boot 或采用非标准布局。",
                    null,
                )
                return
            }
            stage(PatchStage.UNPACK, 25f, "解包完成：kernel ${Capabilities.formatBytes(kernel.length())}")

            val kernelOrig = File(workDir, "kernel.orig")
            kernel.copyTo(kernelOrig, overwrite = true)
            val origSha = sha256(kernelOrig)
            AppLog.info(TAG, "kernel.orig 备份完成 sha256=$origSha（repack 模板基准）")

            val compression = Elf.compressionFormat(kernelOrig)
            val kernelRaw: File
            if (compression != null) {
                stage(PatchStage.DECOMPRESS, 30f, "内核仍为 $compression 压缩，调用 magiskboot decompress")
                val dec = MagiskBoot.exec(context, listOf("decompress", "kernel.orig", "kernel.raw"), workDir!!) { line ->
                    AppLog.debug("magiskboot", line)
                }
                if (dec.timedOut || dec.exitCode != 0) {
                    finishFailure(
                        "内核解压失败（magiskboot exit=${dec.exitCode}）",
                        "格式识别为 $compression。\n完整输出：\n${dec.lines.joinToString("\n").ifBlank { "<无输出>" }}",
                        null,
                    )
                    return
                }
                kernelRaw = File(workDir, "kernel.raw")
                if (!kernelRaw.isFile || kernelRaw.length() == 0L) {
                    finishFailure("内核解压产物缺失", "magiskboot decompress 未生成 kernel.raw。", null)
                    return
                }
            } else {
                stage(PatchStage.DECOMPRESS, 30f, "内核未压缩，直接使用")
                kernelRaw = File(workDir, "kernel.raw")
                kernelOrig.copyTo(kernelRaw, overwrite = true)
            }
            val rawSize = kernelRaw.length()
            val rawSha = sha256(kernelRaw)
            state.value = state.value.copy(kernelBytes = rawSize)
            AppLog.info(TAG, "待修补内核：${kernelRaw.name} size=$rawSize sha256=$rawSha")

            stage(PatchStage.PATCH_KERNEL, 35f, "调用 SK 修补引擎（JNI）")
            val patched = File(workDir, "kernel.patched")
            val jsonFile = File(workDir, "progress.ndjson")
            val watcher = NdjsonProgressWatcher(jsonFile) { evt -> onEngineEvent(evt) }
            watcher.start()
            val exit = try {
                PatchEngine.patch(
                    inFile = kernelRaw,
                    outFile = patched,
            managerUid = android.os.Process.myUid(),
                    jsonFile = jsonFile,
                    workDir = workDir!!,
                )
            } finally {
                watcher.stopAndJoin()
            }
            if (exit != EngineExitCode.OK) {
                val lastError = PatchEngine.lastError()
                finishFailure(
                    "修补引擎失败",
                    buildString {
                        append(EngineExitCode.describe(exit))
                        if (!lastError.isNullOrBlank()) append("\n\n引擎最后错误：\n").append(lastError)
                        append("\n\n工作目录（保留供诊断）：").append(workDir!!.absolutePath)
                        append("\n进度事件：").append(watcher.lastLine ?: "<引擎未写进度>")
                    },
                    "E${exit}",
                )
                return
            }
            if (!patched.isFile || patched.length() == 0L) {
                finishFailure(
                    "引擎返回成功但没有产物",
                    "退出码=0，但 ${patched.absolutePath} 不存在或为空。这违反 C1 §3 铁律，请上报。",
                    "E_INTERNAL",
                )
                return
            }
            if (patched.length() != rawSize) {
                finishFailure(
                    "修补产物长度异常（违反 C1 等长铁律）",
                    "输入 $rawSize 字节，输出 ${patched.length()} 字节。SK 修补必须是纯字节 patch、长度不变；" +
                        "该产物禁止刷入，请上报日志。",
                    "E_INTERNAL",
                )
                return
            }
            val patchedSha = sha256(patched)
            if (patchedSha == rawSha) {
                finishFailure(
                    "修补产物与输入完全一致",
                    "sha256 相同，说明引擎没有实际改写内核（可能命中已修补内核或引擎空转）。",
                    "E_INTERNAL",
                )
                return
            }
            state.value = state.value.copy(kernelEqualLength = true)
            stage(PatchStage.PATCH_KERNEL, 80f, "修补完成：等长 $rawSize 字节，sha256 已变化")
            AppLog.info(TAG, "修补后内核 sha256=$patchedSha（等长校验通过）")

            if (compression != null) {
                stage(PatchStage.RECOMPRESS, 84f, "回压内核（$compression）并覆盖 kernel")
                val recompress = MagiskBoot.exec(
                    context,
                    listOf("compress=$compression", "kernel.patched", "kernel"),
                    workDir!!,
                ) { line -> AppLog.debug("magiskboot", line) }
                if (recompress.timedOut || recompress.exitCode != 0) {
                    finishFailure(
                        "内核回压失败（magiskboot exit=${recompress.exitCode}）",
                        "格式=$compression\n完整输出：\n${recompress.lines.joinToString("\n").ifBlank { "<无输出>" }}",
                        null,
                    )
                    return
                }
            } else {
                stage(PatchStage.RECOMPRESS, 84f, "覆盖 kernel ← kernel.patched")
                patched.copyTo(kernel, overwrite = true)
            }
            val overwrittenSha = sha256(kernel)
            AppLog.info(
                TAG,
                "已覆盖 kernel：sha256=$overwrittenSha（kernel.orig=$origSha，kernel.patched=$patchedSha）",
            )
            if (overwrittenSha == origSha) {
                finishFailure(
                    "补丁未生效（T-12）",
                    "覆盖后的 kernel 与原 kernel 的 sha256 相同（$origSha）。\n" +
                        "可能原因：回压/覆盖步骤没有真正写入。禁止导出该产物。",
                    "T-12",
                )
                return
            }

            if (!initBootUriString.isNullOrBlank()) {
                stage(PatchStage.REPACK, 82f, "注入自启脚本：解包 init_boot.img")
                val initWork = File(workDir, "init_boot").apply {
                    check(mkdirs() || isDirectory) { "无法创建 init_boot 工作目录：${absolutePath}" }
                }
                val initImg = File(initWork, "init_boot.img")
                val copiedInit = copyUriToFile(context, Uri.parse(initBootUriString), initImg)
                if (copiedInit <= 0L) {
                    finishFailure(
                        "init_boot.img 读取失败",
                        "从 URI 读到的字节数为 0。请确认文件可读（不是被其他 App 独占的在线文件）。",
                        null,
                    )
                    return
                }
                val initInputSha = sha256(initImg)
                AppLog.info(TAG, "init_boot.img 已落地：${initImg.absolutePath}（${Capabilities.formatBytes(copiedInit)}）sha256=$initInputSha")
                val initUnpack = MagiskBoot.exec(context, listOf("unpack", "init_boot.img"), initWork) { line ->
                    AppLog.debug("magiskboot", line)
                }
                if (initUnpack.timedOut || initUnpack.exitCode != 0) {
                    finishFailure(
                        "init_boot.img 解包失败（magiskboot exit=${initUnpack.exitCode}）",
                        "完整输出：\n${initUnpack.lines.joinToString("\n").ifBlank { "<无输出>" }}",
                        null,
                    )
                    return
                }
                val initRamdisk = File(initWork, "ramdisk.cpio")
                rcResult = RcInject.inject(context, initWork, initRamdisk.takeIf { it.isFile }, "init_boot")
                initBootRcInjected = rcResult!!.injected
                rcTarget = rcResult!!.target
                state.value = state.value.copy(
                    rcInjected = rcResult!!.injected,
                    rcTarget = rcResult!!.target,
                    rcReason = rcResult!!.reason,
                    rcSource = rcResult!!.source,
                )
                AppLog.info(
                    TAG,
                    "init_boot rc_injected=${rcResult!!.injected}, rc_target=${rcResult!!.target}, " +
                        "rc_source=${rcResult!!.source}, rc_reason=${rcResult!!.reason}, " +
                        "rc_idempotent_hit=${rcResult!!.idempotentHit}",
                )

                val initRepack = MagiskBoot.exec(context, listOf("repack", "init_boot.img"), initWork) { line ->
                    AppLog.debug("magiskboot", line)
                }
                if (initRepack.timedOut || initRepack.exitCode != 0) {
                    finishFailure(
                        "init_boot 重打包失败（magiskboot exit=${initRepack.exitCode}）",
                        "完整输出：\n${initRepack.lines.joinToString("\n").ifBlank { "<无输出>" }}",
                        null,
                    )
                    return
                }
                val initNew = File(initWork, "new-boot.img")
                if (!initNew.isFile || initNew.length() == 0L) {
                    finishFailure(
                        "init_boot 重打包产物缺失",
                        "magiskboot repack 成功但未生成 new-boot.img。目录内容：\n" +
                            (initWork.listFiles()?.joinToString("\n") { it.name } ?: "<空>"),
                        null,
                    )
                    return
                }
                val initPatched = File(initWork, "init_boot_patched.img")
                initNew.copyTo(initPatched, overwrite = true)

                if (initBootRcInjected) {
                    val rcVerify = RcInject.verifyProduct(context, initPatched, initWork)
                    if (!rcVerify.ok) {
                        finishFailure(
                            "自启注入回读校验失败（rc 未进最终 init_boot 镜像）",
                            rcVerify.detail + "\n\n已中止，未导出任何产物。工作目录：" + (workDir?.absolutePath ?: "—"),
                            "RC-VERIFY",
                        )
                        return
                    }
                    AppLog.info(TAG, "init_boot 回读校验通过：${rcVerify.detail}")
                } else {
                    AppLog.info(
                        TAG,
                        "init_boot 未注入 rc（${rcResult?.reason}）→ 产物仍导出；自启由 App 自引导（冷启动/BOOT_COMPLETED）负责",
                    )
                }

                val initAvb = checkAvb(initImg, initPatched, Elf.readAvbFooter(initImg))
                if (!initAvb.ok) {
                    if (initAvb.rollbackCandidate && initBootRcInjected) {
                        AppLog.warn(TAG, "init_boot AVB-2 等长冲突：回滚 rc 注入并重新 repack")
                        val rolledBack = RcInject.rollback(initWork, initRamdisk)
                        if (!rolledBack) {
                            finishFailure("init_boot AVB-2 冲突且无法回滚 rc 注入", initAvb.detail, "AVB-2")
                            return
                        }
                        initBootRcInjected = false
                        rcResult = RcInject.Result(
                            injected = false,
                            target = "init_boot",
                            reason = "avb_length_conflict",
                            idempotentHit = false,
                            source = rcResult?.source ?: RcInject.TEMPLATE_SOURCE,
                        )
                        state.value = state.value.copy(rcInjected = false, rcReason = "avb_length_conflict")
                        val initRepack2 = MagiskBoot.exec(context, listOf("repack", "init_boot.img"), initWork) { line ->
                            AppLog.debug("magiskboot", line)
                        }
                        if (initRepack2.timedOut || initRepack2.exitCode != 0) {
                            finishFailure(
                                "回滚 rc 后 init_boot 重新 repack 失败（magiskboot exit=${initRepack2.exitCode}）",
                                "完整输出：\n${initRepack2.lines.joinToString("\n").ifBlank { "<无输出>" }}",
                                "AVB-2",
                            )
                            return
                        }
                        val initNew2 = File(initWork, "new-boot.img")
                        if (!initNew2.isFile) {
                            finishFailure("回滚 rc 后 init_boot 产物缺失", "magiskboot repack 未生成 new-boot.img。", "AVB-2")
                            return
                        }
                        initNew2.copyTo(initPatched, overwrite = true)
                        val initAvbRetry = checkAvb(initImg, initPatched, Elf.readAvbFooter(initImg))
                        if (!initAvbRetry.ok) {
                            finishFailure(
                                "init_boot ${initAvbRetry.describe}（${initAvbRetry.code}，回滚自启后仍未通过）",
                                initAvbRetry.detail,
                                initAvbRetry.code,
                            )
                            return
                        }
                        AppLog.warn(TAG, "init_boot 已回滚自启，AVB 校验通过（${initAvbRetry.describe}）")
                    } else {
                        finishFailure(
                            "init_boot ${initAvb.describe}（${initAvb.code}）",
                            initAvb.detail,
                            initAvb.code,
                        )
                        return
                    }
                } else {
                    AppLog.info(TAG, "init_boot AVB 校验通过：${initAvb.describe}")
                }
                initBootSha = sha256(initPatched)
                initBootBytesOut = initPatched.length()
                state.value = state.value.copy(
                    initBootOutputSha256 = initBootSha,
                    initBootBytes = initBootBytesOut,
                )
                AppLog.info(
                    TAG,
                    "自启注入产物就绪（init_boot.img）：sha256=$initBootSha size=$initBootBytesOut rc_injected=$initBootRcInjected",
                )
            } else {
                AppLog.info(
                    TAG,
                    "未选择 init_boot.img：跳过自启注入（人类指令 A：改由 App 冷启动/BOOT_COMPLETED 自引导拉起 AP 守护）",
                )
            }

            val ramdisk = File(workDir, "ramdisk.cpio")
            if (initBootUriString.isNullOrBlank()) {
                AppLog.info(
                    TAG,
                    "未选择 init_boot.img：跳过开机自启 rc 注入（App 冷启动 / BOOT_COMPLETED 自引导拉起 AP 守护）",
                )
            } else if (rcResult?.injected == true) {
                AppLog.info(
                    TAG,
                    "rc 已在 ${rcResult?.target} 注入成功，boot ramdisk 不再重复注入" +
                        "（rc_target=${rcResult?.target}，rc_source=${rcResult?.source}）",
                )
            } else {
                rcTarget = "boot"
                stage(PatchStage.REPACK, 86f, "尝试注入开机自启 rc（target=boot，init_boot 回退）")
                rcResult = RcInject.inject(context, workDir, ramdisk.takeIf { it.isFile }, rcTarget)
                bootRcInjected = rcResult?.injected == true
                state.value = state.value.copy(
                    rcInjected = rcResult!!.injected,
                    rcTarget = rcResult!!.target,
                    rcReason = rcResult!!.reason,
                    rcSource = rcResult!!.source,
                )
                AppLog.info(
                    TAG,
                    "rc_injected=${rcResult!!.injected}, rc_target=${rcResult!!.target}, " +
                        "rc_source=${rcResult!!.source}, rc_reason=${rcResult!!.reason}, " +
                        "rc_idempotent_hit=${rcResult!!.idempotentHit}" +
                        (if (rcResult!!.injected) {
                            "（rc 已注入 ≠ 已开启自启：需 AP 部署完成并写入 /data/adb/sproot/key(0600) 后，开机才会拉起 AP daemon）"
                        } else {
                            "（不影响产物合规，可手动启动 AP）"
                        }),
                )
            }

            stage(PatchStage.REPACK, 88f, "magiskboot repack")
            val repack = MagiskBoot.exec(context, listOf("repack", "boot.img"), workDir!!) { line ->
                AppLog.debug("magiskboot", line)
            }
            if (repack.timedOut || repack.exitCode != 0) {
                finishFailure(
                    "重打包失败（magiskboot exit=${repack.exitCode}）",
                    "完整输出：\n${repack.lines.joinToString("\n").ifBlank { "<无输出>" }}",
                    null,
                )
                return
            }
            val newBoot = File(workDir, "new-boot.img")
            if (!newBoot.isFile || newBoot.length() == 0L) {
                finishFailure(
                    "重打包产物缺失",
                    "magiskboot repack 成功但未生成 new-boot.img。目录内容：\n" +
                        (workDir!!.listFiles()?.joinToString("\n") { it.name } ?: "<空>"),
                    null,
                )
                return
            }

            stage(PatchStage.VERIFY, 90f, "回读 new-boot.img 校验补丁是否真实生效")
            val verifyDir = File(workDir, "verify").apply {
                check(mkdirs() || isDirectory) { "无法创建校验目录：${absolutePath}" }
            }
            newBoot.copyTo(File(verifyDir, "new-boot.img"), overwrite = true)
            val verifyUnpack = MagiskBoot.exec(context, listOf("unpack", "new-boot.img"), verifyDir) { line ->
                AppLog.debug("magiskboot", line)
            }
            if (verifyUnpack.timedOut || verifyUnpack.exitCode != 0) {
                finishFailure(
                    "回读校验失败：无法 unpack 产物（magiskboot exit=${verifyUnpack.exitCode}）",
                    "完整输出：\n${verifyUnpack.lines.joinToString("\n").ifBlank { "<无输出>" }}",
                    "T-12",
                )
                return
            }
            val verifyKernel = File(verifyDir, "kernel")
            if (!verifyKernel.isFile || verifyKernel.length() == 0L) {
                finishFailure(
                    "回读校验失败：产物里没有 kernel",
                    "unpack 产物目录：\n" + (verifyDir.listFiles()?.joinToString("\n") { it.name } ?: "<空>"),
                    "T-12",
                )
                return
            }
            val verifyRaw: File
            if (compression != null) {
                val dec2 = MagiskBoot.exec(context, listOf("decompress", "kernel", "kernel.check"), verifyDir) { line ->
                    AppLog.debug("magiskboot", line)
                }
                if (dec2.timedOut || dec2.exitCode != 0) {
                    finishFailure(
                        "回读校验失败：产物 kernel 解压失败（magiskboot exit=${dec2.exitCode}）",
                        "完整输出：\n${dec2.lines.joinToString("\n").ifBlank { "<无输出>" }}",
                        "T-12",
                    )
                    return
                }
                verifyRaw = File(verifyDir, "kernel.check")
            } else {
                verifyRaw = verifyKernel
            }
            val verifySha = sha256(verifyRaw)
            val verifyMatchesPatched = verifySha == patchedSha
            val verifyDiffersFromOrig = verifySha != rawSha
            AppLog.info(
                TAG,
                "回读校验：new-boot.img 内 kernel sha256=$verifySha；" +
                    "kernel.patched=$patchedSha；kernel.orig(raw)=$rawSha；" +
                    "匹配修补=$verifyMatchesPatched；不同于原始=$verifyDiffersFromOrig",
            )
            if (!verifyMatchesPatched || !verifyDiffersFromOrig) {
                finishFailure(
                    "补丁未生效（T-12）：产物里的 kernel 不是修补后的 kernel",
                    buildString {
                        append("这是最隐蔽的失败模式：magiskboot repack 会静默使用原始 kernel。\n\n")
                        append("回读 kernel sha256 = $verifySha\n")
                        append("期望（kernel.patched）= $patchedSha\n")
                        append("原始（kernel.orig/raw）= $rawSha\n")
                        append("匹配修补 = $verifyMatchesPatched；不同于原始 = $verifyDiffersFromOrig\n\n")
                        append("已中止，未导出任何产物。工作目录：").append(workDir!!.absolutePath)
                    },
                    "T-12",
                )
                return
            }
            val avbInputFooter = Elf.readAvbFooter(bootImg)
            val avbCheck = checkAvb(bootImg, newBoot, avbInputFooter)
            if (!avbCheck.ok) {
                if (avbCheck.rollbackCandidate && bootRcInjected) {
                    AppLog.warn(TAG, "AVB-2 等长冲突：回滚 rc 注入并重新 repack（rc_injected=false, reason=avb_length_conflict）")
                    val rolledBack = RcInject.rollback(workDir!!, File(workDir, "ramdisk.cpio"))
                    if (rolledBack) {
                        rcResult = RcInject.Result(
                            injected = false,
                            target = rcTarget,
                            reason = "avb_length_conflict",
                            idempotentHit = false,
                            source = rcResult?.source ?: RcInject.TEMPLATE_SOURCE,
                        )
                        state.value = state.value.copy(rcInjected = false, rcReason = "avb_length_conflict")
                        val repack2 = MagiskBoot.exec(context, listOf("repack", "boot.img"), workDir!!) { line ->
                            AppLog.debug("magiskboot", line)
                        }
                        if (repack2.timedOut || repack2.exitCode != 0) {
                            finishFailure(
                                "回滚 rc 后重新 repack 失败（magiskboot exit=${repack2.exitCode}）",
                                "完整输出：\n${repack2.lines.joinToString("\n").ifBlank { "<无输出>" }}",
                                "AVB-2",
                            )
                            return
                        }
                        val readbackSha = kernelReadbackSha(context, workDir!!, compression)
                        if (readbackSha != patchedSha) {
                            finishFailure(
                                "回滚 rc 后补丁未生效（T-12）",
                                "回读 kernel sha256=$readbackSha，期望 kernel.patched=$patchedSha。已中止，未导出。",
                                "T-12",
                            )
                            return
                        }
                        val avbRetry = checkAvb(bootImg, newBoot, avbInputFooter)
                        state.value = state.value.copy(
                            avbStatus = avbRetry.describe,
                            avbFooterPresent = avbRetry.footerPresent,
                            avbLengthEqual = avbRetry.lengthEqual,
                            avbVbmetaEqual = avbRetry.vbmetaEqual,
                        )
                        if (!avbRetry.ok) {
                            finishFailure(
                                "${avbRetry.describe}（${avbRetry.code}，回滚自启后仍未通过）",
                                avbRetry.detail,
                                avbRetry.code,
                            )
                            return
                        }
                        AppLog.warn(TAG, "已回滚自启，产物 AVB 校验通过（${avbRetry.describe}）")
                    } else {
                        finishFailure("AVB-2 等长冲突且无法回滚 rc 注入", avbCheck.detail, "AVB-2")
                        return
                    }
                } else {
                    state.value = state.value.copy(
                        avbStatus = avbCheck.describe,
                        avbFooterPresent = avbCheck.footerPresent,
                        avbLengthEqual = avbCheck.lengthEqual,
                        avbVbmetaEqual = avbCheck.vbmetaEqual,
                    )
                    finishFailure("${avbCheck.describe}（${avbCheck.code}）", avbCheck.detail, avbCheck.code)
                    return
                }
            } else {
                state.value = state.value.copy(
                    avbStatus = avbCheck.describe,
                    avbFooterPresent = avbCheck.footerPresent,
                    avbLengthEqual = avbCheck.lengthEqual,
                    avbVbmetaEqual = avbCheck.vbmetaEqual,
                )
                AppLog.info(TAG, "AVB 校验通过：${avbCheck.describe}")
            }
            stage(PatchStage.VERIFY, 92f, "回读校验通过：补丁已在产物中真实生效")
            val outSha = sha256(newBoot)
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

            if (!initBootUriString.isNullOrBlank()) {
                val initWork = File(workDir, "init_boot")
                val initPatched = File(initWork, "init_boot_patched.img")
                if (!initPatched.isFile || initBootSha == null) {
                    finishFailure(
                        "init_boot 产物缺失",
                        "约定输出 ${initPatched.absolutePath} 不存在或未通过校验。已中止，未导出任何产物。",
                        "E_INTERNAL",
                    )
                    return
                }
            }

            var initBootProduct: Exporter.Exported? = null
            if (!initBootUriString.isNullOrBlank()) {
                val initWork = File(workDir, "init_boot")
                val initPatched = File(initWork, "init_boot_patched.img")
                val initExportName = "init_boot_patched_$stamp.img"
                initBootProduct = runCatching {
                    Exporter.exportToDownloads(context, initPatched, initExportName)
                }.getOrElse { t ->
                    finishExportFailure(context, t, workDir, stamp)
                    return
                }
                state.value = state.value.copy(initBootOutputPath = initBootProduct.displayPath)
                AppLog.info(
                    TAG,
                    "自启注入产物就绪：${initBootProduct.displayPath} size=$initBootBytesOut sha256=$initBootSha",
                )
            }
            val exportName = "boot_patched_$stamp.img"
            val exported = runCatching {
                Exporter.exportToDownloads(context, newBoot, exportName)
            }.getOrElse { t ->
                initBootProduct?.let { runCatching { Exporter.deleteExported(context, it) } }
                finishExportFailure(context, t, workDir, stamp)
                return
            }
            AppLog.info(
                TAG,
                "产物就绪：${exported.displayPath} size=${newBoot.length()} sha256=$outSha",
            )

            val rootKey = PatchEngine.lastRootKey()
                ?.let { raw -> SecretStore.normalizeEngineKey(raw) }
                ?: key
            val reportPathValue = runCatching {
                val reportSource = File(workDir, "kernel.patched.report.json")
                if (reportSource.isFile) {
                    val keepDir = File(context.filesDir, "patch-reports").apply { mkdirs() }
                    val keep = File(keepDir, "patch-report-$stamp.json")
                    reportSource.copyTo(keep, overwrite = true)
                    keep.absolutePath
                } else {
                    null
                }
            }.getOrNull()
            state.value = state.value.copy(
                stage = PatchStage.DONE,
                progress = 1f,
                phase = if (state.value.rcTarget.isBlank()) {
                    "内核修补完成，产物已导出"
                } else {
                    "内核修补 / 自启注入完成，产物已导出"
                },
                running = false,
                outputPath = exported.displayPath,
                outputInternalPath = newBoot.absolutePath,
                outputSha256 = outSha,
                outputBytes = newBoot.length(),
                initBootOutputPath = state.value.initBootOutputPath,
                initBootOutputSha256 = initBootSha,
                initBootBytes = initBootBytesOut,
                kernelEqualLength = true,
                reportPath = reportPathValue,
                rootKey = rootKey,
                finishedAt = System.currentTimeMillis(),
            )
            val artifacts = buildList {
                add(InstallState.Artifact("boot", exported.displayPath, outSha, newBoot.length()))
                initBootProduct?.let { product ->
                    add(
                        InstallState.Artifact(
                            "init_boot",
                            product.displayPath,
                            initBootSha ?: "",
                            initBootBytesOut,
                        ),
                    )
                }
            }
            InstallState.markPatchedPendingFlash(
                context = context,
                artifactDisplayPath = exported.displayPath,
                artifactSha256 = outSha,
                artifactBytes = newBoot.length(),
                kernelEqualLength = true,
                audit = "AVB=${state.value.avbStatus}；rc_injected=${state.value.rcInjected}；" +
                    "rc_target=${state.value.rcTarget}；rc_source=${state.value.rcSource}；rc_reason=${state.value.rcReason}；" +
                    "products=" + artifacts.joinToString(",") { "${it.label}:${it.sha256.take(12)}@${it.bytes}" },
                artifacts = artifacts,
                keyFingerprint = SecretStore.managerUidFingerprint(android.os.Process.myUid()),
            )
            AppLog.info(
                TAG,
                "==== 修补成功 ==== 产物=${exported.displayPath} sha256=$outSha 密钥指纹=${SecretStore.fingerprintOf(rootKey)}",
            )
            logStageDurations()
        } catch (t: Throwable) {
            finishFailure(
                "修补异常中断",
                "阶段=${state.value.stage.title} 进度=${(state.value.progress * 100).toInt()}%\n" +
                    "${t.javaClass.name}: ${t.message}\n\n${t.stackTraceToString()}",
                null,
            )
        } finally {
            busy.set(false)
            runCatching {
                if (sourceUri.scheme == "file") {
                    val f = sourceUri.path?.let { File(it) }
                    if (f?.parentFile?.name == "link-patch") f.delete()
                }
            }
            if (workDir != null) {
                val failed = state.value.stage == PatchStage.FAILED
                if (!failed && state.value.outputInternalPath == null) {
                    AppLog.info(TAG, "清理工作目录：${workDir.absolutePath}")
                    runCatching { workDir.deleteRecursively() }
                } else {
                    AppLog.warn(TAG, "失败现场保留：${workDir.absolutePath}（供诊断，可在设置页清理）")
                }
            }
            state.value = state.value.copy(
                logPath = AppLog.currentLogFile()?.absolutePath,
                finishedAt = if (state.value.finishedAt == 0L) System.currentTimeMillis() else state.value.finishedAt,
            )
        }
    }

    private fun onEngineEvent(evt: String) {
        val event = MiniJson.string(evt, "event")
        if (event == null || event == "progress") {
            val phase = MiniJson.string(evt, "phase") ?: "working"
            val pct = (MiniJson.int(evt, "pct") ?: MiniJson.int(evt, "percent"))?.coerceIn(0, 100) ?: 0
            val detail = MiniJson.string(evt, "detail") ?: ""
            val mapped = (35f + pct * 0.45f).coerceIn(35f, 80f)
            val prev = state.value
            val next = mapped / 100f
            state.value = prev.copy(
                stage = PatchStage.PATCH_KERNEL,
                progress = maxOf(prev.progress, next),
                phase = buildString {
                    append("引擎：").append(EnginePhase.label(phase)).append("（").append(pct).append("%）")
                    if (detail.isNotBlank()) append(" · ").append(detail.take(120))
                },
                enginePhase = phase,
                enginePct = pct,
            )
            AppLog.debug("Engine", "progress phase=$phase pct=$pct detail=$detail → 总进度 ${(maxOf(prev.progress, next) * 100).toInt()}%")
        } else when (event) {
            "result" -> {
                val code = MiniJson.int(evt, "code") ?: -1
                val error = MiniJson.string(evt, "error")
                val key = MiniJson.string(evt, "root_key")
                AppLog.info("Engine", "result code=$code error=${error ?: "<无>"} keyLen=${key?.length ?: 0}")
            }
            else -> AppLog.debug("Engine", "event=$evt")
        }
    }

    private fun stage(stage: PatchStage, progressPercent: Float, phase: String) {
        if (stageStartedAt > 0L) {
            val elapsed = System.currentTimeMillis() - stageStartedAt
            stageDurations += (state.value.stage.title to elapsed)
            AppLog.info(TAG, "[${state.value.stage.title}] 完成，耗时 ${elapsed}ms")
        }
        stageStartedAt = System.currentTimeMillis()
        state.value = state.value.copy(
            stage = stage,
            progress = (progressPercent / 100f).coerceIn(0f, 1f),
            phase = phase,
        )
        AppLog.info(TAG, "[${stage.title}] $phase（${progressPercent.toInt()}%）")
    }

    private fun logStageDurations() {
        if (stageDurations.isEmpty()) return
        val total = stageDurations.sumOf { it.second }
        AppLog.info(
            TAG,
            "阶段耗时汇总（总 ${total}ms）：" + stageDurations.joinToString("；") { "${it.first} ${it.second}ms" },
        )
    }


    private data class AvbCheck(
        val ok: Boolean,
        val code: String,
        val describe: String,
        val detail: String,
        val footerPresent: Boolean,
        val lengthEqual: Boolean,
        val vbmetaEqual: Boolean,
        val rollbackCandidate: Boolean,
    )

    private fun checkAvb(input: File, output: File, inputFooter: Elf.AvbFooter?): AvbCheck {
        val outputFooter = Elf.readAvbFooter(output)
        val footerPresent = inputFooter != null
        val lengthEqual = input.length() == output.length()
        if (inputFooter == null) {
            AppLog.warn(
                TAG,
                "输入无 AVB footer（兼容无 AVB 镜像）：仅记录总长 ${input.length()} → ${output.length()}，不阻断",
            )
            return AvbCheck(
                ok = true,
                code = "AVB-N/A",
                describe = "输入无 AVB footer，已跳过 AVB-1/2/3（仅记录总长差 ${output.length() - input.length()} B）",
                detail = "",
                footerPresent = false,
                lengthEqual = lengthEqual,
                vbmetaEqual = false,
                rollbackCandidate = false,
            )
        }
        if (outputFooter == null) {
            return AvbCheck(
                ok = false,
                code = "AVB-1",
                describe = "AVB 结构丢失",
                detail = "输入含 AVB footer（magic AVBf），但产物不含。可能 repack 改写了尾部布局。禁止刷入。",
                footerPresent = false,
                lengthEqual = lengthEqual,
                vbmetaEqual = false,
                rollbackCandidate = false,
            )
        }
        if (!lengthEqual) {
            val diff = output.length() - input.length()
            return AvbCheck(
                ok = false,
                code = "AVB-2",
                describe = "产物总长与输入不等",
                detail = "输入=${input.length()} B，产物=${output.length()} B，差值=${if (diff > 0) "+" else ""}$diff B。" +
                    "AVB footer 的 original_image_size/vbmeta 偏移是绝对布局，长度变化会导致校验失败。",
                footerPresent = true,
                lengthEqual = false,
                vbmetaEqual = false,
                rollbackCandidate = true,
            )
        }
        if (!inputFooter.raw.contentEquals(outputFooter.raw)) {
            val first = inputFooter.raw.indices.firstOrNull {
                it >= outputFooter.raw.size || inputFooter.raw[it] != outputFooter.raw[it]
            } ?: 0
            return AvbCheck(
                ok = false,
                code = "AVB-3",
                describe = "AVB footer 本体被改写",
                detail = "输入/产物尾部 64 字节 footer 不一致，首个差异在 footer 内偏移 +$first。" +
                    "footer 的 original_image_size/vbmeta 偏移/保留字段必须原样保留，禁止刷入。",
                footerPresent = true,
                lengthEqual = true,
                vbmetaEqual = false,
                rollbackCandidate = false,
            )
        }
        outputFooter.vbmetaProblem()?.let { why ->
            return AvbCheck(
                ok = false,
                code = "AVB-3",
                describe = "产物 AVB footer 字段非法",
                detail = why,
                footerPresent = true,
                lengthEqual = true,
                vbmetaEqual = false,
                rollbackCandidate = false,
            )
        }
        val problem = inputFooter.vbmetaProblem()
        val start = inputFooter.vbmetaStart()
        if (problem != null || start == null) {
            val why = problem ?: "vbmeta 区段无法定位"
            AppLog.warn(TAG, "AVB-3 降级为 WARN：$why")
            return AvbCheck(
                ok = true,
                code = "AVB-3-WARN",
                describe = "AVB-3 未执行（$why，已记录 WARN，不静默跳过）",
                detail = "",
                footerPresent = true,
                lengthEqual = true,
                vbmetaEqual = false,
                rollbackCandidate = false,
            )
        }
        val diffOffset = Elf.firstDiffOffset(input, output, start, inputFooter.vbmetaSize)
        if (diffOffset != null) {
            return AvbCheck(
                ok = false,
                code = "AVB-3",
                describe = "内嵌 vbmeta 区段被改写",
                detail = "内嵌 vbmeta 区段 [${start}, ${start + inputFooter.vbmetaSize}) " +
                    "逐字节比对失败，首个差异偏移=$diffOffset（相对区段 +${diffOffset - start}）。" +
                    "本流程不修改 AVB，出现差异说明 repack 移动/改写了该区段，禁止刷入。",
                footerPresent = true,
                lengthEqual = true,
                vbmetaEqual = false,
                rollbackCandidate = false,
            )
        }
        return AvbCheck(
            ok = true,
            code = "AVB-OK",
            describe = "AVB-1/2/3 通过（footer 保留、总长相等、vbmeta 区段逐字节一致）",
            detail = "",
            footerPresent = true,
            lengthEqual = true,
            vbmetaEqual = true,
            rollbackCandidate = false,
        )
    }

    private fun kernelReadbackSha(context: Context, workDir: File, compression: String?): String? {
        return runCatching {
            val dir = File(workDir, "verify2").apply {
                check(mkdirs() || isDirectory) { "无法创建 verify2 目录" }
            }
            File(workDir, "new-boot.img").copyTo(File(dir, "new-boot.img"), overwrite = true)
            val unpack = MagiskBoot.exec(context, listOf("unpack", "new-boot.img"), dir, 180_000) { }
            if (unpack.exitCode != 0 || unpack.timedOut) return null
            val kernel = File(dir, "kernel")
            if (!kernel.isFile || kernel.length() == 0L) return null
            if (compression == null) return sha256(kernel)
            val dec = MagiskBoot.exec(context, listOf("decompress", "kernel", "kernel.check"), dir, 180_000) { }
            if (dec.exitCode != 0 || dec.timedOut) return null
            val check = File(dir, "kernel.check")
            if (!check.isFile || check.length() == 0L) return null
            sha256(check)
        }.getOrNull()
    }

    private fun finishExportFailure(context: Context, t: Throwable, workDir: File?, stamp: String) {
        val permissionHint = if (
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q &&
            t is SecurityException
        ) {
            "\n\n常见原因：Android 9 及以下写公共 Downloads 需要「写入存储」权限，请到系统设置授权后重试。"
        } else {
            ""
        }
        finishFailure(
            title = "导出失败：产物已生成并保留在应用目录，可重新修补导出",
            detail = "内核修补与全部校验已通过，但写入 Downloads/SPRoot/ 时失败：\n" +
                "${t.javaClass.name}: ${t.message}\n" +
                "工作目录（产物保留）：${workDir?.absolutePath ?: "—"}$permissionHint\n\n" +
                "处理：授予存储权限或清理空间后，点「开始修补」重试（输入镜像相同会复用备份）。\n" +
                "导出批次：$stamp\n\n${t.stackTraceToString()}",
            code = "EXPORT_FAILED",
            persistStatus = InstallState.Status.EXPORT_FAILED,
        )
    }

    private fun finishFailure(
        title: String,
        detail: String,
        code: String?,
        persistStatus: InstallState.Status = InstallState.Status.ERROR,
    ) {        state.value = state.value.copy(
            stage = PatchStage.FAILED,
            running = false,
            errorTitle = title,
            errorDetail = detail,
            errorCode = code,
            phase = title,
            logPath = AppLog.currentLogFile()?.absolutePath,
            finishedAt = System.currentTimeMillis(),
        )
        AppLog.error(TAG, "修补失败：$title\n$detail")
        logStageDurations()
        val ctx = appContext
        if (ctx == null) {
            AppLog.error(TAG, "内部错误：appContext 未初始化 → InstallState.markError 未执行（状态机不会置 ERROR）")
        } else {
            val marked = runCatching {
                when (persistStatus) {
                    InstallState.Status.EXPORT_FAILED -> InstallState.markExportFailed(ctx, title)
                    else -> InstallState.markError(ctx, title)
                }
            }
            if (marked.isSuccess) {
                AppLog.info(TAG, "状态机已置 $persistStatus：$title")
            } else {
                AppLog.error(TAG, "写入 $persistStatus 状态失败（不影响失败展示）：${marked.exceptionOrNull()?.message}")
            }
        }
    }

    private fun newWorkDir(context: Context): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dir = File(File(context.cacheDir, "patch"), "job-$stamp")
        check(dir.mkdirs() || dir.isDirectory) { "无法创建工作目录：${dir.absolutePath}" }
        return dir
    }

    private fun copyUriToFile(context: Context, uri: Uri, target: File): Long {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("contentResolver 无法打开 $uri（可能无读取权限）")
        input.use { stream ->
            target.outputStream().use { out -> stream.copyTo(out) }
        }
        return target.length()
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private class NdjsonProgressWatcher(
        private val file: File,
        private val onEvent: (String) -> Unit,
    ) {
        private val running = AtomicBoolean(true)
        private var thread: Thread? = null

        @Volatile
        var lastLine: String? = null
            private set

        fun start() {
            thread = Thread({
                var position = 0L
                while (running.get()) {
                    if (file.isFile && file.length() > position) {
                        runCatching {
                            RandomAccessFile(file, "r").use { raf ->
                                raf.seek(position)
                                val available = raf.length() - position
                                if (available <= 0L || available > Int.MAX_VALUE) return@use
                                val bytes = ByteArray(available.toInt())
                                raf.readFully(bytes)
                                val complete = bytes.lastIndexOf('\n'.code.toByte())
                                if (complete < 0) return@use
                                position += complete + 1
                                String(bytes, 0, complete, Charsets.UTF_8).lineSequence().forEach { line ->
                                    if (line.isNotBlank()) {
                                        lastLine = line
                                        onEvent(line)
                                    }
                                }
                            }
                        }.onFailure { AppLog.warn("Progress", "读取进度失败：${it.message}") }
                    }
                    Thread.sleep(150)
                }
            }, "engine-progress").apply {
                isDaemon = true
                start()
            }
        }

        fun stopAndJoin() {
            running.set(false)
            runCatching { thread?.join(1500) }
            if (file.isFile) {
                runCatching {
                    file.readLines().filter { it.isNotBlank() }.forEach { line ->
                        if (line != lastLine) onEvent(line)
                    }
                }
            }
        }
    }
}
