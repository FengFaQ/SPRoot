package com.sproot.manager.ui.pages

import android.annotation.SuppressLint
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproot.manager.ui.component.bottombar.BottomBarDestination
import com.sproot.manager.ui.component.bottombar.miuixPageHorizontalInsets
import com.sproot.manager.ui.component.bottombar.useNavigationRail
import com.sproot.manager.ui.component.miuix.ScaleDialog
import com.sproot.manager.ui.theme.AppSettings
import com.sproot.manager.ui.theme.ColorMode
import com.sproot.manager.ui.theme.ColorSpec
import com.sproot.manager.ui.theme.LocalColorMode
import com.sproot.manager.ui.theme.LocalEnableBlur
import com.sproot.manager.ui.theme.PaletteStyle
import com.sproot.manager.ui.theme.ThemePrefs
import com.sproot.manager.ui.theme.isInDarkTheme
import com.sproot.manager.ui.theme.keyColorOptions
import com.sproot.manager.ui.util.LocalPageBackdrop
import com.sproot.manager.ui.util.overScrollTopAppBar
import com.sproot.manager.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.SidebarExpand
import top.yukonga.miuix.kmp.icon.symbol.TopNavigation
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.isDynamicColor
import top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import kotlin.math.roundToInt

/** 「默认」+ 15 个强调色（顺序与 [keyColorOptions] 一致）。 */
private val keyColorLabels: List<String> = listOf(
    "红", "玫红", "紫", "深紫", "靛蓝", "蓝", "青", "蓝绿", "绿",
    "黄", "琥珀", "橙", "棕", "蓝灰", "樱粉",
)

/**
 * 主题二级页 —— 版式照抄 KernelSU `ui/screen/colorpalette/ColorPaletteScreenMiuix.kt`：
 * 顶部手机预览卡 → 亮暗三态分段 → 调色卡 → 效果卡 → 手势/缩放卡 → 简介行数卡。
 *
 * 相对 KSU 的删减（均为 miuix 版式无关或 SPRoot 无对应能力的部分）：
 *  - 浮动底栏（KSU 浮动底栏靠 `Natives.isFullFeatured()` 门禁，SPRoot 只有 GlassNavigationBar）；
 *  - SPEC_2026 色彩规范（miuix 的 `ThemeColorSpec` 只有 2021/2025，`Cmf` 风格退到 Spec2021）；
 *  - 预测式返回 / 侧滑返回 / 翻页手势（SPRoot 无 Navigation3 与手势路由）；
 *  - 导航角标开关（SPRoot 的角标恒为 0，开关无意义）。
 */
@Composable
fun ColorPalettePager(
    appSettings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    moduleDescriptionMaxLines: Int,
    onModuleDescriptionMaxLinesChange: (Int) -> Unit,
    pageScale: Float,
    onPageScaleChange: (Float) -> Unit,
    onBack: () -> Unit = {},
) {
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val tabBackdrop = backdrop ?: rememberLayerBackdrop()
    val pageBackdrop = LocalPageBackdrop.current
    val monet = appSettings.colorMode.isMonet

    /** 「启用 Monet」开关：关掉时把 3/4/5 折回 0/1/2，打开时反之（与 KSU `ThemeController` 的换算一致）。 */
    fun setMonet(enabled: Boolean) {
        val next = when {
            enabled && !monet -> ColorMode.fromValue(appSettings.colorMode.toMonetMode())
            !enabled && monet -> ColorMode.fromValue(appSettings.colorMode.toNonMonetMode())
            else -> return
        }
        onSettingsChange(appSettings.copy(colorMode = next))
    }

    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = "主题",
                expandable = !useNavigationRail(),
                backdrop = backdrop,
                progressiveBlur = true,
                navigationIcon = {
                    GlassIconButton(onClick = onBack) {
                        val layoutDirection = LocalLayoutDirection.current
                        Icon(
                            modifier = Modifier.size(28.dp).graphicsLayer {
                                if (layoutDirection == LayoutDirection.Rtl) scaleX = -1f
                            },
                            imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                            contentDescription = null,
                            tint = colorScheme.onBackground,
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        popupHost = { },
        contentWindowInsets = miuixPageHorizontalInsets(),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(horizontal = 12.dp),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                item {
                    Spacer(Modifier.height(32.dp))
                    ThemePreviewCard(enableBlur = appSettings.enableBlur)
                    Spacer(Modifier.height(72.dp))

                    val themeItems = listOf("跟随系统", "浅色", "深色")
                    GlassSegmentedTabRow(
                        backdrop = tabBackdrop,
                        surfaceAlpha = 0f,
                        stroke = null,
                        shadow = null,
                        tabs = themeItems,
                        selectedIndex = (if (appSettings.colorMode.value >= 3) {
                            appSettings.colorMode.value - 3
                        } else {
                            appSettings.colorMode.value
                        }).coerceIn(0, 2),
                        onSelect = { index ->
                            val target = if (monet) index + 3 else index
                            onSettingsChange(appSettings.copy(colorMode = ColorMode.fromValue(target)))
                        },
                    )

                    // 调色
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        SwitchPreference(
                            title = "启用 Monet",
                            summary = "从系统壁纸取色（Android 12 及以上生效）",
                            checked = monet,
                            onCheckedChange = { setMonet(it) },
                        )
                        val colorItems = listOf("默认") + keyColorLabels
                        val colorValues = listOf(0) + keyColorOptions
                        GlassDropdownPreference(
                            backdrop = pageBackdrop,
                            title = "强调色",
                            items = colorItems,
                            selectedIndex = colorValues.indexOf(appSettings.keyColor).takeIf { it >= 0 } ?: 0,
                            onSelectedIndexChange = { index ->
                                onSettingsChange(appSettings.copy(keyColor = colorValues[index]))
                            },
                        )
                        AnimatedVisibility(visible = appSettings.keyColor != 0) {
                            Column {
                                val styles = PaletteStyle.entries
                                GlassDropdownPreference(
                                    backdrop = pageBackdrop,
                                    title = "配色风格",
                                    items = styles.map { it.name },
                                    selectedIndex = styles.indexOfFirst { it.name == appSettings.paletteStyle.name }
                                        .coerceAtLeast(0),
                                    onSelectedIndexChange = { index ->
                                        onSettingsChange(appSettings.copy(paletteStyle = styles[index]))
                                    },
                                )
                                val specs = ColorSpec.entries
                                GlassDropdownPreference(
                                    backdrop = pageBackdrop,
                                    title = "色彩规范",
                                    items = specs.map { it.name },
                                    selectedIndex = specs.indexOfFirst { it.name == appSettings.colorSpec.name }
                                        .coerceAtLeast(0),
                                    onSelectedIndexChange = { index ->
                                        onSettingsChange(appSettings.copy(colorSpec = specs[index]))
                                    },
                                )
                            }
                        }
                    }

                    // 效果
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            SwitchPreference(
                                title = "背景模糊",
                                summary = "为顶栏 / 底栏 / 弹层启用实时模糊",
                                checked = appSettings.enableBlur,
                                onCheckedChange = { onSettingsChange(appSettings.copy(enableBlur = it)) },
                            )
                        }
                    }

                    // 缩放
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        var sliderValue by remember(pageScale) { mutableFloatStateOf(pageScale) }
                        var showScaleDialog by remember { mutableStateOf(false) }
                        ArrowPreference(
                            title = "界面缩放",
                            summary = "仅缩放密度，不改变系统字体大小；点击精确输入 80%–110%",
                            endActions = {
                                Text(
                                    text = "${(sliderValue * 100).toInt()}%",
                                    color = colorScheme.onSurfaceVariantActions,
                                    fontSize = textStyles.body2.fontSize,
                                )
                            },
                            onClick = { showScaleDialog = true },
                            bottomAction = {
                                Slider(
                                    value = sliderValue,
                                    onValueChange = { sliderValue = it },
                                    onValueChangeFinished = { onPageScaleChange(sliderValue) },
                                    valueRange = 0.8f..1.1f,
                                    showKeyPoints = true,
                                    keyPoints = listOf(0.8f, 0.9f, 1f, 1.1f),
                                    magnetThreshold = 0.01f,
                                    hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                                )
                            },
                        )
                        ScaleDialog(
                            show = showScaleDialog,
                            onDismissRequest = { showScaleDialog = false },
                            scaleState = { pageScale },
                            onScaleChange = { onPageScaleChange(it) },
                        )
                    }

                    // 模块简介行数
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        var linesValue by remember(moduleDescriptionMaxLines) {
                            mutableIntStateOf(moduleDescriptionMaxLines)
                        }
                        BasicComponent(
                            title = "模块简介最大行数",
                            summary = "模块卡片里简介默认展示几行",
                            endActions = {
                                Text(
                                    text = "$linesValue 行",
                                    color = colorScheme.onSurfaceVariantActions,
                                    fontSize = textStyles.body2.fontSize,
                                )
                            },
                            bottomAction = {
                                Slider(
                                    value = linesValue.toFloat(),
                                    onValueChange = { linesValue = it.roundToInt() },
                                    onValueChangeFinished = {
                                        onModuleDescriptionMaxLinesChange(linesValue)
                                    },
                                    valueRange = 1f..5f,
                                    showKeyPoints = true,
                                    keyPoints = listOf(1f, 2f, 3f, 4f, 5f),
                                    magnetThreshold = 0.25f,
                                    hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                                )
                            },
                        )
                    }

                    val bottomInset = androidx.compose.foundation.layout.WindowInsets.navigationBars
                        .asPaddingValues().calculateBottomPadding()
                    Spacer(Modifier.height(bottomInset + 12.dp))
                }
            }
        }
    }
}

/**
 * 手机外观预览卡（照抄 KSU `ThemePreviewCardMiuix`）：按真实屏幕比例画一个缩略界面，
 * 含顶栏标题、强调大卡、内容卡、侧栏/底栏，用来直观对比配色。
 */
@SuppressLint("ConfigurationScreenWidthHeight")
@Composable
private fun ThemePreviewCard(enableBlur: Boolean) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val screenRatio = configuration.screenWidthDp.toFloat() / configuration.screenHeightDp.toFloat()
    val useRail = useNavigationRail()
    val railExpanded = useRail && remember { ThemePrefs.loadNavigationRailExpanded(context) }
    val railCollapsed = useRail && !railExpanded

    val colors = colorScheme
    val monet = ColorMode.fromValue(LocalColorMode.current).isMonet
    val bgColor = if (monet) colors.background else colors.surface
    val textColor = if (monet) colors.onSurface else colors.onBackground
    val accentCardColor = when {
        isDynamicColor -> colors.secondaryContainerVariant
        isInDarkTheme() -> Color(0xFF1A3825)
        else -> Color(0xFFDFFAE4)
    }
    val cardColor = if (monet) colors.surfaceContainer else colors.surfaceVariant
    val navBarColor = if (monet) colors.surfaceContainer else colors.surface
    val iconColor = colors.primary
    val navSelectedColor = colors.onSurfaceContainer
    val navUnselectedColor = navSelectedColor.copy(alpha = 0.5f)
    val railSurface = if (enableBlur) navBarColor.copy(alpha = 0.72f) else navBarColor
    val railOutline = textColor.copy(alpha = 0.1f)

    Box(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.4f)
                .aspectRatio(screenRatio)
                .clip(RoundedCornerShape(20.dp))
                .background(bgColor)
                .border(1.dp, colors.outline, RoundedCornerShape(20.dp)),
        ) {
            val content = @Composable {
                Column {
                    Box(
                        modifier = Modifier
                            .height(if (useRail) 36.dp else 48.dp)
                            .fillMaxWidth()
                            .padding(start = 12.dp, top = if (useRail) 12.dp else 24.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (!railCollapsed) {
                            Text(text = "SPRoot", fontSize = 12.sp, color = textColor)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(45.dp)
                            .padding(horizontal = 8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(accentCardColor),
                    )

                    BoxWithConstraints(modifier = Modifier.weight(1f)) {
                        val smallCardHeight = 12.dp
                        val smallCardCount = when {
                            maxHeight >= 96.dp -> 2
                            maxHeight >= 72.dp -> 1
                            else -> 0
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(cardColor),
                            )
                            repeat(smallCardCount) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(smallCardHeight)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(cardColor),
                                )
                            }
                        }
                    }
                }
            }

            if (railExpanded) {
                Row(Modifier.fillMaxSize()) {
                    val shape = RoundedCornerShape(10.dp)
                    Column(
                        modifier = Modifier
                            .padding(start = 6.dp, top = 6.dp, bottom = 6.dp)
                            .fillMaxWidth(0.30f)
                            .fillMaxHeight()
                            .clip(shape)
                            .background(railSurface)
                            .border(0.5.dp, railOutline, shape)
                            .padding(4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.TopNavigation.toImageVector(),
                            contentDescription = null,
                            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp).size(10.dp),
                            tint = navSelectedColor,
                        )
                        BottomBarDestination.entries.forEach { destination ->
                            val selected = destination == BottomBarDestination.Home
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (selected) railOutline else Color.Transparent,
                                        RoundedCornerShape(6.dp),
                                    )
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(destination.icon, null, Modifier.size(9.dp), tint = navSelectedColor)
                                Box(
                                    Modifier
                                        .size(if (destination == BottomBarDestination.Auth) 18.dp else 12.dp, 2.dp)
                                        .background(navUnselectedColor, RoundedCornerShape(1.dp)),
                                )
                            }
                        }
                    }
                    Box(modifier = Modifier.weight(1f)) { content() }
                }
            } else {
                content()
            }

            if (railCollapsed) {
                val shape = RoundedCornerShape(50)
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp)
                        .height(22.dp)
                        .clip(shape)
                        .background(railSurface)
                        .border(0.5.dp, railOutline, shape)
                        .padding(horizontal = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        MiuixIcons.Symbol.SidebarExpand.toImageVector(),
                        null,
                        Modifier.size(10.dp),
                        tint = navSelectedColor,
                    )
                    BottomBarDestination.entries.forEach { destination ->
                        val selected = destination == BottomBarDestination.Home
                        Box(
                            modifier = Modifier
                                .background(if (selected) railOutline else Color.Transparent, shape)
                                .padding(horizontal = 4.dp, vertical = 5.dp)
                                .size(if (destination == BottomBarDestination.Auth) 18.dp else 12.dp, 2.dp)
                                .background(
                                    if (selected) navSelectedColor else navUnselectedColor,
                                    RoundedCornerShape(1.dp),
                                ),
                        )
                    }
                }
            }

            if (!useRail) {
                val shape = RoundedCornerShape(50)
                val indicatorColor = GlassNavigationBarDefaults.indicatorColor()
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 6.dp, vertical = 8.dp)
                        .widthIn(max = 200.dp)
                        .fillMaxWidth()
                        .clip(shape)
                        .background(railSurface)
                        .border(0.5.dp, railOutline, shape)
                        .padding(2.dp),
                ) {
                    BottomBarDestination.entries.forEach { destination ->
                        val selected = destination == BottomBarDestination.Home
                        val tint = if (selected && isDynamicColor) iconColor else colors.onBackground
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .then(if (selected) Modifier.background(indicatorColor, shape) else Modifier)
                                .padding(horizontal = 2.dp, vertical = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(destination.icon, null, Modifier.size(13.dp), tint = tint)
                            Text(
                                text = destination.label,
                                color = tint,
                                fontSize = 6.sp,
                                lineHeight = 8.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
