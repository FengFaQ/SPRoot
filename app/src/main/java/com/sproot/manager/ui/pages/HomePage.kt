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

/**
 * 主页 —— 版式逐层照抄 KernelSU `ui/screen/home/HomeMiuix.kt`：
 *
 * ```
 * Scaffold(GlassTopAppBar)                    ← 玻璃顶栏（progressiveBlur + rail 局部量）
 *  └─ LazyColumn(12dp 横向边距, 12dp 卡片间距, overscroll = null)
 *      ├─ WarningCard ×N                       ← 引擎/密钥/守护/失败态
 *      ├─ StatusCard                           ← 已激活绿卡 / 未修补·待刷入·失败大横幅
 *      ├─ InfoCard   管理器版本大横幅 + 设备信息卡 + 安全状态卡
 *      └─ ActionLinks                          ← 修补内核 / 关于 SPRoot
 * ```
 *
 * 相对 KernelSU 的映射：
 *  - `ksuVersion != null` → [InstallState.Status.ACTIVE]（只有真的在跑修补后内核才算"已运行"）
 *  - `isSafeMode` / `isLateLoadMode` → SPRoot 没有内核侧安全模式，省略
 *  - `lkmMode` → SPRoot 只有 GKI 动态修补，恒为 "GKI"
 *  - `SupportLinks`（Patreon / KernelSU 官网）→ SPRoot 无外链需求，换成本地动作
 */
@Composable
fun HomePager(
    bottomInnerPadding: Dp = 0.dp,
    isCurrentPage: Boolean = true,
    onGoPatch: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
) {
    val context = LocalContext.current
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)

    var snapshot by remember { mutableStateOf(HomeSnapshot()) }
    var refreshing by remember { mutableStateOf(false) }

    val refresh: () -> Unit = {
        if (!refreshing) {
            refreshing = true
            Thread({
                val loaded = HomeSnapshot.load(context)
                snapshot = loaded
                refreshing = false
            }, "home-refresh").start()
        }
    }

    // 进入本页（首次 / 切回）时刷新：修补/刷入/守护状态都可能在别的页改变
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
                        HomeWarnings(snapshot = snapshot)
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

/**
 * 顶栏 —— 与 KSU 一致：`GlassTopAppBar` + `progressiveBlur` + rail 的标题透明度/让位起点。
 *
 * 右侧动作与 KSU 一样**只有**一个「重启」玻璃按钮（`RebootListPopupMiuix()` 对应物
 * [RebootMenuButton]）。不额外塞更多菜单：进入本页时 [LaunchedEffect] 已自动刷新，
 * 修补入口在状态卡与页内 `ActionLinks` 里，保持 KSU 的顶栏外观。
 */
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

/** 主页快照：一次性在后台线程采集，避免主线程碰 Keystore / dlopen / ELF 探测。 */
data class HomeSnapshot(
    val install: InstallState.Snapshot = InstallState.Snapshot(),
    val engine: PatchEngine.EngineStatus? = null,
    val daemon: DaemonBootstrap.Result? = null,
    /** SELinux 状态（"强制执行" / "宽容模式" / "被禁用" / "未知"），进界面时随快照一并采集。 */
    val selinux: String = "未知",
    /** `/proc/self/status` 的 Seccomp 值：-1 读不到，0 未启用，1 严格，2 过滤。 */
    val seccomp: Int = -1,
    val loaded: Boolean = false,
) {
    companion object {
        fun load(context: android.content.Context): HomeSnapshot {
            val engine = runCatching { PatchEngine.status(context) }.getOrNull()
            return HomeSnapshot(
                install = InstallState.load(context),
                engine = engine,
                daemon = DaemonBootstrap.load(context),
                selinux = readSelinuxStatus(),
                seccomp = readSeccompStatus(),
                loaded = true,
            )
        }

        /**
         * 尽力读取 SELinux 状态：`/sys/fs/selinux/{files,enforce}` 在多数设备上对普通 App 可读；
         * 读不到就是「未知」，绝不冒充「强制」（不申请任何权限、也不起子进程）。
         */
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

        /** 与 KSU `SystemInfo.seccompStatus` 同义的只读探测：解析 `/proc/self/status`。 */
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

/** 提示区：照 KSU 把「要用户注意的」放在状态卡上方，正常初始态用 Notice 而不是红。 */
@Composable
private fun HomeWarnings(snapshot: HomeSnapshot) {
    if (!snapshot.loaded) return
    // ① 引擎缺失/未加载（阻断修补）
    val engine = snapshot.engine
    if (engine == null || !engine.loaded) {
        WarningCard(
            message = "修补引擎未就绪：" + (engine?.detail ?: "无法读取引擎状态"),
            level = WarningLevel.Error,
        )
    }
    // ② 上次修补失败（错误常驻提示，详情在修补页）
    if (snapshot.install.status == InstallState.Status.ERROR) {
        WarningCard(
            message = "上次修补失败：" + (snapshot.install.note ?: "详情见修补页"),
            level = WarningLevel.Error,
        )
    }
    // ⑤ AP 守护自启动失败（失败必须可见，不静默）
    val daemon = snapshot.daemon
    if (daemon != null && daemon.state == DaemonBootstrap.State.FAILED) {
        WarningCard(
            message = "AP 守护自启动失败：" + daemon.message,
            level = WarningLevel.Error,
        )
    }
}

/**
 * 状态卡 —— 三分支与 KSU 同构：
 *  1. 已激活：彩色大卡 + 左上 22sp 状态 + 左下模式标签 + 右下 110dp 半透明大图标；
 *  2. 失败：红卡 + [BasicComponent]（错误图标 + 原因）；
 *  3. 未修补/待刷入/失败：恢复 132dp 大横幅（22sp 状态 + 管理器/引擎版本 + GKI 标签 + 110dp 图标）。
 */
@Composable
private fun StatusCard(snapshot: HomeSnapshot, onClick: () -> Unit) {
    val status = snapshot.install.status
    // 已安装 = 仅 ACTIVE：设备真的在运行修补后的内核。授权成功绝不等于安装成功。
    when {
        status == InstallState.Status.ACTIVE -> ActivatedStatusCard(snapshot = snapshot, onClick = onClick)

        else -> InactiveStatusCard(snapshot = snapshot, onClick = onClick)
    }
}

/** 未修补 / 待刷入 / 失败态：与工作中绿卡同尺寸的大横幅（132dp、22sp 标题、110dp 图标）。 */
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
                modifier = Modifier.fillMaxSize().padding(16.dp, 10.dp),
                contentAlignment = Alignment.BottomStart,
            ) {
                Text(text = "GKI", fontSize = 16.sp, fontWeight = FontWeight.Medium)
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

/** 已激活态：KSU 的绿色大卡版式（暗色 0xFF1A3825 / 亮色 0xFFDFFAE4 / 动态色走 secondaryContainerVariant）。 */
@Composable
private fun ActivatedStatusCard(snapshot: HomeSnapshot, onClick: () -> Unit) {
    val engineVersion = snapshot.engine?.version ?: "未加载"
    // 文案照抄 KSU 中文资源 R.string.home_working。
    val workingText = "工作中"
    // SPRoot 只有 GKI 动态修补一种工作模式
    val workingMode = "GKI"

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
                // 右下 110dp 半透明大图标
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
                // 左下模式标签
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp, 10.dp),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    Text(
                        text = workingMode,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                // 左上状态 + 版本行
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

/**
 * 信息卡 —— 与 KSU 完全同构的两张 [Card]，每行「图标 + 标题 + 值」。
 * 字段按 SPRoot 真实能力替换：内核 / 设备 / 指纹 / SELinux / Seccomp 无对应时用真实替代项。
 */
@Composable
private fun InfoCard(snapshot: HomeSnapshot, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 管理器版本大横幅：独立全宽卡片，修复此前只剩小号 InfoText、视觉上“消失”的问题。
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Tags.toImageVector(weight = SymbolWeights.Medium),
                    contentDescription = "管理器版本",
                    modifier = Modifier.padding(end = 16.dp).size(36.dp),
                    tint = colorScheme.primary,
                )
                Column {
                    Text(
                        text = "管理器版本",
                        fontSize = 15.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                    )
                    Text(
                        text = "${BuildConfig.VERSION_NAME}（${BuildConfig.BUILD_TYPE}）",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface,
                    )
                }
            }
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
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

/** 单行信息：图标 + 标题 + 值（两行式），与 KSU `InfoText` 逐字一致。 */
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

/**
 * 动作卡 —— 对应 KSU `SupportLinks` 的位置与形状（一张卡内两个 [ArrowPreference]），
 * 但指向 SPRoot 本地页面而不是外链（本项目不申请 INTERNET 权限）。
 */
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
