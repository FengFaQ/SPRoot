package com.sproot.manager.ui.pages

import android.os.Build
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproot.manager.BuildConfig
import com.sproot.manager.core.DaemonBootstrap
import com.sproot.manager.core.InstallState
import com.sproot.manager.core.PatchEngine
import com.sproot.manager.ui.component.bottombar.LocalRailCenterObstructionStart
import com.sproot.manager.ui.component.bottombar.LocalRailTitleAlpha
import com.sproot.manager.ui.component.bottombar.miuixPageHorizontalInsets
import com.sproot.manager.ui.component.bottombar.miuixPageTopBarInsets
import com.sproot.manager.ui.components.RebootMenuButton
import com.sproot.manager.ui.components.StatusTag
import com.sproot.manager.ui.components.WarningCard
import com.sproot.manager.ui.components.WarningLevel
import com.sproot.manager.ui.theme.LocalEnableBlur
import com.sproot.manager.ui.theme.isInDarkTheme
import com.sproot.manager.ui.util.overScrollTopAppBar
import com.sproot.manager.ui.util.rememberBlurBackdrop
import com.sproot.manager.ui.util.shouldShowSplitPane
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.BookCourseSchedule
import top.yukonga.miuix.kmp.icon.symbol.Error1
import top.yukonga.miuix.kmp.icon.symbol.Filter
import top.yukonga.miuix.kmp.icon.symbol.FingerprintFacePassword
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.PhoneBackupRestore
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.icon.symbol.Processor
import top.yukonga.miuix.kmp.icon.symbol.Security2
import top.yukonga.miuix.kmp.icon.symbol.Tags
import top.yukonga.miuix.kmp.icon.symbol.Update
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.isDynamicColor
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun HomePager(
    bottomInnerPadding: Dp = 0.dp,
    isCurrentPage: Boolean = true,
    onGoPatch: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)

    var snapshot by remember { mutableStateOf(HomeSnapshot()) }
    var refreshing by remember { mutableStateOf(false) }

    val refresh: () -> Unit = {
        if (!refreshing) {
            refreshing = true
            Thread({
                val loaded = HomeSnapshot.load(appContext)
                snapshot = loaded
                refreshing = false
            }, "home-refresh").start()
        }
    }

    LaunchedEffect(isCurrentPage) {
        if (isCurrentPage) refresh()
    }

    Scaffold(
        topBar = {
            TopBar(
                scrollBehavior = scrollBehavior,
                backdrop = backdrop,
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
                    Column(
                        modifier = Modifier.padding(top = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        StatusCard(snapshot = snapshot, onClick = onGoPatch)
                        InfoCard(snapshot = snapshot, modifier = Modifier.fillMaxWidth())
                        ActionLinks(
                            onGoPatch = onGoPatch,
                            onOpenAbout = onOpenAbout,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(bottomInnerPadding))
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBar(
    scrollBehavior: ScrollBehavior,
    backdrop: LayerBackdrop?,
) {
    GlassTopAppBar(
        expandable = !shouldShowSplitPane(),
        titleAlpha = LocalRailTitleAlpha.current,
        centerObstructionStart = LocalRailCenterObstructionStart.current(),
        contentModifier = Modifier.miuixPageTopBarInsets(),
        defaultWindowInsetsPadding = false,
        backdrop = backdrop,
        progressiveBlur = true,
        title = "SPRoot",
        actions = {
            RebootMenuButton()
        },
        scrollBehavior = scrollBehavior,
    )
}

data class HomeSnapshot(
    val install: InstallState.Snapshot = InstallState.Snapshot(),
    val engine: PatchEngine.EngineStatus? = null,
    val daemon: DaemonBootstrap.Result? = null,
    val selinux: String = "未知",
    val seccomp: Int = -1,
    val loaded: Boolean = false,
) {
    companion object {
        fun load(context: android.content.Context): HomeSnapshot {
            val engine = runCatching { PatchEngine.status(context) }.getOrNull()
            reconcileInstallStatus(context)
            return HomeSnapshot(
                install = InstallState.load(context),
                engine = engine,
                daemon = DaemonBootstrap.load(context),
                selinux = readSelinuxStatus(),
                seccomp = readSeccompStatus(),
                loaded = true,
            )
        }

        @Volatile private var lastProbeAtMs: Long = 0L
        @Volatile private var probeInFlight: Boolean = false

        private fun reconcileInstallStatus(context: android.content.Context) {
            val now = System.currentTimeMillis()
            synchronized(this) {
                if (probeInFlight) return
                if (now - lastProbeAtMs in 0..15_000L) return
                probeInFlight = true
            }
            try {
                val current = InstallState.load(context)
                if (current.status == InstallState.Status.PATCHING || current.status == InstallState.Status.ERROR) return
                val key = runCatching { com.sproot.manager.core.SecretStore.get(context).readRootKey() }.getOrNull() ?: return
                val idResult = runCatching {
                    com.sproot.manager.core.ApdClient.rootExec(
                        context, key, listOf("/system/bin/id", "-u"), timeoutSec = 5,
                    )
                }.getOrNull()
                val rootOk = idResult != null && idResult.ok && idResult.stdout.trim() == "0"
                if (!rootOk) {
                    if (current.status == InstallState.Status.ACTIVE) {
                        InstallState.markUnpatchedDetected(context, "当前内核未开放管理器提权（可能已刷回原厂镜像）")
                    }
                    lastProbeAtMs = now
                    return
                }
                // Root works on the running kernel. If a patched artifact was exported BEFORE this
                // boot, treat as pending-reboot/unflashed rather than active until reboot.
                val bootAtWallMs = now - android.os.SystemClock.elapsedRealtime()
                val exportedBeforeBoot = current.updatedAt <= bootAtWallMs
                if (current.status == InstallState.Status.PATCHED_PENDING_FLASH &&
                    current.updatedAt > 0L && !exportedBeforeBoot
                ) {
                    lastProbeAtMs = now
                    return
                }
                val probe = runCatching {
                    com.sproot.manager.core.ApdSelfTest.run(context, timeoutSec = 8)
                }.getOrNull()
                val stage = probe?.stage ?: "unknown"
                InstallState.markActiveDetected(
                    context,
                    if (stage == "daemon_ready") "内核补丁与 AP 守护已就绪（stage=$stage）"
                    else "内核补丁已生效（管理器 root-exec uid=0；AP 自检=$stage）",
                )
                lastProbeAtMs = System.currentTimeMillis()
            } finally {
                synchronized(this) { probeInFlight = false }
            }
        }

        private fun readSelinuxStatus(): String = runCatching {
            val files = java.io.File("/sys/fs/selinux/files")
            val enforce = java.io.File("/sys/fs/selinux/enforce")
            when {
                !files.exists() -> "被禁用"
                !enforce.canRead() -> "未知"
                enforce.readText().trim() == "1" -> "强制执行"
                else -> "宽容模式"
            }
        }.getOrDefault("未知")

        private fun readSeccompStatus(): Int = runCatching {
            java.io.File("/proc/self/status").readLines()
                .firstOrNull { it.startsWith("Seccomp:") }
                ?.substringAfter(':')
                ?.trim()
                ?.toIntOrNull()
                ?: -1
        }.getOrDefault(-1)
    }
}

@Composable
private fun StatusCard(snapshot: HomeSnapshot, onClick: () -> Unit) {
    val status = snapshot.install.status
    when {
        status == InstallState.Status.ACTIVE -> ActivatedStatusCard(snapshot = snapshot, onClick = onClick)

        else -> InactiveStatusCard(snapshot = snapshot, onClick = onClick)
    }
}

@Composable
private fun InactiveStatusCard(snapshot: HomeSnapshot, onClick: () -> Unit) {
    val status = snapshot.install.status
    val isError = status == InstallState.Status.ERROR || status == InstallState.Status.EXPORT_FAILED
    val engineVersion = snapshot.engine?.version ?: "未加载"
    val title = when (status) {
        InstallState.Status.UNPATCHED -> "未修补"
        else -> status.label
    }
    val icon = if (isError) MiuixIcons.Symbol.Error1 else MiuixIcons.Symbol.Update
    val iconTint = if (isError) colorScheme.error else colorScheme.primary
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(
            color = if (isDynamicColor && isError) colorScheme.errorContainer else colorScheme.surfaceContainer,
            contentColor = if (isDynamicColor && isError) colorScheme.onErrorContainer else colorScheme.onSurfaceContainer,
        ),
        onClick = onClick,
        showIndication = true,
        pressFeedbackType = PressFeedbackType.Tilt,
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(132.dp)) {
            Box(
                modifier = Modifier.fillMaxSize().offset(27.dp, 31.dp),
                contentAlignment = Alignment.BottomEnd,
            ) {
                Icon(
                    modifier = Modifier.size(110.dp),
                    imageVector = icon.toImageVector(weight = SymbolWeights.Medium),
                    tint = iconTint.copy(alpha = 0.24f),
                    contentDescription = null,
                )
            }
            Box(
                modifier = Modifier.fillMaxSize().padding(16.dp, 14.dp),
                contentAlignment = Alignment.TopStart,
            ) {
                Column {
                    Text(text = title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = "版本：管理器 ${BuildConfig.VERSION_NAME} · 引擎 $engineVersion",
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = snapshot.install.note ?: status.hint,
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActivatedStatusCard(snapshot: HomeSnapshot, onClick: () -> Unit) {
    val engineVersion = snapshot.engine?.version ?: "未加载"
    val workingText = "工作中"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.defaultColors(
                color = when {
                    isDynamicColor -> colorScheme.secondaryContainerVariant
                    isInDarkTheme() -> Color(0xFF1A3825)
                    else -> Color(0xFFDFFAE4)
                },
                contentColor = if (isDynamicColor) {
                    colorScheme.onSecondaryContainerVariant
                } else {
                    colorScheme.onSurfaceContainer
                },
            ),
            onClick = onClick,
            showIndication = true,
            pressFeedbackType = PressFeedbackType.Tilt,
        ) {
            Box {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .offset(27.dp, 31.dp),
                    contentAlignment = Alignment.BottomEnd,
                ) {
                    Icon(
                        modifier = Modifier.size(110.dp),
                        imageVector = MiuixIcons.Symbol.Ok.toImageVector(weight = SymbolWeights.Medium),
                        contentDescription = null,
                        tint = if (isDynamicColor) {
                            colorScheme.primary.copy(alpha = 0.8f)
                        } else {
                            Color(0xFF36D167)
                        },
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp, 14.dp),
                    contentAlignment = Alignment.TopStart,
                ) {
                    Column {
                        Text(
                            text = workingText,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(1.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "版本：引擎 $engineVersion · JNI ABI v${PatchEngine.JNI_BINDING_VERSION}",
                                modifier = Modifier.weight(1f, fill = false),
                                fontSize = 15.sp,
                            )
                            if (snapshot.install.kernelEqualLength == false) {
                                Spacer(Modifier.size(8.dp))
                                StatusTag(
                                    label = "长度变化",
                                    contentColor = if (isDynamicColor) {
                                        colorScheme.onTertiaryContainer
                                    } else if (isInDarkTheme()) {
                                        Color(0xFFB8E8C5)
                                    } else {
                                        Color(0xFF164A29)
                                    },
                                    backgroundColor = if (isDynamicColor) {
                                        colorScheme.tertiaryContainer
                                    } else if (isInDarkTheme()) {
                                        Color(0xFF315D3E)
                                    } else {
                                        Color(0xFFB8E8C5)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoCard(snapshot: HomeSnapshot, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                InfoText(
                    icon = MiuixIcons.Symbol.Tags.toImageVector(weight = SymbolWeights.Medium),
                    title = "管理器版本",
                    content = "${BuildConfig.VERSION_NAME}（${BuildConfig.BUILD_TYPE}）",
                )
                InfoText(
                    icon = MiuixIcons.Symbol.Processor.toImageVector(weight = SymbolWeights.Medium),
                    title = "内核",
                    content = System.getProperty("os.version") ?: "未知",
                )
                InfoText(
                    icon = MiuixIcons.Symbol.PhoneBackupRestore.toImageVector(weight = SymbolWeights.Medium),
                    title = "设备型号",
                    content = "${Build.MANUFACTURER} ${Build.MODEL}",
                )
                InfoText(
                    icon = MiuixIcons.Symbol.FingerprintFacePassword.toImageVector(weight = SymbolWeights.Regular),
                    title = "系统指纹",
                    content = Build.FINGERPRINT,
                    bottomPadding = 0.dp,
                )
            }
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                InfoText(
                    icon = MiuixIcons.Symbol.Security2.toImageVector(weight = SymbolWeights.Medium),
                    title = "SELinux 状态",
                    content = snapshot.selinux,
                )
                InfoText(
                    icon = MiuixIcons.Symbol.Filter.toImageVector(weight = SymbolWeights.Medium),
                    title = "Seccomp 状态",
                    content = when (snapshot.seccomp) {
                        -1 -> "内核未开启"
                        0 -> "未启用"
                        1 -> "严格模式"
                        2 -> "过滤模式"
                        else -> "未知"
                    },
                    bottomPadding = 0.dp,
                )
            }
        }
    }
}

@Composable
private fun InfoText(
    icon: ImageVector,
    title: String,
    content: String,
    bottomPadding: Dp = 24.dp,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = bottomPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            modifier = Modifier
                .padding(end = 12.dp)
                .size(24.dp),
            tint = colorScheme.onSurface,
        )
        Column {
            Text(
                text = title,
                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            Text(
                text = content,
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun ActionLinks(
    onGoPatch: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier) {
        ArrowPreference(
            title = "修补内核",
            summary = "选择 boot / init_boot 镜像，生成可刷入产物",
            startAction = {
                Icon(
                    imageVector = MiuixIcons.Symbol.Play.toImageVector(weight = SymbolWeights.Medium),
                    contentDescription = null,
                    modifier = Modifier.padding(end = 6.dp),
                    tint = colorScheme.onBackground,
                )
            },
            onClick = onGoPatch,
        )
        ArrowPreference(
            title = "了解 SPRoot",
            summary = "查看项目说明、工作原理与安全边界",
            startAction = {
                Icon(
                    imageVector = MiuixIcons.Symbol.BookCourseSchedule.toImageVector(weight = SymbolWeights.Medium),
                    contentDescription = null,
                    modifier = Modifier.padding(end = 6.dp),
                    tint = colorScheme.onBackground,
                )
            },
            onClick = onOpenAbout,
        )
    }
}
