package com.sproot.manager.ui.pages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproot.manager.BuildConfig
import com.sproot.manager.core.ApdClient
import com.sproot.manager.core.ApdSelfTest
import com.sproot.manager.core.AppLog
import com.sproot.manager.core.BackupStore
import com.sproot.manager.core.BuiltinComponents
import com.sproot.manager.core.Capabilities
import com.sproot.manager.core.CapabilityItem
import com.sproot.manager.core.PatchEngine
import com.sproot.manager.core.SecretStore
import com.sproot.manager.ui.component.bottombar.LocalRailCenterObstructionStart
import com.sproot.manager.ui.component.bottombar.LocalRailTitleAlpha
import com.sproot.manager.ui.component.bottombar.miuixPageHorizontalInsets
import com.sproot.manager.ui.component.bottombar.miuixPageTopBarInsets
import com.sproot.manager.ui.components.ConfirmDialog
import com.sproot.manager.ui.components.WarningCard
import com.sproot.manager.ui.components.WarningLevel
import com.sproot.manager.ui.util.copyToClipboard
import com.sproot.manager.ui.util.maskSecret
import com.sproot.manager.ui.theme.LocalEnableBlur
import com.sproot.manager.ui.util.overScrollTopAppBar
import com.sproot.manager.ui.util.rememberBlurBackdrop
import com.sproot.manager.ui.util.shouldShowSplitPane
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * 设置页 —— 版式照抄 KernelSU `ui/screen/settings/SettingsMiuix.kt`：
 * `GlassTopAppBar` + 单 `item {}` 的 LazyColumn，每组是裸 `Card(padding(top = 12.dp))`，
 * 列表行全部用 miuix `*Preference`，**零图标、无分区标题、无 Column spacedBy**。
 *
 * 设置项全部是 SPRoot 自己的（KSU 的检查更新 / UI 模式 / 授权配置一个不留）：
 * 外观 → 模块简介 → Root 密钥 → 日志 → 原镜像备份 → AP 部署 → 内置组件 → Zygisk 组件 →
 * 引擎自检 → 工作目录 → 卸载 AP → 关于
 *
 * 「内置组件」卡是 ARCHIVE-2026-11-10 §6 的 B 步：把 `app/src/main/assets/builtin/` 里的
 * 官方 release zip 经 `apd module install` 装成模块，Mountify 装完再注入
 * `MOUNT_DEVICE_NAME="APatch"` 并回读确认（全部逻辑在 `core/BuiltinComponents.kt`）。
 *
 * 「Zygisk 组件」卡是**只读**的：数据全部来自 `apd selftest --json` 的 `zygisk` 检查项
 * （apd 侧已实现 zygiskd 进程扫描、`module.prop` 版本读取、`package_config` 权限判定）。
 * 它只报事实、不放开关 —— 装/卸由上面的「内置组件」卡与模块页负责，这里再画一个开关
 * 就是同一件事两处入口。
 *
 * 「卸载 AP」是本页唯一的破坏性操作（KSU 对应 LKM 模式的卸载卡，标红并配二次确认）。
 * **注意 miuix 的 `titleColor` 形参类型是 `BasicComponentColors` 而不是 `Color`**，标红要写
 * `BasicComponentDefaults.titleColor(colorScheme.error)`；直接传 `Color` 会编译失败
 * （`Argument type mismatch: actual type is 'Color', but 'BasicComponentColors' was expected.`）。
 * SPRoot 的 [ApdClient.undeployApd] 会按 `apd/src/deploy.rs` 的顺序
 * 逐项删除部署物，其中 `/data/adb/sproot/key` 一删，旧修补镜像就永久失配 —— 确认框文案
 * 必须把这条写全，不能只说「卸载」。
 */
@Composable
fun SettingsPager(
    bottomInnerPadding: Dp = 0.dp,
    isCurrentPage: Boolean = true,
    onOpenAbout: () -> Unit = {},
    onOpenColorPalette: () -> Unit = {},
) {
    val context = LocalContext.current
    val store = remember { SecretStore.get(context) }
    // 密钥读取会碰 Keystore（首次可能慢）→ 绝不在主线程做
    var key by remember { mutableStateOf<String?>(null) }
    var showKey by remember { mutableStateOf(false) }
    var showRotateConfirm by remember { mutableStateOf(false) }
    var showDeleteBackup by remember { mutableStateOf<BackupStore.Backup?>(null) }
    var backups by remember { mutableStateOf<List<BackupStore.Backup>>(emptyList()) }
    var backupMsg by remember { mutableStateOf<String?>(null) }
    var deployResult by remember { mutableStateOf<String?>(null) }
    var deploying by remember { mutableStateOf(false) }
    var engineReport by remember { mutableStateOf<String?>(null) }
    var selfTest by remember { mutableStateOf(ApdSelfTest.load(context)) }
    var apdStatus by remember { mutableStateOf<CapabilityItem?>(null) }
    var apdMismatch by remember { mutableStateOf<String?>(null) }
    var cleanMsg by remember { mutableStateOf<String?>(null) }
    var selfTestRunning by remember { mutableStateOf(false) }
    var patchDirBytes by remember { mutableStateOf(0L) }
    var execKeysBytes by remember { mutableStateOf(0L) }
    // 卸载 AP：破坏性操作，只在用户二次确认后执行（见 ApdClient.undeployApd 的 KDoc）
    var showUndeployConfirm by remember { mutableStateOf(false) }
    var undeploying by remember { mutableStateOf(false) }
    var undeployResult by remember { mutableStateOf<String?>(null) }
    // 内置组件安装：同一时刻只允许一个（apd root-exec 本就串行，UI 也不该装作能并发）
    var builtinBusy by remember { mutableStateOf<String?>(null) }
    var builtinOutcome by remember { mutableStateOf<BuiltinComponents.Outcome?>(null) }
    var builtinLog by remember { mutableStateOf<String?>(null) }

    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)

    fun reloadBackups() {
        Thread {
            backups = BackupStore.list(context)
            backupMsg = "已加载 ${backups.size} 条备份"
        }.start()
    }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) return@LaunchedEffect
        if (key == null) {
            Thread {
                key = runCatching { store.getOrCreateRootKey() }.getOrNull()
            }.start()
        }
        if (backups.isEmpty()) reloadBackups()
        // AP 状态/版本探测会起进程（apd version），必须离开主线程
        Thread {
            apdStatus = runCatching { ApdClient.status(context) }.getOrNull()
            apdMismatch = runCatching { ApdClient.versionMismatchHint(context) }.getOrNull()
        }.start()
        Thread {
            patchDirBytes = dirSize(java.io.File(context.cacheDir, "patch"))
            execKeysBytes = dirSize(java.io.File(context.filesDir, "exec-keys"))
        }.start()
    }

    ConfirmDialog(
        show = showRotateConfirm,
        title = "重新生成 Root 密钥",
        message = "重新生成后，已修补的镜像内嵌的是旧密钥，必须重新修补并刷入，否则提权会失败。确定继续？",
        confirmText = "重新生成",
        onConfirm = {
            showRotateConfirm = false
            // rotate() 会真的写 Keystore（生成新密钥 + 可能迁移旧格式），绝不能留在主线程做
            Thread {
                val rotated = runCatching { store.rotate() }.onFailure {
                    AppLog.error("Settings", "轮换密钥失败", it)
                }.getOrNull()
                key = rotated
                AppLog.warn("Settings", "已轮换 Root 密钥：旧密钥修补的内核必须重新修补并刷入")
            }.start()
        },
        onDismiss = { showRotateConfirm = false },
    )
    val pendingDelete = showDeleteBackup
    ConfirmDialog(
        show = pendingDelete != null,
        title = "删除原镜像备份",
        message = pendingDelete?.let { "将删除 sha1=${it.sha1.take(12)}…（${Capabilities.formatBytes(it.size)}）。" },
        confirmText = "删除",
        onConfirm = {
            val target = pendingDelete
            showDeleteBackup = null
            if (target != null) {
                Thread {
                    backupMsg = if (BackupStore.delete(context, target)) {
                        "已删除备份 ${target.sha1.take(8)}"
                    } else {
                        "删除失败"
                    }
                    backups = BackupStore.list(context)
                }.start()
            }
        },
        onDismiss = { showDeleteBackup = null },
    )

    // 卸载 AP 的二次确认。文案必须把不可逆后果写全：apd undeploy() 会删掉内核密钥，
    // 之后旧修补镜像再也提不了权，唯一恢复途径是重新修补并刷入。
    ConfirmDialog(
        show = showUndeployConfirm,
        title = "卸载 AP",
        message = "将删除 /data/adb/apd、bin/su、工作目录与 Root 密钥（/data/adb/sproot/key）。" +
            "密钥删除后，已修补的 boot 镜像将永久无法提权，必须重新修补并刷入才能恢复。" +
            "已安装模块的数据会保留（--keep-modules）。确定卸载？",
        confirmText = "卸载",
        onConfirm = {
            showUndeployConfirm = false
            if (undeploying) return@ConfirmDialog
            undeploying = true
            undeployResult = "卸载中…"
            Thread {
                val k = runCatching { store.getOrCreateRootKey() }.getOrNull()
                if (k == null) {
                    undeployResult = "失败：Root 密钥不可用"
                    undeploying = false
                    return@Thread
                }
                val r = ApdClient.undeployApd(context, k, keepModules = true)
                undeployResult = buildString {
                    append("exit=").append(r.exitCode).append("（").append(r.describe()).append("）")
                    if (r.stdout.isNotBlank()) append("\n").append(r.stdout.trim())
                    if (r.stderr.isNotBlank()) append("\nstderr: ").append(r.stderr.trim())
                }
                // 部署链已拆，AP 状态需要重探（可能已变成「仅内置引导器」）
                apdStatus = runCatching { ApdClient.status(context) }.getOrNull()
                apdMismatch = runCatching { ApdClient.versionMismatchHint(context) }.getOrNull()
                if (r.ok) {
                    AppLog.warn("Settings", "已卸载 AP（undeploy --keep-modules）：内核密钥已删除，旧修补镜像失效")
                } else {
                    AppLog.error("Settings", "卸载 AP 失败：exit=${r.exitCode}")
                }
                undeploying = false
            }.start()
        },
        onDismiss = { showUndeployConfirm = false },
    )

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = "设置",
                expandable = !shouldShowSplitPane(),
                titleAlpha = LocalRailTitleAlpha.current,
                centerObstructionStart = LocalRailCenterObstructionStart.current(),
                contentModifier = Modifier.miuixPageTopBarInsets(),
                defaultWindowInsetsPadding = false,
                backdrop = backdrop,
                progressiveBlur = true,
                scrollBehavior = scrollBehavior,
            )
        },
        popupHost = { },
        contentWindowInsets = miuixPageHorizontalInsets(),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .focusRestorer()
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(horizontal = 12.dp),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                item {
                    // 外观：与 KSU 一致，设置页只留一行入口，具体配色/模糊/缩放都在「主题」二级页
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = "主题",
                            summary = "选择界面风格、强调色与模糊效果",
                            onClick = onOpenColorPalette,
                        )
                    }

                    // Root 密钥
                    if (SecretStore.migratedFromLegacy) {
                        WarningCard(
                            message = "检测到旧格式密钥，已重新生成（47 字符）；若你已修补过镜像，请重新修补并刷入",
                            level = WarningLevel.Notice,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = if (showKey) "Root 密钥（点击隐藏）" else "Root 密钥（点击显示）",
                            summary = when {
                                key == null -> "不可用（请在下方重新生成）"
                                showKey -> key!!
                                else -> maskSecret(key!!)
                            },
                            onClick = { showKey = !showKey },
                        )
                        ArrowPreference(
                            title = "复制密钥",
                            summary = "47 字符 [A-Za-z0-9]，前 16 位即 /data 隐藏目录前缀",
                            enabled = key != null,
                            onClick = { key?.let { context.copyToClipboard("Root 密钥", it) } },
                        )
                        ArrowPreference(
                            title = "重新生成密钥",
                            summary = "已刷入的旧内核将无法提权，必须重新「修补 → 刷入」",
                            onClick = { showRotateConfirm = true },
                        )
                    }

                    // 日志
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = "复制全部日志",
                            summary = "共 ${AppLog.entries.value.size} 条（上限 4000，滚动淘汰）",
                            onClick = { context.copyToClipboard("全部日志", AppLog.dumpText()) },
                        )
                        ArrowPreference(
                            title = "清空内存日志",
                            summary = AppLog.currentLogFile()?.absolutePath ?: "磁盘日志未初始化",
                            onClick = { AppLog.clearMemory() },
                        )
                    }

                    // 原镜像备份
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = "刷新备份列表",
                            summary = backupMsg ?: "每次修补前自动备份 boot.img；可还原到 Downloads/SPRoot/",
                            onClick = { reloadBackups() },
                        )
                        if (backups.isEmpty()) {
                            BasicComponent(
                                title = "暂无备份",
                                summary = "第一次修补时会自动创建",
                            )
                        }
                        backups.take(10).forEach { backup ->
                            ArrowPreference(
                                title = backup.sha1.take(16),
                                summary = "${backup.sourceName} · ${Capabilities.formatBytes(backup.size)} · " +
                                    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                                        .format(java.util.Date(backup.createdAt)),
                                endActions = {
                                    TextButton(
                                        text = "删除",
                                        onClick = { showDeleteBackup = backup },
                                        minWidth = 0.dp,
                                        minHeight = 30.dp,
                                        insideMargin = androidx.compose.foundation.layout.PaddingValues(
                                            horizontal = 10.dp,
                                            vertical = 3.dp,
                                        ),
                                        textStyle = TextStyle(fontSize = 13.sp),
                                    )
                                },
                                onClick = {
                                    Thread {
                                        val result = runCatching { BackupStore.restoreToDownloads(context, backup) }
                                        backupMsg = result.fold(
                                            onSuccess = { "已还原到 ${it.displayPath}" },
                                            onFailure = { "还原失败：${it.javaClass.simpleName}: ${it.message}" },
                                        )
                                    }.start()
                                },
                            )
                        }
                    }

                    // AP 部署（特权链）
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = if (deploying) "部署中…" else "部署 / 更新 AP",
                            summary = deployResult
                                ?: apdMismatch
                                ?: apdStatus?.detail
                                ?: "修补链不需要 root；部署/模块/授权全部经 AP（root-exec 唯一入口）",
                            enabled = !deploying,
                            onClick = {
                                if (deploying) return@ArrowPreference
                                deploying = true
                                deployResult = "部署中…"
                                Thread {
                                    val k = runCatching { store.getOrCreateRootKey() }.getOrNull()
                                    if (k == null) {
                                        deployResult = "失败：Root 密钥不可用"
                                        deploying = false
                                        return@Thread
                                    }
                                    val nativeLib = context.applicationInfo.nativeLibraryDir
                                    // 部署链固定：libapd.so root-exec -- libapd.so deploy --source <nativeLib>
                                    val r = ApdClient.deployApd(context, k, nativeLib)
                                    deployResult = buildString {
                                        append("exit=").append(r.exitCode).append("（").append(r.describe()).append("）")
                                        if (r.stdout.isNotBlank()) append("\n").append(r.stdout.trim())
                                        if (r.stderr.isNotBlank()) append("\nstderr: ").append(r.stderr.trim())
                                    }
                                    deploying = false
                                }.start()
                            },
                        )
                        ArrowPreference(
                            title = if (selfTestRunning) "自检中…" else "重跑 AP 自检",
                            summary = selfTest?.let { "AP 自检：${it.stageLabel} · exit=${it.exitCode}；" }
                                ?: "退出码 125 = 尚未部署 AP 守护（正常初始态）；126/127 = 需重新部署；124 = 超时",
                            enabled = !selfTestRunning,
                            onClick = {
                                if (selfTestRunning) return@ArrowPreference
                                selfTestRunning = true
                                Thread {
                                    selfTest = ApdSelfTest.run(context)
                                    selfTestRunning = false
                                }.start()
                            },
                        )
                        deployResult?.contains('\n')?.let { multiLine ->
                            if (multiLine) {
                                BasicComponent(
                                    title = "最近一次部署输出",
                                    bottomAction = {
                                        Card(modifier = Modifier.fillMaxWidth()) {
                                            Text(
                                                text = deployResult ?: "",
                                                fontSize = 12.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = colorScheme.onSurface,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(160.dp)
                                                    .verticalScroll(rememberScrollState())
                                                    .padding(12.dp),
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }

                    // 内置组件（ARCHIVE-2026-11-10 §6 的 B 步）
                    //
                    // assets 里是官方 release 原样 zip（A 步入仓，check_builtin_assets.py 守 sha256），
                    // 这里做的是「取出来 → 校验 → apd module install → 按需注入」：
                    //   · NeoZygisk：装完即可，无额外配置；
                    //   · Mountify：装完必须把 /data/adb/mountify/config.sh 的
                    //     MOUNT_DEVICE_NAME 改成 "APatch" 并回读确认，否则 Zygisk 助手认不出
                    //     SPRoot 的挂载点（细节见 core/BuiltinComponents.kt 的 KDoc）。
                    //
                    // 一切经 ApdClient.rootExec + busybox，argv 数组、不经 sh -c（项目铁律）。
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        BasicComponent(
                            title = "内置组件",
                            summary = builtinOutcome?.let { outcome ->
                                (if (outcome.ok) "已安装" else "失败") + "：" + outcome.message
                            } ?: builtinBusy?.let { id ->
                                "安装中：" + (BuiltinComponents.byId(id)?.name ?: id)
                            } ?: "随 APK 分发的官方 release；安装走 apd，装完按需注入 Mountify 配置",
                        )
                        BuiltinComponents.COMPONENTS.forEach { component ->
                            ArrowPreference(
                                title = "${component.name} ${component.version}",
                                summary = when {
                                    builtinBusy == component.id -> "安装中…（apd module install 最长 300s）"
                                    else -> "${component.license} · ${Capabilities.formatBytes(component.size)}" +
                                        " · 模块 id=${component.moduleId}"
                                },
                                enabled = builtinBusy == null && !deploying,
                                onClick = {
                                    if (builtinBusy != null) return@ArrowPreference
                                    builtinBusy = component.id
                                    builtinOutcome = null
                                    builtinLog = "准备中…"
                                    Thread {
                                        val k = runCatching { store.getOrCreateRootKey() }.getOrNull()
                                        val outcome = if (k == null) {
                                            BuiltinComponents.Outcome(
                                                ok = false,
                                                component = component,
                                                message = "Root 密钥不可用：请到「设置 → Root 密钥」重新生成",
                                                steps = listOf("未开始：缺少 Root 密钥"),
                                            )
                                        } else {
                                            runCatching {
                                                BuiltinComponents.install(context, k, component)
                                            }.getOrElse { e ->
                                                AppLog.error("Settings", "安装内置组件 ${component.id} 异常", e)
                                                BuiltinComponents.Outcome(
                                                    ok = false,
                                                    component = component,
                                                    message = "安装异常：${e.javaClass.simpleName}: ${e.message}",
                                                    steps = listOf("未完成：发生异常"),
                                                )
                                            }
                                        }
                                        builtinOutcome = outcome
                                        builtinLog = buildString {
                                            append(if (outcome.ok) "成功" else "失败")
                                            append("：").append(outcome.message)
                                            outcome.steps.forEach { append('\n').append("· ").append(it) }
                                        }
                                        builtinBusy = null
                                    }.start()
                                },
                            )
                        }
                        builtinLog?.let { log ->
                            BasicComponent(
                                title = "最近一次安装",
                                bottomAction = {
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Text(
                                            text = log,
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = colorScheme.onSurface,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(160.dp)
                                                .verticalScroll(rememberScrollState())
                                                .padding(12.dp),
                                        )
                                    }
                                },
                            )
                        }
                        builtinOutcome?.let { outcome ->
                            if (!outcome.ok) {
                                WarningCard(
                                    message = outcome.message,
                                    level = WarningLevel.Notice,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }

                    // Zygisk 组件（只读展示 apd 自检的 zygisk check）
                    //
                    // 数据源是 `apd selftest --json` 的 zygisk 检查项
                    // （apd/src/selftest.rs:725-747），不是另起一套探测：apd 已经查了
                    //   · 有没有 zygiskd 进程（NeoZygisk / OnyxZygisk 都用这个进程名）；
                    //   · /data/adb/modules/*zygisk*/module.prop 的 version=；
                    //   · /data/adb/ap/package_config 的存在性与权限位（0644 = 非 root 助手可读、仅 root 可写）。
                    //
                    // ⚠️ 纪律（ARCHIVE-2026-11-10 §8「不假装能用」）：本卡**只展示 apd 报的事实**，
                    // 不放任何开关 —— 装/卸由上面「内置组件」卡与模块页负责，这里再画一个开关
                    // 就是同一件事两处入口，且会和模块页的真实启停状态打架。
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        val zygiskCheck = selfTest?.check("zygisk")
                        if (zygiskCheck == null) {
                            BasicComponent(
                                title = "Zygisk 组件",
                                summary = selfTest?.let {
                                    "本次自检未提供 zygisk 检查项（apd 版本较旧）"
                                } ?: "尚未运行 AP 自检；点上方「重跑 AP 自检」后再看这里",
                            )
                        } else {
                            val kv = remember(zygiskCheck) { parseKeyValueDetail(zygiskCheck.detail) }
                            val running = kv["running"] == "true"
                            val pending = zygiskCheck.status == "pending"
                            val unreadable = kv["readable"] == "false"
                            // pending（stage=undeployed）是正常初始态：既不是通过也不是失败，必须中性色。
                            val bad = !zygiskCheck.ok && !pending
                            BasicComponent(
                                title = "Zygisk 组件",
                                titleColor = if (bad) {
                                    BasicComponentDefaults.titleColor(colorScheme.error)
                                } else {
                                    BasicComponentDefaults.titleColor()
                                },
                                summary = when {
                                    pending -> "待部署：先刷入修补后的镜像并部署 AP，之后这里才有意义"
                                    zygiskCheck.ok -> "运行中 · ${kv["module"] ?: "-"} · ${kv["version"] ?: "-"}"
                                    running && unreadable -> "zygiskd 已运行，但 package_config 权限不对（助手读不到排除列表）"
                                    else -> "未运行：没有检测到 zygiskd 进程或 zygisk 模块"
                                },
                            )
                            ZygiskKeyValueRow("检查结果", "${zygiskCheck.statusLabel}${if (zygiskCheck.critical) "（关键项）" else ""}")
                            // apd 用 `{:?}` 打印 Option<u32> → 有进程时是 `Some(1234)`，没有时是 `None`
                            ZygiskKeyValueRow(
                                label = "zygiskd PID",
                                value = kv["zygiskd_pid"]?.let { raw ->
                                    raw.removePrefix("Some(").removeSuffix(")").takeIf { it != "None" } ?: "-"
                                } ?: "-",
                            )
                            ZygiskKeyValueRow("模块", kv["module"] ?: "-", monospace = true)
                            ZygiskKeyValueRow("版本", kv["version"] ?: "-")
                            ZygiskKeyValueRow(
                                label = "package_config",
                                value = "${kv["package_config"] ?: "-"}（存在=${kv["exists"] ?: "-"} · " +
                                    "权限=${kv["mode"] ?: "-"} · 可读=${kv["readable"] ?: "-"}）",
                                monospace = true,
                            )
                            ZygiskKeyValueRow("APatch 兼容版本", kv["apatch_compat_version"] ?: "-")
                            if (bad) {
                                WarningCard(
                                    message = "Zygisk 助手不可用：到上方「内置组件」安装 NeoZygisk，装完重启再看这里。",
                                    level = WarningLevel.Notice,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }

                    // 引擎自检
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = "运行引擎自检",
                            summary = engineReport
                                ?: "调用 libskrootpatch.so 的 JNI engineVersion()，确认库已进 APK 且 ABI 对齐",
                            onClick = {
                                engineReport = "检查中…"
                                Thread {
                                    val status = PatchEngine.status(context)
                                    val version = runCatching { PatchEngine.version() }.getOrNull()
                                    engineReport = buildString {
                                        append("库路径：").append(status.path).append('\n')
                                        append("存在=").append(status.present)
                                        append("；AArch64=").append(status.aarch64)
                                        append("；已加载=").append(status.loaded).append('\n')
                                        append("engineVersion()=").append(version ?: "<null>").append('\n')
                                        append("结论：").append(status.detail)
                                    }
                                    AppLog.info("Settings", "引擎自检：version=$version loaded=${status.loaded}")
                                }.start()
                            },
                        )
                    }

                    // 工作目录清理
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = "清理工作目录",
                            summary = cleanMsg ?: "cache/patch：${Capabilities.formatBytes(patchDirBytes)}" +
                                " · files/exec-keys：${Capabilities.formatBytes(execKeysBytes)}",
                            onClick = {
                                Thread {
                                    val targets = listOf(
                                        java.io.File(context.cacheDir, "patch"),
                                        java.io.File(context.filesDir, "exec-keys"),
                                    )
                                    var freed = 0L
                                    targets.forEach { dir ->
                                        freed += dirSize(dir)
                                        dir.deleteRecursively()
                                    }
                                    patchDirBytes = dirSize(targets[0])
                                    execKeysBytes = dirSize(targets[1])
                                    cleanMsg = "已清理 ${Capabilities.formatBytes(freed)}（cache/patch + files/exec-keys）"
                                    AppLog.info("Settings", "工作目录清理：释放 ${Capabilities.formatBytes(freed)}")
                                }.start()
                            },
                        )
                    }

                    // 卸载 AP（破坏性；KSU 把「卸载」单独放一张卡并用红字，这里照抄该版式）
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = if (undeploying) "卸载中…" else "卸载 AP",
                            titleColor = BasicComponentDefaults.titleColor(colorScheme.error),
                            summary = undeployResult
                                ?: "删除 /data/adb/apd、bin/su、工作目录与 Root 密钥；模块数据保留。" +
                                "卸载后旧修补镜像永久失效，需重新修补刷入。",
                            enabled = !undeploying && !deploying,
                            onClick = {
                                if (undeploying || deploying) return@ArrowPreference
                                showUndeployConfirm = true
                            },
                        )
                    }

                    // 关于与许可
                    Card(
                        modifier = Modifier
                            .padding(top = 12.dp, bottom = 12.dp)
                            .fillMaxWidth(),
                    ) {
                        ArrowPreference(
                            title = "关于与许可",
                            summary = "版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.BUILD_TYPE}）· " +
                                "引擎 JNI v${PatchEngine.JNI_BINDING_VERSION} · AGPL-3.0",
                            onClick = onOpenAbout,
                        )
                    }

                    Spacer(Modifier.height(bottomInnerPadding))
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 强调色下拉

private fun dirSize(dir: java.io.File): Long =
    if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

// ---------------------------------------------------------------- Zygisk 组件卡

/**
 * 把 apd 自检 detail 里的单行 `key=value` 串拆成 map。
 *
 * apd `selftest.rs:735` 的 zygisk detail 形如
 * `apatch_compat_version=10762 zygiskd_pid=Some(1234) running=true module=- version=- …`。
 *
 * ⚠️ 这里**故意按空白切**而不是写死字段顺序：apd 侧只要在 detail 里加一个键，
 * 顺序就变；按 `key=value` 解析能自动适应。代价是值里不能有空格 ——
 * 当前 9 个值全是路径/数字/布尔，没有空格（module.prop 路径带空格的情况 apd 会
 * 原样塞进来，此时该字段被拆断，UI 退化成显示第一段，可接受）。
 */
private fun parseKeyValueDetail(detail: String): Map<String, String> =
    detail.split(' ').mapNotNull { token ->
        val idx = token.indexOf('=')
        if (idx <= 0) null else token.substring(0, idx) to token.substring(idx + 1)
    }.toMap()

/** Zygisk 卡里的「标签 + 值」两行式，与 AuthPage 的 InfoLine 同构（跨文件 private 不可见，故本地复制） */
@Composable
private fun ZygiskKeyValueRow(label: String, value: String, monospace: Boolean = false) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp)) {
        Text(text = label, fontSize = 12.sp, color = colorScheme.onSurfaceVariantSummary)
        Text(
            text = value,
            fontSize = 13.sp,
            color = colorScheme.onSurface,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
        )
    }
}
