# KernelSU Manager — Miuix UI 规格书

> 目标：让另一位工程师在不阅读 KernelSU 源码的前提下，用同一套 miuix 0.9.5-rc05 + Jetpack Compose 复刻出像素一致的界面。
> 所有数值均取自真实源码（`D:\dsh\KernelSU\manager\app\src\main\java\me\weishu\kernelsu\ui\`）与 miuix 0.9.5-rc05 的 `-api.jar` 实测默认值。凡标注「miuix 默认」者，表示该尺寸来自 miuix 组件内部默认常量，复刻时无需再传参。

---

## 0. 设计基线

### 0.1 miuix 版本与依赖

`manager/gradle/libs.versions.toml`

```toml
miuix = "0.9.5-rc05"
kotlin = "2.5.0"
compose-bom = "2026.12.00"
activity-compose = "1.13.0"
navigationevent = "1.2.0"
materialkolor = "6.1.0"
```

`manager/app/build.gradle.kts:234-239` 引入六个 miuix 模块（均为 `-android` 变体）：

| Gradle alias | Maven 坐标 | 本 UI 层用途 |
| --- | --- | --- |
| `miuix-ui` | `top.yukonga.miuix.kmp:miuix-ui-android` | `Scaffold` / `Card` / `BasicComponent` / `SmallTitle` / `TextButton` / `IconButton` / `Icon` / `Text` / `Switch` / `PullToRefresh` / `SnackbarHost` / `InfiniteProgressIndicator` / `MiuixScrollBehavior` / `MiuixTheme` / `ThemeController` |
| `miuix-icons-symbol` | `miuix-icons-symbol-android` | `MiuixIcons.Symbol.*`、`SymbolWeights`、`toImageVector(weight)` |
| `miuix-nav` | `miuix-nav-android` | `NavDisplay` / `NavDisplayEffects` / `NavSwipeDirection` / `Navigator` / `rememberNavigator` / `entry<T>` |
| `miuix-preference` | `miuix-preference-android` | `SwitchPreference` / `ArrowPreference` / `CheckboxPreference` / `CheckboxLocation` |
| `miuix-blur` | `miuix-blur-android` | `LayerBackdrop` / `rememberLayerBackdrop` / `layerBackdrop` / `textureBlur` / `progressiveTextureBlur` / `BlurColors` / `BlendColorEntry` / `BgEffectBackground` / `isRuntimeShaderSupported` |
| `miuix-glass` | `miuix-glass-android` | `GlassTopAppBar` / `GlassNavigationBar` / `GlassNavigationRail` / `GlassIconButton` / `GlassDialog` / `GlassDialogButton` / `GlassDialogButtonRole` / `GlassCard` / `GlassCardDefaults` / `GlassTextField` / `GlassDropdownPreference` / `GlassSegmentedTabRow` / `GlassFloatingActionButton` / `GlassTransformPopup` / `GlassScreenSearch` / `GlassPopupItem` / `GlassTopAppBarDefaults` / `GlassPopupDefaults` / `GlassNavigationRailDefaults` / `GlassSearchOverlayDefaults` |

**0.9.5-rc05 相对 0.9.4 的新 API 使用情况（结论）**
- **使用了 `miuix-icons-symbol`**：全部图标来自 `MiuixIcons.Symbol.*`（如 `HomeScreen`、`PrivacySecurity`、`OuterScreenApps`、`AppSettings`、`Notes`、`Sort1`、`MoreCircle`、`Search`、`ChevronBackward/Forward`、`Download`、`UploadCloud`、`Delete`、`Undo`、`Unstar`、`Filter`、`HorizontalSplit`、`Play`、`FileDownloads`、`Link`、`Ok`、`Close1`、`Close2`、`ExpandLess`、`ExpandMore1`、`ConvertFile`、`MoveFile`、`RepairMode`、`DeletedApps`、`ArrowDown`、`SystemUpdate`、`Favorites`、`BookCourseSchedule`、`Tags`、`Processor`、`PhoneBackupRestore`、`FingerprintFacePassword`、`Security2`、`ContactsCircle`、`Play`），并通过 `toImageVector(weight = SymbolWeights.Medium/Max/Regular)` 调权重。
- **使用了 `miuix-glass`**：所有顶栏、底栏、导航栏、弹窗菜单、对话框、搜索层都走 `Glass*` API（`GlassTopAppBar`/`GlassDialog`/`GlassPopupItem`/`GlassSegmentedTabRow`/`GlassScreenSearch`）。`miuix-glass` 只在 0.9.5 才拆分为独立 artifact。
- 未使用的 0.9.x 能力：`miuix-icons-material`、`miuix-shapes`、`miuix-datetime` 等未引入。

其他必要的非 miuix 依赖（UI 层直接用到）：`androidx.compose.material3`（仅 Material 分支 + `TopAppBarScrollBehavior` 之外的少量 API）、`androidx.compose.material:material-icons-extended`（`Icons.Rounded.*`）、`androidx.activity:activity-compose`（`enableEdgeToEdge`/`SystemBarStyle`）、`androidx.core:core-splashscreen`、`androidx.navigationevent:navigationevent-compose`（`NavigationBackHandler`）、`commonmark`(+gfm tables/strikethrough/autolink/task-list)、`jsoup`、`androidsvg`、`com.github.TopJohnWu.libsu`、`androidx.webkit`、`appiconloader`、`material-color-utilities`。

### 0.2 主题构成（`ui/theme/`）

`MiuixTheme.kt`

```kotlin
@Composable
fun MiuixKernelSUTheme(appSettings: AppSettings, content: @Composable () -> Unit)
```

- `darkTheme = appSettings.colorMode.isDark || (appSettings.colorMode.isSystem && isSystemInDarkTheme())`
- `controller = rememberMiuixThemeController(appSettings, darkTheme)`
- `MiuixTheme(controller = controller) { … }`，内部：
  1. `LaunchedEffect(darkTheme)` → `WindowInsetsControllerCompat(window, decorView)`：`isAppearanceLightStatusBars = !darkTheme`、`isAppearanceLightNavigationBars = !darkTheme`
  2. `MonetColorsProvider.UpdateCss()`
  3. `CompositionLocalProvider(LocalContentColor provides MiuixTheme.colorScheme.onBackground) { content() }`

`rememberMiuixThemeController`：

```kotlin
ThemeController(
    colorSchemeMode = when (colorMode) {
        SYSTEM -> ColorSchemeMode.System
        LIGHT  -> ColorSchemeMode.Light
        DARK   -> ColorSchemeMode.Dark
        MONET_SYSTEM -> ColorSchemeMode.MonetSystem
        MONET_LIGHT  -> ColorSchemeMode.MonetLight
        MONET_DARK, DARK_AMOLED -> ColorSchemeMode.MonetDark   // AMOLED 复用 MonetDark
    },
    keyColor = seed,          // keyColor != 0 → Color(keyColor)；否则若 isMonet → dynamic{Light,Dark}ColorScheme(context).primary；否则 null
    isDark = darkTheme,
    paletteStyle = ThemePaletteStyle.valueOf(appSettings.paletteStyle.name),
    colorSpec = if (appSettings.colorSpec.effectiveFor(style) == SPEC_2025) ThemeColorSpec.Spec2025 else ThemeColorSpec.Spec2021,
)
```

**关键设计约束：本项目完全不自建 `ColorScheme`。** 所有颜色 token 由 miuix `ThemeController` 生成；`ThemeExt.kt`（`rememberKernelSUColorScheme` / `amoledBackground` / `animateAsState`）与 `Type.kt`（`Typography`）**只服务 Material 分支**，miuix 分支不引用。

`Theme.kt` 枚举与换算：

```kotlin
enum class ColorMode(val value: Int) { SYSTEM(0), LIGHT(1), DARK(2), MONET_SYSTEM(3), MONET_LIGHT(4), MONET_DARK(5), DARK_AMOLED(6) }
// isSystem = 0||3 ; isDark = 2||5||6 ; isAmoled = 6 ; isMonet = >=3
// toNonMonetMode(): 3→0, 4→1, 5|6→2, else 自身 ; toMonetMode(): 0→3, 1→4, 2→5, else 自身

enum class PaletteStyle { TonalSpot, Neutral, Vibrant, Expressive, Rainbow, FruitSalad, Monochrome, Fidelity, Content, Cmf }
// supportsSpec2025 = TonalSpot | Neutral | Vibrant | Expressive

fun ColorSpec.SpecVersion.effectiveFor(style) =
    style == Cmf          -> SPEC_2026
    this == SPEC_2026     -> SPEC_2021
    this == SPEC_2025 && !style.supportsSpec2025 -> SPEC_2021
    else                  -> this
```

`ThemeController.getAppSettings(repo)` 的 MIUIX 特化逻辑：当 `uiMode == "miuix"` 时，`miuixMonet=false && isMonet` → `toNonMonetMode()`；`miuixMonet=true && !isMonet` → `toMonetMode()`。非法 `colorStyle` 回落 `TonalSpot`，非法 `colorSpec` 回落 `SPEC_2025`。

`isInDarkTheme()`：

```kotlin
@Composable @ReadOnlyComposable
fun isInDarkTheme(): Boolean = when (LocalColorMode.current) {
    1, 4 -> false      // 强制浅色
    2, 5, 6 -> true    // 强制深色（含 AMOLED）
    else -> isSystemInDarkTheme()
}
```

CompositionLocal（默认值）：

| 名称 | 类型 | 默认值 | 含义 |
| --- | --- | --- | --- |
| `LocalUiMode` | `UiMode` | `UiMode.Miuix` | 分支 Miuix / Material |
| `LocalColorMode` | `Int` | `0` | 供 `isInDarkTheme()` 判断 |
| `LocalEnableBlur` | `Boolean` | `false` | 全局毛玻璃开关 |
| `LocalEnableFloatingBottomBar` | `Boolean` | `false` | 悬浮底栏 |
| `LocalEnableFloatingBottomBarBlur` | `Boolean` | `false` | 悬浮底栏液态玻璃 |
| `LocalEnableNavigationBadge` | `Boolean` | `true` | 导航角标 |
| `LocalModuleDescriptionMaxLines` | `Int` | `4` | 模块描述折叠行数 |
| `LocalPageBackdrop` | `LayerBackdrop?` | `null` | 当前页面 backdrop（`util/BlurExt.kt`） |
| `LocalMainPagerState` | `MainPagerState` | `error()` | 主 pager 状态 |

### 0.3 颜色 token 全表（`MiuixTheme.colorScheme`，53 项，0.9.5-rc05 实际顺序）

```
Primary, OnPrimary, PrimaryVariant, OnPrimaryVariant,
Error, OnError, ErrorContainer, OnErrorContainer,
DisabledPrimary, DisabledOnPrimary, DisabledPrimaryButton, DisabledOnPrimaryButton,
DisabledPrimarySlider, PrimaryContainer, OnPrimaryContainer,
Secondary, OnSecondary, SecondaryVariant, OnSecondaryVariant,
DisabledSecondary, DisabledOnSecondary, DisabledSecondaryVariant, DisabledOnSecondaryVariant,
SecondaryContainer, OnSecondaryContainer, SecondaryContainerVariant, OnSecondaryContainerVariant,
TertiaryContainer, OnTertiaryContainer, TertiaryContainerVariant,
Background, OnBackground, OnBackgroundVariant,
Surface, OnSurface, SurfaceVariant, OnSurfaceSecondary,
OnSurfaceVariantSummary, OnSurfaceVariantActions, DisabledOnSurface,
SurfaceContainer, OnSurfaceContainer, OnSurfaceContainerVariant,
SurfaceContainerHigh, OnSurfaceContainerHigh,
SurfaceContainerHighest, OnSurfaceContainerHighest,
Outline, DividerLine, WindowDimming,
SliderKeyPoint, SliderKeyPointForeground, SliderBackground
```

本项目高频使用（复刻时必须对齐语义）：

| token | 典型用途 |
| --- | --- |
| `primary` / `onPrimary` | 强调、`StatusTag("UID …")`、导航角标 Accent、Unstar 计数、跟随选中勾 |
| `primaryContainer` | `SimpleAppItem` 左侧竖条（未命中搜索时） |
| `secondaryContainer` | 药丸按钮底色（`copy(alpha = 0.8f)`）、`AppIconImage` 占位块、CUSTOM/USER 标签底 |
| `onSecondaryContainer` | 上述药丸/标签文字 |
| `secondaryContainerVariant` / `onSecondaryContainerVariant` | 动态取色下首页工作状态大卡 |
| `tertiaryContainer` / `onTertiaryContainer` | 更新药丸（`copy(0.6f)`）、Notice 警告卡（动态取色）、META/脚本徽标 |
| `error` / `onError` | 警告文案、SELinux 错误、删档按钮 disabled |
| `errorContainer` / `onErrorContainer` | Error 警告卡（动态取色）、不支持状态卡 |
| `surface` | `rememberBlurBackdrop(backgroundColor = …)`、顶栏渐变 scrim |
| `onSurface` | 主标题/正文 |
| `onSurfaceVariantSummary` | 次级说明（12sp 摘要） |
| `onSurfaceVariantActions` | 右侧动作图标/“%”/百分比文本/状态文本 |
| `onBackground` | 页级标题、对话框标题、图标 tint |
| `outline` | `HorizontalDivider(color = outline.copy(alpha = 0.5f))` |

### 0.4 字号（`MiuixTheme.textStyles.*`，实测）

| 名称 | fontSize | 备注 |
| --- | --- | --- |
| `title1` | 32.sp | |
| `title2` | 24.sp | |
| `title3` | 20.sp | |
| `title4` | 18.sp | 卸载/发送日志对话框标题 |
| `main` | 17.sp | miuix `Text` 默认样式；`EditText` 输入值、`SuperEditArrow` |
| `paragraph` | 17.sp（lineHeight 1.2） | |
| `body1` | 16.sp | `DropdownItem`、`GlassMenuItem`、`GlassScreenSearch` |
| `body2` | 14.sp | 首页 `InfoCard` 正文、`%` 后缀 |
| `headline1` | 17.sp | 首页 `InfoCard` 标题、`EditText` 标题 |
| `headline2` | 16.sp | |
| `subtitle` | 14.sp | |
| `footnote1` | 13.sp | |
| `footnote2` | 11.sp | |
| `button` | 17.sp | 所有 `GlassDialogButton` 文案 |

代码里显式写死的字号（不经 `textStyles`）：22.sp（工作状态大标题）、16.sp（`LKM`/`GKI`、空态提示、仓库错误提示、GitHub 星标行）、17.sp（模块名、仓库模块名、搜索建议标题 `SmallTitle`、`SulogMessageCard` 标题）、15.sp（版本行、胶囊按钮文字）、14.sp（警告卡正文、描述正文、模块描述、InfoRow 标题）、13.sp（SuperUser “最近安装”小标题，实际 `fontSize = 13.sp`）、12.sp（摘要行/标签/时间戳）、11.sp（悬浮底栏 label）、9.sp（`StatusTag`）。

### 0.5 圆角与间距（miuix 默认常量，实测）

| 常量 | 值 | 使用处 |
| --- | --- | --- |
| `CardDefaults.CornerRadius` | 16.dp | 所有 `Card` |
| `CardDefaults.InsideMargin` | 四边 16.dp | 默认 |
| `BasicComponentDefaults.InsideMargin` | 16.dp | 默认 |
| `SmallTitleDefaults.InsideMargin` | top 28.dp / bottom 8.dp | `SmallTitle` |
| `GlassCardDefaults.CornerRadius` | 20.dp | `GlassCard`（卸载对话框选项组、关于页链接组） |
| `TopAppBarDefaults.CollapsedHeight` | 52.dp | |
| `TopAppBarDefaults.TitlePadding` | 26.dp | |
| `TopAppBarDefaults.NavigationIconPadding` / `ActionIconPadding` | 16.dp | |
| `TopAppBarDefaults.TitleControlSpacing` | 12.dp | |
| `GlassTopAppBarDefaults.HorizontalPadding` | 12.dp | |
| `GlassTopAppBarDefaults.ButtonSize` | 44.dp | `GlassIconButton`；`glassPopupAnchor(…, ButtonSize/2, …)` |
| `GlassTopAppBarDefaults.TitleBlurRadius` | 8.dp | |
| `GlassTopAppBarDefaults.ProgressiveBlurRadius` | 32.dp | 仓库详情页自定义 scrim 复用此值 |
| `GlassTopAppBarDefaults.ProgressiveBlurRampDistance` | 48.dp | |
| `GlassTopAppBarDefaults.BandOverhang` | 10.dp | |
| `GlassTopAppBarDefaults.PressedContentAlpha` | 0.6f | |
| `GlassNavigationBarDefaults.Height` | 54.dp | |
| `GlassNavigationBarDefaults.IconSize` | 25.dp | |
| `GlassNavigationBarDefaults.LabelSize` | 11.dp | |
| `GlassNavigationBarDefaults.ActionSpacing` | 12.dp | |
| `GlassNavigationRailDefaults.ExpandedWidth` | 250.dp | |
| `GlassNavigationRailDefaults.Margin` | 12.dp | |
| `GlassNavigationRailDefaults.CollapsedTop` | 0.dp | |
| `GlassSearchOverlayDefaults.BarHeight` | 44.dp | 搜索层内容顶部偏移 = `safeTop + railPadding + 44 + 4*2` |
| `GlassSearchOverlayDefaults.VerticalPadding` | 4.dp | |
| `GlassSearchOverlayDefaults.ProgressiveBlurOverhang` | 24.dp | |
| `GlassPopupDefaults.MinWidth / MaxWidth / MaxHeight` | 200 / 288 / 416 dp | |
| `GlassPopupDefaults.CornerRadius` / `DropdownCornerRadius` | 24.dp | |
| `GlassPopupDefaults.ItemMinHeight` | 44.dp | |
| `GlassPopupDefaults.ItemPaddingHorizontal` / `ItemPaddingVertical` | 20 / 10 dp | |
| `GlassPopupDefaults.ItemIconSize` / `ItemIconGap` / `ItemTickSize` | 24 / 8 / 16 dp | |
| `GlassPopupDefaults.ItemPressInset` / `ItemPressRadius` | 7 / 15 dp | |
| `GlassPopupDefaults.DividerThickness` | 0.5.dp | |
| `GlassPopupDefaults.SafeMargin` | 12.dp | |
| `GlassPopupDefaults.ContentPaddingVertical` | 8.dp | |

项目自定义间距（复刻时必须照抄）：
- 页面列表通用：`LazyColumn(modifier = …padding(horizontal = 12.dp))`；卡片之间 `padding(top = 12.dp)` 或 `padding(bottom = 12.dp)`。
- `insideMargin = PaddingValues(16.dp)`（模块卡、Sulog 卡、仓库卡）；列表容器卡 `insideMargin = PaddingValues(start = 10.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)`（SuperUser `GroupItem`）；`PaddingValues(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)`（AppProfile 头部卡）；`PaddingValues(start = 11.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)`（AppProfile 内 app 行）。
- `contentPadding = innerPadding.verticalOnly().withContentPadding(extraTop = 6.dp)` 是主页面列表的标准写法。
- 底部留白：`Spacer(height = navigationBars.bottom + captionBar.bottom)` 或 `Spacer(height = bottomInnerPadding)`。

### 0.6 深色 / 浅色 / 纯色（AMOLED）/ 动态取色

- 深度模式完全由 `ColorMode` + `ThemeController` 决定；AMOLED（`DARK_AMOLED`）映射到 `ColorSchemeMode.MonetDark`。**miuix 分支没有独立的纯黑覆写**（`amoledBackground()` 只在 Material 分支生效）。
- 动态取色由三处共同控制：
  1. `colorMode.isMonet` 且 `keyColor == 0` → seed 取系统 `dynamic{Light,Dark}ColorScheme(context).primary`；
  2. `keyColor != 0` → 用 `keyColorOptions` 里的固定色作 seed（15 色，见下）；
  3. `paletteStyle` / `colorSpec` 改变同 seed 的调色算法。
- `Colors.kt` 全量（`toArgb()`）：
  `0xFFF44336 0xFFE91E63 0xFF9C27B0 0xFF673AB7 0xFF3F51B5 0xFF2196F3 0xFF00BCD4 0xFF009688 0xFF4FAF50 0xFFFFEB3B 0xFFFFC107 0xFFFF9800 0xFF795548 0xFF607D8F 0xFFFF9CA8`
  （对应中文标签：红/粉/紫/深紫/靛青/蓝/青/青绿/绿/黄/琥珀/橙/棕/灰蓝/樱花；索引 0 是「默认」，即 `keyColor = 0`。）
- 多处组件用 `MiuixTheme.isDynamicColor` 在「动态取色」和「固定语义色」之间切换，复刻时必须保留这些分支：
  - `WarningCard`：动态 → `errorContainer`/`tertiaryContainer`；非动态深色 → `0xFF310808`(Error)/`0xFF3E2F1B`(Notice)；非动态浅色 → `0xFFF8E2E2`(Error)/`0xFFFFF0DB`(Notice)；文字色动态 → `onErrorContainer`/`onTertiaryContainer`，非动态固定 `0xFFF72727`(Error)/`0xFFF5A623`(Notice)。
  - 首页 `StatusCard`：动态 → `secondaryContainerVariant`；非动态深色 `0xFF1A3825`、浅色 `0xFFDFFAE4`；对勾图标动态 `primary.copy(alpha=0.8f)`、非动态 `0xFF36D167`。
  - 首页「自定义 LKM」`StatusTag`：文字 动态 `onTertiaryContainer` / 深色 `0xFFB8E8C5` / 浅色 `0xFF164A29`；底 动态 `tertiaryContainer` / 深色 `0xFF315D3E` / 浅色 `0xFFB8E8C5`。
  - 首页“不支持”卡：动态 `errorContainer`/`onErrorContainer`，否则默认卡色。

### 0.7 Backdrop / 毛玻璃用法

`util/BlurExt.kt`

```kotlin
val LocalPageBackdrop = compositionLocalOf<LayerBackdrop?> { null }

@Composable
fun rememberBlurBackdrop(enableBlur: Boolean): LayerBackdrop? {
    if (!enableBlur || !isRuntimeShaderSupported()) return null
    return rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
}
```

四层 backdrop 各司其职：

| 名称 | 创建位置 | 用途 |
| --- | --- | --- |
| `pageBackdrop` | `MainActivity`（miuix 根）`rememberBlurBackdrop(uiState.enableBlur)` | 通过 `LocalPageBackdrop` 提供给所有对话框/下拉菜单/搜索层；同时 `Box(Modifier.layerBackdrop(pageBackdrop))` 包裹整个 `NavDisplay` |
| 页面级 `backdrop` | 每个屏内 `rememberBlurBackdrop(LocalEnableBlur.current)` | `Box(Modifier.layerBackdrop(backdrop))` 包裹该屏 `LazyColumn`，供 `GlassTopAppBar(backdrop = backdrop, progressiveBlur = true)` 采样 |
| `blurBackdrop` | `MainScreen`：`rememberBlurBackdrop(uiMode == Miuix && enableBlur && !useNavigationRail && !enableFloatingBottomBar)` | 只给底栏 `GlassNavigationBar(backdrop = blurBackdrop.takeIf { isRuntimeShaderSupported() })` |
| `backdrop`（`rememberLayerBackdrop { drawRect(surfaceColor); drawContent() }`） | `MainScreen` | 悬浮底栏 `FloatingBottomBar(backdrop = backdrop)`；仅在 `enableFloatingBottomBar && enableFloatingBottomBarBlur` 时用 `layerBackdrop` 挂到 pager 外层 |

其他模糊用法：
- 关于页：`BgEffectBackground(dynamicBackground = effectBackground, bgModifier = Modifier.layerBackdrop(backdrop), isFullSize = true, alpha = { 1f - scrollProgress })`，其中 `effectBackground = isRuntimeShaderSupported() && enableBlur && SDK_INT >= VANILLA_ICE_CREAM`；Logo 文字用 `Modifier.textureBlur(backdrop, RoundedCornerShape(0.dp), blurRadius = 150f, colors = BlurColors(blendColors = logoBlend), contentBlendMode = DstIn)`。
- 仓库详情页顶栏：`Modifier.progressiveTextureBlur(backdrop, RectangleShape, blurRadius = GlassTopAppBarDefaults.ProgressiveBlurRadius.value, gradient = ProgressiveBlur.Top.copy(curve = 0.6f), enabled = backgroundVisible)`。
- 搜索层：`GlassScreenSearch` 自带 `progressiveBlur`，其内容顶部偏移由 `searchPadding` 计算（见 §3.7）。

---

## 1. 应用外壳

### 1.1 composition root（`ui/MainActivity.kt`，625 行）

启动与启动屏：

```kotlin
class MainActivity : ComponentActivity() {
    private val intentChannel = Channel<Intent>(capacity = Channel.BUFFERED)
    private var contentReady = false
    private var splashStartedAt = 0L
    private val splashAnimationDurationMs = 500L

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        splashStartedAt = SystemClock.uptimeMillis()
        super.onCreate(savedInstanceState)
        splashScreen.setKeepOnScreenCondition {
            !contentReady || SystemClock.uptimeMillis() - splashStartedAt < splashAnimationDurationMs
        }
        val isManager = Natives.isManager
        if (isManager && Natives.kernelUAPIVersion == Natives.managerUAPIVersion) install()
        if (savedInstanceState == null) intent?.let { intentChannel.trySend(it) }
        setContent { … }
    }
}
```

`contentReady` 由 `SideEffect { contentReady = true }` 在主题内容首帧后置真 → 启动屏至少驻留 500 ms。

Edge-to-edge（跟随深色）：

```kotlin
DisposableEffect(darkMode) {
    enableEdgeToEdge(
        statusBarStyle      = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { darkMode },
        navigationBarStyle  = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { darkMode },
    )
    window.isNavigationBarContrastEnforced = false
    onDispose { }
}
```

界面缩放（全局密度覆写）：

```kotlin
val density = remember(systemDensity, uiState.pageScale) {
    Density(systemDensity.density * uiState.pageScale, systemDensity.fontScale)
}
```
即 `pageScale ∈ [0.80, 1.10]`，只缩放 `density.density`，不改 `fontScale`。

Provider 链（顺序固定）：

```kotlin
CompositionLocalProvider(
    LocalUriHandler provides object : UriHandler {          // 打开失败兜底
        override fun openUri(uri: String) {
            try { uriHandler.openUri(uri) }
            catch (_: IllegalArgumentException) { Toast.makeText(context, R.string.external_link_open_failed, Toast.LENGTH_SHORT).show() }
        }
    },
    LocalNavigator provides navigator,
    LocalDensity provides density,
    LocalColorMode provides appSettings.colorMode.value,
    LocalEnableBlur provides uiState.enableBlur,
    LocalEnableFloatingBottomBar provides uiState.enableFloatingBottomBar,
    LocalEnableFloatingBottomBarBlur provides uiState.enableFloatingBottomBarBlur,
    LocalEnableNavigationBadge provides uiState.enableNavigationBadge,
    LocalModuleDescriptionMaxLines provides uiState.moduleDescriptionMaxLines,
    LocalUiMode provides uiMode,
) {
    KernelSUTheme(appSettings = appSettings, uiMode = uiMode) { … }
}
```

miuix 根容器（Material 分支为 `material3.Scaffold(containerColor = surfaceContainer)`）：

```kotlin
val pageBackdrop = rememberBlurBackdrop(uiState.enableBlur)
Scaffold {
    CompositionLocalProvider(LocalPageBackdrop provides pageBackdrop) {
        GlassModalFocusHost(activeDestination = navigator.current()) {
            IntentDispatcher(intentChannel = intentChannel)
            GlassMenuHost {
                Box(Modifier.then(if (pageBackdrop != null) Modifier.layerBackdrop(pageBackdrop) else Modifier)) {
                    navDisplay()
                }
            }
        }
    }
}
```

层级语义：
`Scaffold`（miuix） → `LocalPageBackdrop` → `GlassModalFocusHost`（对话框焦点回退） → `GlassMenuHost`（把 `GlassTransformPopup` 提升到全局层，保证菜单不被页面裁剪） → `Box(layerBackdrop)` → `NavDisplay`。

### 1.2 导航栈（miuix-nav `NavDisplay`）

```kotlin
val navigator = rememberNavigator(Route.Main)

val swipeDismiss = if (uiState.enableSwipeDismiss)
    (if (LocalLayoutDirection.current == LayoutDirection.Rtl) NavSwipeDirection.RightToLeft else NavSwipeDirection.LeftToRight)
else NavSwipeDirection.None

NavDisplay(
    backStack = navigator.backStack,
    effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()),
    onBack = {
        when (val top = navigator.current()) {
            is Route.TemplateEditor -> if (!top.readOnly) navigator.setResult("template_edit", true) else navigator.pop()
            else -> navigator.pop()
        }
    },
) { … }
```

条目表（全部带 `swipeDismiss = swipeDismiss`，例外见注）：

| Route | 屏幕 | 备注 |
| --- | --- | --- |
| `Route.Main` / `Home` / `SuperUser` / `Module` / `Settings` | `mainScreenEntry(it)` → `GlassSearchRoute(active = navigator.current() == route) { MainScreen(initialPage = selectedMainPage, moduleViewModel, pagerInterceptionMode, onPageChanged = viewModel::setSelectedMainPage) }` | 五个 Route 复用同一 `MainScreen`，登入页由 `selectedMainPage` 决定 |
| `Route.About` | `AboutScreen(false)` | |
| `Route.Sulog` | `SulogScreen()`，外层 `GlassSearchRoute` | |
| `Route.ColorPalette` | `ColorPaletteScreen()` | 主题设置 |
| `Route.AppProfileTemplate` | `AppProfileTemplateScreen()` | |
| `Route.TemplateEditor(template, readOnly)` | `TemplateEditorScreen(...)` | |
| `Route.AppProfile(uid)` | `AppProfileScreen(uid)` | |
| `Route.ModuleRepo` | `ModuleRepoScreen()`，外层 `GlassSearchRoute` | |
| `Route.ModuleRepoDetail(module)` | `ModuleRepoDetailScreen(key.module, moduleViewModel)` | |
| `Route.Install` | `InstallScreen()` | |
| `Route.Flash(flashIt)` | `FlashScreen(key.flashIt, onBackEnabledChange, onModuleFlashFinished)` | `swipeDismiss = if (flashBackEnabled) swipeDismiss else None` |
| `Route.ExecuteModuleAction(moduleId, fromShortcut)` | `ExecuteModuleActionScreen(...)` | |
| `Route.ScriptRun(arg)` | `ScriptRunScreen(key.arg, onBackEnabledChange)` | `swipeDismiss = scriptRunSwipeDismiss`（`scriptRunBackEnabled` 控制） |

`Route` 定义见 `ui/navigation3/Routes.kt`（`@Serializable sealed interface Route : NavKey, Parcelable`）。

`onNewIntent` → `setIntent(intent)` + `intentChannel.trySend(intent)`，由 `IntentDispatcher` 消费（深链/Root 请求）。

### 1.3 主 pager（`MainScreen`）

```kotlin
val LocalMainPagerState = staticCompositionLocalOf<MainPagerState> { error("LocalMainPagerState not provided") }

@Composable
fun MainScreen(
    initialPage: Int = 0,
    moduleViewModel: ModuleViewModel,
    pagerInterceptionMode: Int = PagerInterceptionMode.CrossAxis.ordinal,
    onPageChanged: (Int) -> Unit = {},
)
```

**页数与顺序（`MainPagerConfig.PAGE_COUNT = 4`）**

| index | 内容 | 组合函数 | 图标（miuix Symbol） | 文案 |
| --- | --- | --- | --- | --- |
| 0 | 主页 | `HomePager(navController, bottomInnerPadding, isCurrentPage)` | `HomeScreen` | `R.string.home`“主页” |
| 1 | 超级用户 | `SuperUserPager(…)` | `PrivacySecurity` | `R.string.superuser`“超级用户” |
| 2 | 模块 | `ModulePager(bottomInnerPadding, isCurrentPage, moduleViewModel)` | `OuterScreenApps`（`weight = SymbolWeights.Max`） | `R.string.module`“模块” |
| 3 | 设置 | `SettingPager(navController, bottomInnerPadding, isCurrentPage)` | `AppSettings` | `R.string.settings`“设置” |

`BottomBarDestination` 即上表顺序：

```kotlin
enum class BottomBarDestination(@get:StringRes val label: Int, val icon: ImageVector) {
    Home(R.string.home, MiuixIcons.Symbol.HomeScreen.toImageVector()),
    SuperUser(R.string.superuser, MiuixIcons.Symbol.PrivacySecurity.toImageVector()),
    Module(R.string.module, MiuixIcons.Symbol.OuterScreenApps.toImageVector(weight = SymbolWeights.Max)),
    Setting(R.string.settings, MiuixIcons.Symbol.AppSettings.toImageVector()),
}
```

Pager 构造与手势：

```kotlin
val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { MainPagerConfig.PAGE_COUNT })
val mainPagerState = rememberMainPagerState(
    pagerState = pagerState,
    animatePageChanges = { glassRailState?.let { !it.expanded } ?: !useNavigationRail },
)
val pagerMode = PagerInterceptionMode.entries.getOrElse(pagerInterceptionMode) { Native }
val interceptPagerGestures = pagerMode == PagerInterceptionMode.CrossAxis
var userScrollEnabled by remember(isFullFeatured) { mutableStateOf(isFullFeatured) }

val pagerFlingBehavior = flingBehavior(state = mainPagerState.pagerState, snapAnimationSpec = PagerNavigationSpringSpec)

HorizontalPager(
    modifier = Modifier
        .then(if (uiMode == UiMode.Miuix) Modifier.focusRestorer() else Modifier)
        .pagerGestureOverride(
            pagerState = mainPagerState.pagerState,
            flingBehavior = pagerFlingBehavior,
            mode = pagerMode,
            enabled = userScrollEnabled,
        )
        .then(if (enableFloatingBottomBar && enableFloatingBottomBarBlur) Modifier.layerBackdrop(backdrop) else Modifier),
    state = mainPagerState.pagerState,
    beyondViewportPageCount = if (contentReady) 3 else 0,
    overscrollEffect = null,
    userScrollEnabled = userScrollEnabled && !interceptPagerGestures,
    pageNestedScrollConnection = if (interceptPagerGestures) PagerGestureNestedScrollConnection
        else pageNestedScrollConnection(state = mainPagerState.pagerState, orientation = Orientation.Horizontal),
    flingBehavior = pagerFlingBehavior,
) { page ->
    val isCurrentPage = page == settledPage
    MainPagerPage(page, uiMode, railAnimating) {
        when (page) {
            0 -> if (contentReady || isCurrentPage) HomePager(…)
            1 -> if (contentReady || isCurrentPage) SuperUserPager(…)
            2 -> if (contentReady || isCurrentPage) ModulePager(…)
            3 -> if (contentReady || isCurrentPage) SettingPager(…)
        }
    }
}
```

- `beyondViewportPageCount = 3`（首帧就绪后） → 四页全部常驻，切页无白屏。
- `overscrollEffect = null` → 关闭 Compose 默认拉伸回弹（改用 miuix `scrollEndHaptic` + `overScrollTopAppBar`）。
- 页面切换动画：`PagerNavigationSpringSpec` + `springAnimateToPage`。
- `focusRestorer()` 只在 Miuix 分支加，保证键盘/手柄焦点的页内恢复。

### 1.4 `MainPagerState`（`component/bottombar/BottomBar.kt`）

```kotlin
class MainPagerState(
    val pagerState: PagerState,
    private val coroutineScope: CoroutineScope,
    private val animatePageChanges: () -> Boolean,
) {
    var selectedPage by mutableIntStateOf(pagerState.currentPage); private set
    var isNavigating by mutableStateOf(false); private set
    private var navJob: Job? = null

    fun animateToPage(targetIndex: Int) {
        if (targetIndex == selectedPage) return
        navJob?.cancel()
        selectedPage = targetIndex          // 先亮选中态
        isNavigating = true
        navJob = coroutineScope.launch {
            val myJob = coroutineContext.job
            try {
                if (animatePageChanges()) pagerState.springAnimateToPage(targetIndex) else pagerState.scrollToPage(targetIndex)
            } finally {
                if (navJob == myJob) {
                    isNavigating = false
                    if (pagerState.currentPage != targetIndex) selectedPage = pagerState.currentPage
                }
            }
        }
    }

    fun syncPage() {
        if (!isNavigating && selectedPage != pagerState.currentPage) selectedPage = pagerState.currentPage
    }
}
```

行为要点（复刻关键）：
1. **选中态先行**：`selectedPage` 立刻切换，底栏高亮无延迟；动画随后执行。
2. **动画 vs 瞬切**：`animatePageChanges()` 返回 false 时用 `scrollToPage`（无动画）。当前实现：侧栏展开（`glassRailState.expanded`）时瞬切，否则 spring 动画；无侧栏（底栏模式）恒为 spring。
3. **手势同步**：`LaunchedEffect(currentPage) { mainPagerState.syncPage() }` 把用户滑动后的页码同步进 `selectedPage`；`isNavigating` 期间此同步被抑制，避免与动画互相打断。
4. **回滚保护**：`finally` 里若目标页没达到（如被手势打断），恢复为真实 `currentPage`。
5. `LaunchedEffect(settledPage) { onPageChanged(settledPage) }` 把停留页写回 `selected_main_page`（进程重建后仍停在原页）。
6. `rememberMainPagerState` 用 `rememberUpdatedState` 包住 `animatePageChanges`，避免 lambda 捕获过期状态。

返回键（`MainScreenBackHandler`）：

```kotlin
val isPagerBackHandlerEnabled by remember {
    derivedStateOf { navController.current() is Route.Main && navController.backStackSize() == 1 && mainState.selectedPage != 0 }
}
NavigationBackHandler(
    state = rememberNavigationEventState(NavigationEventInfo.None),
    isBackEnabled = isPagerBackHandlerEnabled,
    onBackCompleted = { mainState.animateToPage(0) },
)
```
即「不在第 0 页时，返回键先回到主页」，再按一次才退出。

### 1.5 底部栏 `BottomBarMiuix`（`component/bottombar/BottomBarMiuix.kt`，176 行）

```kotlin
@Composable
fun BottomBarMiuix(
    blurBackdrop: LayerBackdrop?,
    backdrop: Backdrop,
    navigationBadge: NavigationBadgeState,
    modifier: Modifier,
)
```

- 早退：`if (!Natives.isFullFeatured()) return`（非管理器/内核 API 不匹配时不显示底栏）。
- 点击防穿透：`val guardedModifier = modifier.pointerInput(Unit) { detectTapGestures { } }` —— 吞掉底栏区域的点击，防止手势落到 pager。
- items：`BottomBarDestination.entries.map { NavigationItem(label = stringResource(it.label), icon = it.icon) }`。
- **非悬浮**（`LocalEnableFloatingBottomBar == false`）：

```kotlin
GlassNavigationBar(
    items = items.mapIndexed { index, item ->
        GlassNavigationItem(icon = item.icon, label = item.label, badge = rememberNavigationBadge(index, navigationBadge))
    },
    selectedIndex = mainState.selectedPage,
    onSelect = { mainState.animateToPage(it) },
    backdrop = blurBackdrop.takeIf { isRuntimeShaderSupported() },
    modifier = guardedModifier.padding(horizontal = 24.dp).widthIn(max = 400.dp),
)
```
即：左右各 24 dp，最大宽度 400 dp（平板/侧栏收起时居中）。

- **悬浮**（`FloatingBottomBar`，Apple 风格）：

```kotlin
val bottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    .let { inset -> if (inset != 0.dp) 8.dp + inset else 28.dp }

FloatingBottomBar(
    modifier = guardedModifier.padding(start = 28.dp, end = 28.dp, bottom = bottomPadding),
    selectedIndex = mainState.selectedPage,
    onSelected = { mainState.animateToPage(it) },
    backdrop = backdrop,
    tabsCount = items.size,
    isBlurEnabled = enableFloatingBottomBarBlur,
) { activateTab ->
    items.forEachIndexed { index, item ->
        FloatingBottomBarItem(
            selected = mainState.selectedPage == index,
            onClick = { activateTab(index) },
            modifier = Modifier.defaultMinSize(minWidth = 76.dp),
        ) {
            val badge = navigationBadgeFor(index, navigationBadge, floating = true)
            val icon: @Composable () -> Unit = { Icon(imageVector = item.icon, contentDescription = item.label) }
            if (badge != null) BadgedBox(badge = { badge() }) { icon() } else icon()
            Text(text = item.label, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Visible)
        }
    }
}
```
- 每 tab 最小宽度 76 dp；icon 无固定尺寸（跟随 `FloatingBottomBar` 内部尺寸），label 11 sp/14 sp 行高。
- 悬浮底栏时颜色靠 `LocalContentColor` 传递（选中态由组件在指示器胶囊内重着色）。

角标（Badge）：

```kotlin
@Immutable data class NavigationBadgeState(superuserCount: Int = 0, moduleEnabledCount: Int = 0, moduleUpdatableCount: Int = 0)
internal enum class BadgeTone { Alert, Accent }
internal fun badgeFor(index, state): NavBadge? = when (index) {
    SuperUser.ordinal -> state.superuserCount.takeIf { it > 0 }?.let { NavBadge(it, Accent) }
    Module.ordinal    -> when {
        state.moduleUpdatableCount > 0 -> NavBadge(moduleUpdatableCount, Alert)
        state.moduleEnabledCount   > 0 -> NavBadge(moduleEnabledCount, Accent)
        else -> null
    }
    else -> null
}
```
- `Alert` → `Badge { Text(count) }`（miuix 默认警示色）。
- `Accent` → `Badge(containerColor = if (floating) primaryContainer else primary, contentColor = if (floating) onPrimaryContainer else onPrimary) { Text(count) }`。
- 数据来源：`superuserCount` 用 `getSuperuserCount()` 在 `Dispatchers.IO` 读内核 allowlist（**不加载应用列表**）；`moduleEnabledCount = modules.count { it.enabled }`；`moduleUpdatableCount = updateInfo.count { it.value.downloadUrl.isNotBlank() }`；`badgeEnabled = LocalEnableNavigationBadge.current && isFullFeatured`。

### 1.6 侧栏（`NavigationRailMiuix`）与 840 dp 阈值

分栏判定（`util/WindowSize.kt`）：

```kotlin
@Composable
fun shouldShowSplitPane(): Boolean {
    val density = Density(LocalResources.current.displayMetrics.density)
    val direction = LocalLayoutDirection.current
    val safeInsets = WindowInsets.systemBars.union(WindowInsets.captionBar).union(WindowInsets.displayCutout)
    val availableWidth = LocalWindowInfo.current.containerSize.width -
        safeInsets.getLeft(density, direction) - safeInsets.getRight(density, direction)
    return availableWidth >= 840f * density.density
}
```
**阈值 = 可用宽度（扣除左右安全区、不含字形缩放）≥ 840 dp。**

是否使用侧栏（`component/bottombar/BottomBar.kt`）：

```kotlin
@Composable
fun useNavigationRail(enableFloatingBottomBar: Boolean): Boolean =
    shouldShowSplitPane() && !(LocalUiMode.current == UiMode.Miuix && enableFloatingBottomBar)
```
**miuix 下开启悬浮底栏时永不使用侧栏**（悬浮底栏在平板上仍居中显示）。

侧栏状态与 Rail 组合：

```kotlin
@Composable
internal fun rememberMiuixNavigationRailState(): GlassNavigationRailState {
    val state = rememberGlassNavigationRailState(initialExpanded = settingsRepo.navigationRailExpanded)
    LaunchedEffect(state.expanded) { settingsRepo.navigationRailExpanded = state.expanded }
    return state
}

@Composable
internal fun NavigationRailMiuix(
    navigationBadge: NavigationBadgeState,
    state: GlassNavigationRailState = rememberMiuixNavigationRailState(),
    content: @Composable () -> Unit,
)
```

内部装配：

```kotlin
val titleAlpha = { state.progress }
val centerObstructionStart = { if (!state.expanded && state.collapsedWidth > 0.dp) state.collapsedStart else Dp.Unspecified }
val searchTopPadding = { (GlassNavigationRailDefaults.CollapsedTop + GlassNavigationRailDefaults.CollapsedHeight + 4.dp) * (1f - state.progress) }
val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
val railInsets = RailInsets { (GlassNavigationRailDefaults.Margin + GlassNavigationRailDefaults.ExpandedWidth) * state.progress }   // 12 + 250 = 262 dp * progress

Box(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
        CompositionLocalProvider(LocalRailTitleAlpha, LocalRailCenterObstructionStart, LocalRailInsets, LocalSearchTopPadding) {
            GlassSearchHost(content)
        }
    }
    GlassNavigationRail(
        items = BottomBarDestination.entries.mapIndexed { index, destination ->
            GlassNavigationItem(destination.icon, stringResource(destination.label), rememberNavigationBadge(index, navigationBadge))
        },
        selectedIndex = mainState.selectedPage,
        onSelect = { mainState.animateToPage(it) },
        backdrop = backdrop,
        modifier = Modifier.windowInsetsPadding(miuixSafeInsets()),
        defaultWindowInsetsPadding = false,
        state = state,
        expandContentDescription = stringResource(R.string.nav_rail_expand),      // “展开导航栏”
        collapseContentDescription = stringResource(R.string.nav_rail_collapse),  // “收起导航栏”
    )
}
```

侧栏模式下 `MainScreen` 的 insets 处理：

```kotlin
UiMode.Miuix -> Scaffold(popupHost = {}) { _ ->
    if (glassRailState != null) NavigationRailMiuix(navigationBadge, glassRailState) { pagerContent(navBarBottomPadding) }
    else pagerContent(navBarBottomPadding)
}
// startInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Start)
// navBarBottomPadding = WindowInsets.systemBars.asPaddingValues().calculateBottomPadding()
```

页面级 insets（`NavigationRailMiuix.kt` 内定义）：

```kotlin
@Composable internal fun miuixSafeInsets(): WindowInsets =
    WindowInsets.systemBars.union(WindowInsets.captionBar).union(WindowInsets.displayCutout)

@Composable internal fun miuixPageHorizontalInsets(): WindowInsets =
    miuixSafeInsets().only(WindowInsetsSides.Horizontal) + LocalRailInsets 时的额外左/右 padding

@Composable internal fun Modifier.miuixPageTopBarInsets(): Modifier =
    windowInsetsPadding(miuixPageHorizontalInsets()).windowInsetsPadding(miuixSafeInsets().only(WindowInsetsSides.Top))
```

`RailInsets` 是自定义 `WindowInsets`：`getLeft/getRight`（按 layoutDirection 取一侧）返回 `start().roundToPx()`，top/bottom = 0；`freezeWhile(freeze)` 在侧栏动画期间冻结上一个 dp 值，避免每帧重排。

`WithMiuixPageRailInsets(freeze, content)`：把冻结后的 `RailInsets` 提供进 `LocalRailInsets`，供 `miuixPageHorizontalInsets()` 消费。只用页在侧栏动画期间 `freeze = true`：

```kotlin
val freeze = remember(pagerState, page, railAnimating) {
    derivedStateOf { abs(page - pagerState.currentPage - pagerState.currentPageOffsetFraction) >= 1f && railAnimating() }
}
```

> 复刻理由（源码注释原意）：侧栏宽度动画会让所有页的 `containerSize` 变化，导致预加载页按旧宽度测量。冻结「离屏页」的 insets，等到静止后再更新，避免滑动时出现一次跳变。

### 1.7 TopAppBar 滚动行为

- 每个屏各建一个 `MiuixScrollBehavior()`（`ScrollBehavior`），同时传 `topBar` 与列表的 `nestedScroll(scrollBehavior.nestedScrollConnection)`。
- 列表统一追加：

```kotlin
@Composable
internal fun Modifier.overScrollTopAppBar(scrollBehavior: ScrollBehavior): Modifier {
    val state = scrollBehavior.state
    val onOffsetChanged: (Float) -> Unit = remember(state) { { state.overscrollOffset = it } }
    return overScrollVertical(onOffsetChanged = onOffsetChanged)
}

@Composable
internal fun rememberTopBarOverlap(listState: LazyListState, scrollBehavior: ScrollBehavior, hasList: Boolean = true) =
    remember(listState, scrollBehavior, hasList) {
        derivedStateOf { (hasList && listState.canScrollBackward) || scrollBehavior.state.overscrollOffset < -1f }
    }
```

- 顶栏两种「已滚动态」写法：
  1. 默认：`expandable = !shouldShowSplitPane()`，大标题随滚动收拢；`isContentScrolled = overlap.value`、`backgroundAlpha = { if (overlap.value) 1f else 0f }`。
  2. 关于页自定义：`titleAlpha = { ((scrollProgress - 0.35f) / 0.65f).coerceIn(0f, 1f) }`、`backgroundAlpha = { if (scrollProgress == 1f) 1f else 0f }`、`isContentScrolled = lazyListState.canScrollBackward`。
- 列表统一 `overscrollEffect = null` + `Modifier.scrollEndHaptic()`（滚到边缘轻震）。
- 列表统一 `contentPadding = innerPadding`（或 `verticalOnly()`/`withContentPadding(...)` 变体），不要用 `padding(innerPadding)`，否则滚动区高度不可变、顶栏无法收拢。

---

## 2. 逐屏规格

约定：
- 每屏都是「`Scaffold(topBar = GlassTopAppBar(...), popupHost = { })` + `Box(layerBackdrop)` + `LazyColumn(focusRestorer().fillMaxHeight().scrollEndHaptic().overScrollTopAppBar(scrollBehavior).nestedScroll(...))`」骨架。
- 凡 `contentWindowInsets` 未特别说明，miuix 主页面用 `miuixPageHorizontalInsets()`（含侧栏 inset），独立页用 `WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)`。
- 「左」为 LTR 起点侧；RTL 下 `ChevronBackward` 需 `graphicsLayer { scaleX = -1f }`，`ChevronForward` 同理。

### 2.1 主页 `screen/home/HomeMiuix.kt`（722 行）

入口：`HomePager(navigator, bottomInnerPadding, isCurrentPage)` → `HomePagerMiuix(state, actions, bottomInnerPadding)`。
返回栈：主页是 pager 第 0 页，无返回按钮；顶部右侧是重启菜单。`isCurrentPage == true` 时 `LifecycleResumeEffect` 调 `viewModel.refresh()`。

**顶部栏**（`private fun TopBar(scrollBehavior, backdrop)`）

```kotlin
GlassTopAppBar(
    expandable = !shouldShowSplitPane(),
    titleAlpha = LocalRailTitleAlpha.current,
    centerObstructionStart = LocalRailCenterObstructionStart.current(),
    contentModifier = Modifier.miuixPageTopBarInsets(),
    defaultWindowInsetsPadding = false,
    backdrop = backdrop,
    progressiveBlur = true,
    title = stringResource(R.string.app_name),        // “KernelSU”
    actions = { RebootListPopupMiuix() },
    scrollBehavior = scrollBehavior,
)
```
- 无 `navigationIcon`，无返回按钮。
- 右侧 actions 只有一个：`RebootListPopupMiuix()` = `GlassMenuButton(icon = MiuixIcons.Symbol.Close2, cd = reboot, tint = colorScheme.onBackground)`，点击弹出重启选项菜单（`GlassPopupItem` 列表）。
- 图标尺寸 28 dp；菜单项见 §3.13。

**内容容器**

```kotlin
Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
    LazyColumn(
        modifier = Modifier.focusRestorer().fillMaxHeight().scrollEndHaptic()
            .overScrollTopAppBar(scrollBehavior).nestedScroll(scrollBehavior.nestedScrollConnection)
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
                …（顺序见下）
                Spacer(Modifier.height(bottomInnerPadding + if (!Natives.isFullFeatured()) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp))
            }
        }
    }
}
```

单 item 内的垂直顺序（间距统一由 `spacedBy(12.dp)` 提供，每个元素自身不再加 top padding）：

1. `if (state.checkUpdateEnabled) UpdateCard(state, actions)`
2. `if (state.showManagerPrBuildWarning) WarningCard(home_pr_build_warning, level = Notice)`
   `else if (state.showKernelPrBuildWarning) WarningCard(home_pr_kernel_warning, level = Notice)`
3. `if (state.showGkiWarning) WarningCard(home_gki_warning, level = Notice)`
4. `if (state.requiresNewKernel) WarningCard(message = if (canInstallKernelUpdate) require_kernel_version else require_kernel_version_gki, onClick = if (canInstallKernelUpdate) actions.onInstallClick else null)`（默认 `level = Error`）
5. `if (state.requiresNewManager) WarningCard(require_manager_version)`
6. `if (state.showLkmUpdate) WarningCard(home_lkm_update_available, level = Notice, onClick = actions.onInstallClick)`
7. `if (state.showRootWarning) WarningCard(grant_root_failed)`
8. `StatusCard(state, actions)`
9. `InfoCard(systemInfo = state.systemInfo, modifier = Modifier.fillMaxWidth())`
10. `SupportLinks(onOpenUrl = actions.onOpenUrl, modifier = Modifier.fillMaxWidth())`
11. `Spacer(...)`（见上）

**更新卡 `UpdateCard`**

```kotlin
AnimatedVisibility(visible = state.hasUpdate,
    enter = fadeIn() + expandVertically(), exit = shrinkVertically() + fadeOut()) {
    WarningCard(
        message = stringResource(R.string.new_version_available, newVersion.versionCode),   // “发现新版本：%s，点击升级！”
        level = WarningLevel.Notice,
        onClick = {
            if (newVersion.changelog.isEmpty()) actions.onOpenUrl(newVersion.downloadUrl)
            else updateDialog.showConfirm(title = module_changelog, content = newVersion.changelog, markdown = true, confirm = module_update)
        },
    )
}
```
- 有无 changelog 决定「直接开下载链接 / 先弹 markdown 更新日志对话框」。
- 更新日志对话框：`GlassConfirmDialog`，标题 `更新日志`，正文 markdown，两个按钮 `取消` / `更新`。

**状态卡 `StatusCard`（三态）**

分支 A — 已安装（`state.ksuVersion != null`）：

```kotlin
Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(
            color = when {
                isDynamicColor -> colorScheme.secondaryContainerVariant
                isInDarkTheme() -> Color(0xFF1A3825)
                else           -> Color(0xFFDFFAE4)
            },
            contentColor = if (isDynamicColor) colorScheme.onSecondaryContainerVariant else colorScheme.onSurfaceContainer,
        ),
        onClick = { if (!state.isLateLoadMode) actions.onInstallClick() },
        showIndication = !state.isLateLoadMode,
        pressFeedbackType = PressFeedbackType.Tilt,
    ) { Box { …三层叠放… } }
}
```
三层（均 `fillMaxSize()`，靠 `contentAlignment` 定点）：
1. 右下角装饰：`Box(fillMaxSize().offset(27.dp, 31.dp), contentAlignment = BottomEnd)` 内 `Icon(Modifier.size(110.dp), Icons.Rounded.CheckCircleOutline, tint = if (isDynamicColor) primary.copy(alpha = 0.8f) else Color(0xFF36D167))`。
2. 左下角工作模式：`Box(fillMaxSize().padding(16.dp, 10.dp), contentAlignment = BottomStart)` 内 `Text(workingMode, fontSize = 16.sp, fontWeight = Medium)`；`workingMode = null | "LKM" | "GKI"`（由 `state.lkmMode`）。
3. 左上角主信息：`Box(fillMaxSize().padding(16.dp, 14.dp), contentAlignment = TopStart)` 内 `Column`：
   - `Text(workingText, fontSize = 22.sp, fontWeight = SemiBold)`，`workingText = "${home_working}${workingState}"`，`workingState` 依次追加 `" [安全模式]"`（`isSafeMode`）、`" [越狱模式]"`（`isLateLoadMode`）。
   - `Spacer(Modifier.height(1.dp))`
   - `Row(verticalAlignment = CenterVertically)`：`Text(stringResource(home_working_version, "${ksuVersion}-${kernelUAPIVersion}"), modifier = Modifier.weight(1f, fill = false), fontSize = 15.sp)`；若 `showCustomLkmBadge` → `Spacer(Modifier.width(8.dp))` + `StatusTag(home_lkm_custom, …配色见 §0.6)`。

分支 B — GKI 但未安装（`state.kernelVersion.isGKI()`）：

```kotlin
Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Card(Modifier.weight(1f), onClick = { if (!isLateLoadMode) actions.onInstallClick() },
        showIndication = !isLateLoadMode, pressFeedbackType = PressFeedbackType.Tilt) {
        BasicComponent(
            title = stringResource(R.string.home_not_installed),       // “未安装”
            summary = stringResource(R.string.home_click_to_install),  // “点击安装”
            startAction = { Icon(Icons.Rounded.ErrorOutline, stringResource(R.string.home_not_installed), Modifier.padding(end = 6.dp), tint = colorScheme.onBackground) },
            endActions = { if (state.isSELinuxPermissive) TextButton(text = home_jailbreak, onClick = actions.onJailbreakClick, colors = ButtonDefaults.textButtonColorsPrimary()) },
        )
    }
}
```

分支 C — 不支持（其余情况）：

```kotlin
Card(
    colors = if (isDynamicColor) CardDefaults.defaultColors(colorScheme.errorContainer, colorScheme.onErrorContainer) else CardDefaults.defaultColors(),
    onClick = { if (!isLateLoadMode) actions.onInstallClick() },
    showIndication = !isLateLoadMode, pressFeedbackType = PressFeedbackType.Tilt,
) {
    BasicComponent(
        title = stringResource(R.string.home_unsupported),                     // “不支持”
        titleColor = if (isDynamicColor) BasicComponentDefaults.titleColor(colorScheme.onErrorContainer) else BasicComponentDefaults.titleColor(),
        summary = stringResource(R.string.home_unsupported_reason),
        summaryColor = if (isDynamicColor) BasicComponentDefaults.summaryColor(colorScheme.onErrorContainer) else BasicComponentDefaults.summaryColor(),
        startAction = { Icon(Icons.Rounded.ErrorOutline, stringResource(R.string.home_unsupported), Modifier.padding(end = 16.dp), tint = if (isDynamicColor) colorScheme.error else colorScheme.onBackground) },
    )
}
```

**信息卡 `InfoCard(systemInfo, modifier)`**

```kotlin
Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) { InfoText×3(bottomPadding = 24.dp) + InfoText(bottomPadding = 0.dp) } }
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) { InfoText(bottomPadding = 24.dp) + InfoText(bottomPadding = 0.dp) } }
}
```

`InfoText(icon: ImageVector, title: String, content: String, bottomPadding: Dp = 24.dp)`：

```kotlin
Row(Modifier.fillMaxWidth().padding(bottom = bottomPadding), verticalAlignment = CenterVertically) {
    Icon(icon, title, Modifier.padding(end = 12.dp).size(24.dp), tint = colorScheme.onSurface)
    Column {
        Text(title, fontSize = MiuixTheme.textStyles.headline1.fontSize /* 17sp */, fontWeight = Medium, color = onSurface)
        Text(content, fontSize = MiuixTheme.textStyles.body2.fontSize /* 14sp */, color = onSurfaceVariantSummary, Modifier.padding(top = 2.dp))
    }
}
```

卡 1 四行（图标 24 dp，`SymbolWeights.Medium` 除指纹为 `Regular`）：

| 图标 | `title` 文案键 | 内容字段 |
| --- | --- | --- |
| `Tags` | `home_manager_version` “管理器版本” | `systemInfo.managerVersion` |
| `Processor` | `home_kernel` “内核版本” | `systemInfo.kernelVersion` |
| `PhoneBackupRestore` | `home_device_model` “设备型号” | `systemInfo.deviceModel` |
| `FingerprintFacePassword`（`weight = Regular`） | `home_fingerprint` “系统指纹” | `systemInfo.fingerprint` |

卡 2 两行：

| 图标 | `title` | 内容映射 |
| --- | --- | --- |
| `Security2` | `home_selinux_status` “SELinux 状态” | `"Enforcing"→selinux_status_enforcing`、`"Permissive"→selinux_status_permissive`、`"Disabled"→selinux_status_disabled`、else→`selinux_status_unknown` |
| `Filter` | `home_seccomp_status` “Seccomp 状态” | `-1→seccomp_status_not_supported`、`0→seccomp_status_disabled`、`1→seccomp_status_strict`、`2→seccomp_status_filter`、else→`seccomp_status_unknown` |

**支持链接 `SupportLinks(onOpenUrl, modifier)`**

```kotlin
Card(modifier) {
    ArrowPreference(
        title = stringResource(R.string.home_support_title),        // “支持开发”
        summary = stringResource(R.string.home_support_content),
        startAction = { Icon(MiuixIcons.Symbol.Favorites.toImageVector(weight = SymbolWeights.Medium), stringResource(home_support_title), Modifier.padding(end = 6.dp), tint = onBackground) },
        onClick = { onOpenUrl("https://patreon.com/weishu") },
    )
    ArrowPreference(
        title = stringResource(R.string.home_learn_kernelsu),       // “了解 KernelSU”
        summary = stringResource(R.string.home_click_to_learn_kernelsu),
        startAction = { Icon(MiuixIcons.Symbol.BookCourseSchedule.toImageVector(weight = SymbolWeights.Medium), stringResource(home_learn_kernelsu), Modifier.padding(end = 6.dp), tint = onBackground) },
        onClick = { onOpenUrl(learnMoreUrl) },
    )
}
```
`learnMoreUrl = stringResource(R.string.home_learn_kernelsu_url)` = `https://kernelsu.org/zh_CN/guide/what-is-kernelsu.html`。

**交互汇总**：状态卡点击 → 安装页（`Route.Install`），越狱模式下不响应（`showIndication=false`）；「越狱」按钮 → 启动 `MagicaService` + loading 对话框，30 s 后仍未重启则 Toast `jailbreak_timeout`；更新卡点击 → 下载页或日志对话框；支持链接 → 外部浏览器；重启图标 → 重启菜单。

**状态与数据字段**（`HomeUiState`）：

| 字段 | 含义 |
| --- | --- |
| `kernelVersion: KernelVersion` | 当前内核版本（`.isGKI()` 决定分支 B） |
| `ksuVersion: Int?` | 内核里 KernelSU 版本号，null = 未安装 |
| `managerUAPIVersion: Int` / `kernelUAPIVersion: Int?` | API 版本，用于版本行与兼容判断 |
| `lkmMode: Boolean?` | LKM 模式（true→“LKM”、false→“GKI”、null→不显示） |
| `isLkmBundled` / `isManager` / `isManagerPrBuild` / `isKernelPrBuild` | 内嵌 LKM / 是否管理器 / PR 构建标记 |
| `requiresNewKernel` / `requiresNewManager` | 需要升级提示 |
| `isRootAvailable` | Root 是否可用（`showRootWarning = ksuVersion != null && !isRootAvailable`） |
| `isSafeMode` / `isLateLoadMode` | 安全模式 / 越狱模式 |
| `checkUpdateEnabled` | 是否显示更新卡 |
| `latestVersionInfo: LatestVersionInfo{versionCode, changelog, downloadUrl}` | 最新管理器版本信息 |
| `currentManagerVersionCode: Long` | 当前管理器 versionCode（`hasUpdate` 判定） |
| `systemInfo: SystemInfo{managerVersion, kernelVersion, deviceModel, fingerprint, selinuxStatus: String, seccompStatus: Int}` | 信息卡数据 |
| 派生 `isSELinuxPermissive` | `selinuxStatus == "Permissive"` |
| 派生 `showGkiWarning` | `ksuVersion != null && lkmMode == false` |
| 派生 `showLkmUpdate` | `isManager && lkmMode == true && isLkmBundled && ksuVersion?.toLong() != currentManagerVersionCode && !requiresNewKernel && !requiresNewManager` |
| 派生 `canInstallKernelUpdate` | `lkmMode == true && !isLateLoadMode` |
| 派生 `showCustomLkmBadge` | `lkmMode == true && !isLkmBundled` |
| 派生 `showRootWarning` | `ksuVersion != null && !isRootAvailable` |
| 派生 `showManagerPrBuildWarning` | `isManager && isManagerPrBuild` |
| 派生 `showKernelPrBuildWarning` | `isManager && !isManagerPrBuild && isKernelPrBuild` |
| 派生 `hasUpdate` | `latestVersionInfo.versionCode > currentManagerVersionCode` |

**本屏中文字符串**

| key | 中文 |
| --- | --- |
| `app_name` | KernelSU |
| `home` | 主页 |
| `home_not_installed` | 未安装 |
| `home_click_to_install` | 点击安装 |
| `home_working` | 工作中 |
| `home_working_version` | 版本：%s |
| `home_lkm_update_available` | 内嵌 LKM 有可用更新，点击更新 |
| `home_lkm_custom` | 自定义 |
| `home_unsupported` | 不支持 |
| `home_unsupported_reason` | KernelSU 现在只支持 GKI 内核，但是你可以为 GKI 设备补丁镜像 |
| `home_device_model` | 设备型号 |
| `home_kernel` | 内核版本 |
| `home_manager_version` | 管理器版本 |
| `home_fingerprint` | 系统指纹 |
| `home_selinux_status` | SELinux 状态 |
| `home_seccomp_status` | Seccomp 状态 |
| `selinux_status_enforcing` | 强制执行 |
| `selinux_status_permissive` | 宽容模式 |
| `selinux_status_disabled` | 被禁用 |
| `selinux_status_unknown` | 未知 |
| `seccomp_status_not_supported` | 内核未开启 |
| `seccomp_status_disabled` | 未启用 |
| `seccomp_status_strict` | 严格模式 |
| `seccomp_status_filter` | 过滤模式 |
| `seccomp_status_unknown` | 未知 |
| `home_gki_warning` | 自 v3.0.0 起 GKI 工作模式将仅用于测试环境，我们不建议用于日常使用，也不再提供镜像文件 |
| `home_pr_build_warning` | 当前为 PR 调试构建，请勿在生产环境中使用！ |
| `home_pr_kernel_warning` | 当前内核包含 PR 签名支持，这不是一个生产内核！ |
| `home_jailbreak` | 越狱 |
| `jailbreak_mode` | 越狱模式 |
| `safe_mode` | 安全模式 |
| `jailbreak_timeout` | 越狱可能失败，请检查日志 |
| `grant_root_failed` | 获取 Root 失败！ |
| `new_version_available` | 发现新版本：%s，点击升级！ |
| `require_kernel_version` | 需要更新内核，点击此处安装 |
| `require_kernel_version_gki` | 需要更新内核 |
| `require_manager_version` | 需要更新管理器 |
| `home_support_title` | 支持开发 |
| `home_support_content` | KernelSU 将保持免费开源，向开发者捐赠以表示支持 |
| `home_learn_kernelsu` | 了解 KernelSU |
| `home_click_to_learn_kernelsu` | 了解如何安装 KernelSU 以及如何开发模块 |
| `home_learn_kernelsu_url` | https://kernelsu.org/zh_CN/guide/what-is-kernelsu.html |
| `module_changelog` | 更新日志 |
| `module_update` | 更新 |
| `reboot` | 重启（重启菜单按钮的 contentDescription） |

---

### 2.2 超级用户 `screen/superuser/SuperUserMiuix.kt`（525 行）

入口：`SuperUserPager(navigator, bottomInnerPadding, isCurrentPage)` → `SuperUserPagerMiuix(uiState, actions, bottomInnerPadding)`。
返回栈：pager 第 1 页，无返回键；顶部左侧图标进入 SU 日志（`Route.Sulog`），点击条目进入 App Profile（`Route.AppProfile(uid)`）。

**顶部栏**

```kotlin
val overlap = rememberTopBarOverlap(lazyListState, scrollBehavior)
GlassTopAppBar(
    contentModifier = Modifier.glassSearchBarTransition(searchStatus.shouldExpand(), enableBlur) { 1f }.miuixPageTopBarInsets(),
    defaultWindowInsetsPadding = false,
    expandable = !shouldShowSplitPane(),
    titleAlpha = LocalRailTitleAlpha.current,
    centerObstructionStart = LocalRailCenterObstructionStart.current(),
    backdrop = backdrop,
    progressiveBlur = true,
    title = stringResource(R.string.superuser),          // “超级用户”
    navigationIcon = {
        GlassIconButton(onClick = actions.onOpenSulog) {
            Icon(Modifier.size(28.dp), MiuixIcons.Symbol.Notes.toImageVector(), tint = colorScheme.onSurface,
                 contentDescription = stringResource(R.string.settings_sulog))   // “SU 日志”
        }
    },
    actions = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassSearchButton(searchStatus.label)
            GlassMenuButton(MiuixIcons.Symbol.Sort1.toImageVector(), contentDescription = stringResource(R.string.menu_sort)) { dismiss -> … }
            GlassMenuButton(MiuixIcons.Symbol.MoreCircle.toImageVector(), contentDescription = stringResource(R.string.settings)) { dismiss -> … }
        }
    },
    scrollBehavior = scrollBehavior,
    isContentScrolled = overlap.value,
    backgroundAlpha = { if (overlap.value) 1f else 0f },
)
```

排序菜单（`Sort1`，`menu_sort`“排序”）：
- `GlassPopupItem(sort_by_name, selected = sortConfig.sortType == NAME)`
- `GlassPopupItem(sort_by_package_name, …PACKAGE_NAME)`
- `GlassPopupItem(sort_by_install_time, …INSTALL_TIME)`
- `GlassPopupItem(sort_by_update_time, …UPDATE_TIME)`
- `HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), thickness = 1.5.dp)`
- `GlassPopupItem(sort_reverse, selected = sortConfig.reversed)`

更多菜单（`MoreCircle`，`cd = settings`）：
- `GlassPopupItem(show_system_apps, selected = uiState.showSystemApps)`
- `if (uiState.userIds.size > 1) GlassPopupItem(show_only_primary_user_apps, selected = uiState.showOnlyPrimaryUserApps)`

**内容容器**

```kotlin
val contentPadding = innerPadding.verticalOnly().withContentPadding(extraTop = 6.dp)
ScrollToTopOnChange(lazyListState, uiState.sortConfig, uiState.showSystemApps, uiState.showOnlyPrimaryUserApps, refreshTick.intValue, isBusy = { latestRefreshing.value }) { latestGroupedApps.value }

PullToRefresh(
    modifier = (if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier).padding(innerPadding.horizontalOnly()),
    isRefreshing = uiState.isRefreshing,
    pullToRefreshState = pullToRefreshState,
    onRefresh = { actions.onRefresh(); refreshTick.intValue++ },
    refreshTexts = listOf(refresh_pulling, refresh_release, refresh_refresh, refresh_complete),
    contentPadding = contentPadding,
) {
    LazyColumn(state = lazyListState, modifier = Modifier.fillMaxHeight().scrollEndHaptic().overScrollTopAppBar(scrollBehavior).nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = contentPadding, overscrollEffect = null) {
        items(uiState.groupedApps, key = { it.uid }, contentType = { "group" }) { group -> … }
        item { Spacer(Modifier.height(bottomInnerPadding)) }
    }
}
```

每个 group：

```kotlin
Column {
    GroupItem(group = group, onToggleExpand = { if (group.apps.size > 1) 切换 expandedUids }, onClickPrimary = { actions.onOpenProfile(group) })
    AnimatedVisibility(visible = expanded && group.apps.size > 1,
        enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Column {
            group.apps.forEach { app -> SimpleAppItem(app = app) }
            Spacer(Modifier.height(6.dp))
        }
    }
}
```

**`GroupItem(group, onToggleExpand, onClickPrimary)`**

配色：

```kotlin
val bg        = colorScheme.secondaryContainer.copy(alpha = 0.8f)
val rootBg    = colorScheme.tertiaryContainer.copy(alpha = 0.6f)
val unmountBg = if (isInDarkTheme) Color.White.copy(alpha = 0.4f) else Color.Black.copy(alpha = 0.3f)
val fg        = colorScheme.onSecondaryContainer
val rootFg    = colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
val unmountFg = if (isInDarkTheme) Color.Black.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.8f)
```

标签序列（`StatusMeta(label, bg, fg)`，按顺序渲染）：
1. `group.anyAllowSu` → `"ROOT"`（rootBg / rootFg）
2. `group.shouldUmount` → `"UMOUNT"`（unmountBg / unmountFg）
3. `group.anyCustom` → `"CUSTOM"`（bg / fg）
4. `userId != 0`（`userId = uid / 100000`） → `"USER $userId"`（bg / fg）

卡片：

```kotlin
Card(
    modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp),
    onClick = onClickPrimary,
    onLongPress = if (group.apps.size > 1) onToggleExpand else null,
    showIndication = true,
    insideMargin = PaddingValues(start = 10.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
) {
    Row(verticalAlignment = CenterVertically) {
        AppIconImage(packageInfo = group.primary.packageInfo, label = group.primary.label, modifier = Modifier.padding(end = 10.dp).size(48.dp))
        Column(Modifier.weight(1f)) {
            Text(if (group.apps.size > 1) ownerNameForUid(group.uid) else group.primary.label,
                 Modifier.basicMarquee(), fontWeight = FontWeight(550), color = onSurface, maxLines = 1, softWrap = false)
            Text(if (group.apps.size > 1) stringResource(R.string.group_contains_apps, group.apps.size) else group.primary.displayIdentifier,
                 Modifier.basicMarquee(), fontSize = 12.sp, fontWeight = FontWeight(550), color = onSurfaceVariantSummary, maxLines = 1, softWrap = false)
        }
        if (tags.isNotEmpty()) {
            Column(Modifier.padding(start = 16.dp), horizontalAlignment = End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tags.forEach { tag -> StatusTag(label = tag.label, backgroundColor = tag.bg, contentColor = tag.fg) }
            }
        }
        Image(
            modifier = Modifier.graphicsLayer { if (layoutDirection == Rtl) scaleX = -1f }.padding(start = 8.dp).size(width = 10.dp, height = 16.dp),
            imageVector = MiuixIcons.Symbol.ChevronForward.toImageVector(),
            contentDescription = null,
            colorFilter = ColorFilter.tint(colorScheme.onSurfaceVariantActions),
        )
    }
}
```

- 主标题字号：miuix `Text` 默认（`main` 17 sp）；副标题 12 sp / 550。
- 长按（多 app 组）展开子列表；点击主卡打开 Profile。

**`SimpleAppItem(app: AppInfo, matched: Boolean = false)`**

```kotlin
Row {
    Box(
        Modifier.padding(start = 12.dp).width(6.dp).height(24.dp).align(Alignment.CenterVertically)
            .clip(RoundedCornerShape(16.dp))
            .background(if (matched) colorScheme.primary else colorScheme.primaryContainer)
    )
    Card(Modifier.padding(start = 6.dp, end = 12.dp, bottom = 6.dp)) {
        BasicComponent(
            title = app.label,
            summary = app.displayIdentifier,
            startAction = { AppIconImage(packageInfo = app.packageInfo, label = app.label, Modifier.padding(end = 2.dp).size(40.dp)) },
            insideMargin = PaddingValues(horizontal = 9.dp),
        )
    }
}
```
- 左侧竖条 6×24 dp、圆角 16 dp，是「子应用」的视觉引导线；搜索命中时用 `primary`，否则 `primaryContainer`。

**搜索层**

`searchStatus.SearchPager(onSearchStatusChange, defaultResult = {…}, result = {…})`：

- `defaultResult`（未输入搜索词时，展示「最近安装」）：仅当 `recentlyInstalledResults` 非空才渲染

```kotlin
LazyColumn(state = searchListState, contentPadding = searchPadding, overscrollEffect = null, modifier = Modifier.fillMaxSize()) {
    item {
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.recently_installed),
            fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
    }
    items(recentlyInstalledResults, key = { it.uid }, contentType = { "recent-group" }) { group ->
        Column {
            GroupItem(group, onToggleExpand = {}) { actions.onOpenProfile(group) }
            AnimatedVisibility(visible = group.apps.size > 1, …) { Column { group.apps.forEach { SimpleAppItem(it) }; Spacer(6.dp) } }
        }
    }
}
```

- `result`（有搜索词）：`LazyColumn { item { Spacer(6.dp) }; items(searchResults, key = uid) { … GroupItem + AnimatedVisibility(expanded) { SimpleAppItem(app, matched = group.matchedIdentifiers.contains(app.displayIdentifier)) } } }`
  - `LaunchedEffect(searchResults)` 把「多 app 组」的 uid 预置为全部展开。

**空态/加载态**：本屏无专门空态文案；`PullToRefresh` 的指示器兼作首次加载提示，列表为空时就是空白页（仅顶栏）。

**数据字段**（`SuperUserUiState`）

| 字段 | 含义 |
| --- | --- |
| `isRefreshing` | 下拉刷新中（也用作 `ScrollToTopOnChange.isBusy`） |
| `hasLoaded` | 是否已加载过 |
| `groupedApps: List<GroupedApps>` | 按 uid 分组后的授权应用 |
| `recentlyInstalledResults: List<GroupedApps>` | 搜索层默认页的「最近安装」 |
| `userIds: List<Int>` | 存在的用户 id；`size > 1` 才显示「只显示主用户应用」 |
| `searchStatus: SearchStatus` | 搜索层状态（label / text / EXPANDED|COLLAPSED / DEFAULT|EMPTY|LOAD|SHOW） |
| `searchResults: List<GroupedApps>` | 搜索结果 |
| `showSystemApps` / `showOnlyPrimaryUserApps` | 过滤开关 |
| `sortConfig: AppSortConfig{sortType: AppSortType, reversed: Boolean}` | 排序配置 |
| `error: Throwable?` | 错误（当前 UI 未直接渲染） |

`GroupedApps(uid: Int, apps: List<AppInfo>, primary: AppInfo, anyAllowSu: Boolean, anyCustom: Boolean, shouldUmount: Boolean, ownerName: String? = null, matchedIdentifiers: Set<String> = emptySet())`；`AppInfo{label, displayIdentifier, packageInfo}`。

**本屏中文字符串**

| key | 中文 |
| --- | --- |
| `superuser` | 超级用户 |
| `settings_sulog` | SU 日志 |
| `menu_sort` | 排序 |
| `sort_by_name` | 应用名 |
| `sort_by_package_name` | 包名 |
| `sort_by_install_time` | 安装时间 |
| `sort_by_update_time` | 更新时间 |
| `sort_reverse` | 倒序 |
| `settings` | 设置 |
| `show_system_apps` | 显示系统应用 |
| `show_only_primary_user_apps` | 只显示主用户应用 |
| `recently_installed` | 最近安装 |
| `group_contains_apps` | 包含 %d 个应用 |
| `refresh_pulling` | 下拉刷新 |
| `refresh_release` | 松开刷新 |
| `refresh_refresh` | 正在刷新… |
| `refresh_complete` | 刷新成功 |

---

### 2.3 SU 日志 `screen/sulog/SulogMiuix.kt`（565 行）

入口：`SulogScreen()`（`Route.Sulog`，从 SuperUser 顶栏进入）→ `SulogScreenMiuix(state, actions)`。
返回栈：`GlassTopAppBar` 左侧返回按钮 → `actions.onBack`（`navigator.pop()`）。

**顶部栏**

```kotlin
GlassTopAppBar(
    expandable = !shouldShowSplitPane(),
    contentModifier = Modifier.glassSearchBarTransition(searchStatus.shouldExpand(), enableBlur) { 1f },
    backdrop = backdrop,
    progressiveBlur = true,
    title = stringResource(R.string.settings_sulog),      // “SU 日志”
    navigationIcon = { GlassIconButton(onClick = actions.onBack) { Icon(Modifier.size(28.dp).graphicsLayer{RTL→scaleX=-1f}, ChevronBackward, tint = onSurface) } },
    actions = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassSearchButton(searchStatus.label)
            GlassIconButton(onClick = actions.onCleanFile) {
                Icon(Modifier.size(28.dp), MiuixIcons.Symbol.Delete.toImageVector(), tint = onSurface, contentDescription = stringResource(sulog_clean_title))   // “清空日志”
            }
            GlassMenuButton(MiuixIcons.Symbol.Filter.toImageVector(), contentDescription = stringResource(sulog_filter_title)) {        // “按类型筛选”
                SulogEventFilter.entries.forEach { filter ->
                    GlassPopupItem(text = sulogFilterLabel(filter), selected = filter in state.selectedFilters, onClick = { actions.onToggleFilter(filter) })
                }
            }
        }
    },
    scrollBehavior = scrollBehavior,
    isContentScrolled = overlap.value,
    backgroundAlpha = { if (overlap.value) 1f else 0f },
)
```

- 注意本屏 `contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)`（**不含侧栏 inset**，因为它是独立页）。
- 搜索状态由本屏本地维护（`var searchExpanded by rememberSaveable`），`label = ""`（空 → 组件回退用系统 `search_go`），`resultStatus = if (searchText.isBlank()) DEFAULT else SHOW`。

**内容容器**

```kotlin
val contentPadding = innerPadding.verticalOnly().withContentPadding(extraTop = 6.dp)
PullToRefresh(
    modifier = (if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier).padding(innerPadding.horizontalOnly()),
    isRefreshing = state.isLoading || state.isRefreshing,
    pullToRefreshState = pullToRefreshState,
    onRefresh = actions.onRefresh,
    refreshTexts = …,
    contentPadding = contentPadding,
) {
    ScrollToTopOnChange(listState, state.selectedFilters, state.selectedFilePath) { latestBrowseEntries.value }
    SulogBrowseList(...)
}
```

`SulogBrowseList` 的 `LazyColumn` 顺序：

1. `item { SulogStatusSection(sulogStatus, isSulogEnabled, onEnableSulog) }`
2. `item { Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp)) { GlassDropdownPreference(backdrop = LocalPageBackdrop.current, title = sulog_log_files, items = fileSelector.items, enabled = items.isNotEmpty(), selectedIndex = fileSelector.selectedIndex, onSelectedIndexChange = { index -> files.getOrNull(index)?.let { onSelectFile(it.path) } }) } }`
3. `sulogEntriesSection(entries, errorMessage, onEntryClick)`
4. `item { Spacer(Modifier.height(navigationBars.bottom + captionBar.bottom)) }`

**状态横幅 `SulogStatusSection`**

```kotlin
val showBanner = when (sulogStatus) { "unsupported", "managed", "forced" -> true; "supported" -> !isSulogEnabled; else -> false }
if (!showBanner) return
Row(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
    when (sulogStatus) {
        "unsupported" -> WarningCard(stringResource(R.string.sulog_unsupported_title))        // “不支持 SU 日志”
        "managed"     -> WarningCard(stringResource(R.string.feature_status_managed_summary))  // “此功能由一个模块管理”
        "forced"      -> WarningCard(stringResource(R.string.feature_status_forced_summary))   // “此功能已被启动配置强制指定”
        "supported"   -> WarningCard(
            message = stringResource(R.string.sulog_disabled_title),                            // “SU 日志未启用”
            action = {
                TextButton(
                    text = stringResource(R.string.sulog_enable_action),                        // “启用”
                    onClick = onEnableSulog,
                    minHeight = 28.dp,
                    cornerRadius = 50.dp,
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    colors = ButtonDefaults.textButtonColors(
                        color = if (isDynamicColor) colorScheme.onErrorContainer else colorScheme.error,
                        textColor = colorScheme.onError,
                    ),
                )
            },
        )
        else -> Unit
    }
}
```

**条目卡 `SulogEntryCard(entry, onClick)`**

```kotlin
Card(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
    onClick = onClick, showIndication = true,
    insideMargin = PaddingValues(16.dp),
) {
    Row(verticalAlignment = CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(sulogEntryTitle(entry), Modifier.basicMarquee(), fontWeight = 550, color = onSurface, maxLines = 1, softWrap = false)
            sulogEntryDescription(entry)?.let { Text(it, fontSize = 12.sp, color = onSurfaceVariantSummary, maxLines = 2, overflow = Ellipsis) }
            entry.timestampText?.let { Text(it, Modifier.basicMarquee(), fontSize = 12.sp, fontWeight = 550, color = onSurfaceVariantSummary, maxLines = 1, softWrap = false) }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val colors = listOf(primary to onPrimary, secondaryContainer to onSecondaryContainer, tertiaryContainer to onTertiaryContainer)
                sulogEntrySummaryTags(entry).forEachIndexed { index, tag ->
                    val (bg, fg) = colors.getOrElse(index) { colors.last() }
                    StatusTag(label = tag, backgroundColor = bg, contentColor = fg)
                }
            }
        }
        sulogEntryStatus(entry)?.let {
            Text(it, color = onSurfaceVariantActions, fontSize = 12.sp, fontWeight = 550, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 16.dp))
        }
        Image(Modifier.graphicsLayer{RTL→scaleX=-1f}.padding(start = 8.dp).size(width = 10.dp, height = 16.dp),
              MiuixIcons.Symbol.ChevronForward.toImageVector(), null,
              colorFilter = ColorFilter.tint(onSurfaceVariantActions))
    }
}
```

内容映射（`SulogScreen.kt`）：

| 事件类型 | `sulogEntryTitle` | `sulogEntryDescription` | `sulogEntrySummaryTags` |
| --- | --- | --- | --- |
| `RootExecve` | `fields["comm"]`，无则 `sulog_filter_root_execve` | `fields["argv"]` 或 `fields["file"]` | `comm`、`"PID $pid"`、`"UID $uid"`（非空者） |
| `SuCompat` | `sulog_filter_sucompat` | `argv`/`file` | 同上 |
| `IoctlGrantRoot` | `sulog_filter_ioctl_grant_root` | `argv`/`file` | 同上 |
| `DaemonEvent` | `sulog_filter_daemon_restart` | `"Boot ID: $boot_id"` | `"Restart #$restart"` 或 `"Daemon restarted"` |
| `Dropped` | `"Dropped"` | `"Timestamp: $ts_ns"` | `"$dropped lost"` |
| `Unknown` | `fields["type"]` 首字母大写 + 下划线转空格，否则 `"Unknown"` | `argv`/`file` | `comm`/`PID`/`UID` |

`sulogEntryStatus(entry)`：`fields["retval"]` 转 Int，`0 → "Success"`，否则 `"Exit $retval"`。

**错误/空态 `SulogMessageCard`**

```kotlin
errorMessage != null -> item {
    SulogMessageCard(Modifier.fillParentMaxSize(), title = stringResource(R.string.sulog_failed_to_load), summary = errorMessage)
}
// SulogMessageCard: Box(fill, Center) > Column(CenterHorizontally) {
//   Text(title, 17.sp, 550, onSurfaceVariantSummary, Center)
//   if (summary != null) Text(summary, 14.sp, onSurfaceVariantSummary, maxLines 3, Ellipsis)
// }
```
无条目时列表就只有「状态横幅 + 日志文件下拉」，无额外空态文案。

**详情对话框 `SulogDetailDialog`**

```kotlin
GlassDialog(
    backdrop = LocalPageBackdrop.current, show = show,
    title = sulogEntryTitle(displayEntry), onDismissRequest = onDismiss,
    content = {
        Column {
            SelectionContainer(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(sulogEntryDetailText(displayEntry), fontSize = 14.sp, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.height(12.dp))
            GlassDialogButton(Modifier.fillMaxWidth(), onClick = onDismiss, role = GlassDialogButtonRole.Primary) {
                Text(stringResource(android.R.string.ok), style = MiuixTheme.textStyles.button)
            }
        }
    },
)
```
`sulogEntryDetailText`：把 `entry.fields` 逐条拼成「**key**: value」多行 `AnnotatedString`（key 加粗，条目间 `\n`）。

**交互**：点击条目 → 详情对话框；`Delete` 图标 → 清空当前日志文件（无二次确认）；`Filter` 菜单 → 多选事件类型（选中项在弹窗内显示勾）；下拉刷新 → 重读日志；搜索层 → 过滤 `state.visibleEntries`。

**数据字段**（`SulogScreenState`）

| 字段 | 含义 |
| --- | --- |
| `isLoading` / `isRefreshing` | 加载/刷新中（合并为 `PullToRefresh.isRefreshing`） |
| `sulogStatus: String` | `"unsupported" / "managed" / "forced" / "supported" / 其他` |
| `isSulogEnabled` | SU 日志开关 |
| `searchText` | 搜索词 |
| `selectedFilters: Set<SulogEventFilter>` | 已选类型过滤（`RootExecve`/`SuCompat`/`IoctlGrantRoot`/`DaemonEvent`） |
| `files: List<SulogFile{path, name}>` | 可用日志文件 |
| `selectedFilePath: String?` | 当前文件 |
| `browseEntries: List<SulogEntry>` | 浏览模式条目（受文件过滤影响） |
| `visibleEntries: List<SulogEntry>` | 搜索模式条目 |
| `errorMessage: String?` | 加载错误 |

`SulogEntry{key, timestampText, eventType, fields: Map<String,String>}`；`SulogFileSelector(items: List<String>, selectedIndex: Int)`（`buildSulogFileSelector` 把文件名转显示名，未命中则 index 0）。

**本屏中文字符串**

| key | 中文 |
| --- | --- |
| `settings_sulog` | SU 日志 |
| `sulog_log_files` | 日志文件 |
| `sulog_failed_to_load` | 加载 SU 日志失败 |
| `sulog_disabled_title` | SU 日志未启用 |
| `sulog_unsupported_title` | 不支持 SU 日志 |
| `sulog_enable_action` | 启用 |
| `sulog_filter_title` | 按类型筛选 |
| `sulog_clean_title` | 清空日志 |
| `sulog_filter_root_execve` | Root execve |
| `sulog_filter_sucompat` | Classic SU |
| `sulog_filter_ioctl_grant_root` | Grant Root |
| `sulog_filter_daemon_restart` | Daemon restart |
| `feature_status_managed_summary` | 此功能由一个模块管理 |
| `feature_status_forced_summary` | 此功能已被启动配置强制指定 |
| `refresh_pulling` / `refresh_release` / `refresh_refresh` / `refresh_complete` | 下拉刷新 / 松开刷新 / 正在刷新… / 刷新成功 |

> 注：`sulog_filter_*` 四项在 `values-zh-rCN` 中缺失（仅英文），按英文原文保留；如要本地化可自行补译为「Root 执行 / 传统 SU / 授权 Root / 守护进程重启」。

---

### 2.4 安装 `screen/install/InstallMiuix.kt`（377 行）

入口：`Route.Install`（主页状态卡 / 「点击安装」触发）→ `InstallScreen()` → `InstallScreenMiuix(uiState, actions, snackbarHost)`。
返回栈：顶栏左侧 `ChevronBackward` → `onBack`（`navigator.pop()`）。

**顶部栏与 Scaffold**

```kotlin
@Composable
internal fun InstallScreenMiuix(uiState: InstallUiState, actions: InstallScreenActions, snackbarHost: SnackbarHostState) {
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    Scaffold(
        topBar = {
            GlassTopAppBar(
                expandable = !shouldShowSplitPane(),
                backdrop = backdrop,
                progressiveBlur = true,
                title = stringResource(R.string.install),      // “安装”
                navigationIcon = {
                    GlassIconButton(onClick = actions.onBack) {
                        Icon(Modifier.size(28.dp).graphicsLayer { if (Rtl) scaleX = -1f },
                             MiuixIcons.Symbol.ChevronBackward.toImageVector(), tint = colorScheme.onSurface)
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        popupHost = { },
        snackbarHost = { SnackbarHost(snackbarHost, Modifier.padding(bottom = 20.dp)) },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding -> … }
}
```

**内容容器**

```kotlin
LazyColumn(
    modifier = Modifier.focusRestorer().fillMaxHeight().scrollEndHaptic()
        .overScrollTopAppBar(scrollBehavior).nestedScroll(scrollBehavior.nestedScrollConnection)
        .padding(top = 12.dp).padding(horizontal = 16.dp),
    contentPadding = innerPadding,
    overscrollEffect = null,
) { item { … } }
```
注意本屏 `horizontal = 16.dp`（其它主页面是 12 dp），因为卡片内已有分隔。

单 item 的七段（自上而下）：

**① 安装方式选择卡**

```kotlin
Card(Modifier.fillMaxWidth()) {
    Column {
        uiState.installMethodOptions.forEach { option ->
            val selected = option.javaClass == uiState.installMethod?.javaClass
            Row(
                Modifier.fillMaxWidth().toggleable(value = selected, role = Role.RadioButton, indication = LocalIndication.current),
            ) {
                CheckboxPreference(
                    title = stringResource(option.label),
                    summary = option.summary,
                    checked = selected,
                    onCheckedChange = {
                        when (option) {
                            is InstallMethod.SelectFile   -> actions.onSelectBootImage()
                            is InstallMethod.DownloadFile -> actions.onDownloadFile()
                            else                          -> actions.onSelected?(option)
                        }
                    },
                )
            }
        }
    }
}
```

`installMethodOptions` 由 `InstallScreen.kt:80-87` 组装（顺序固定）：

| `InstallMethod` | `label` 文案键 | 中文 | `summary` |
| --- | --- | --- | --- |
| `SelectFile` | `select_file` | 选择文件并修补 | GKI：`select_file_tip(defaultPartition)` = “建议选择 %1$s 分区镜像”；非 GKI：`select_file_tip_nogki` = “请选择要修补的 GKI 设备镜像文件” |
| `DownloadFile` | `download_file` | 下载文件并修补 | `download_dialog_msg` = “完整 OTA 镜像或 factory 镜像” |
| `DirectInstall`（仅 `rootAvailable` 时加入） | `direct_install` | 直接安装（推荐） | 无 |
| `DirectInstallToInactiveSlot`（仅 `isAbDevice` 时加入） | `install_inactive_slot` | 安装到未使用的槽位（OTA 后） | 无 |

- `DirectInstallToInactiveSlot` 点击时先弹确认框：`rememberConfirmDialog(android.R.string.dialog_alert_title, install_inactive_slot_warning)`，正文为“将在重启后强制切换到另一个槽位！注意只能在 OTA 更新完成后的重启之前使用”。

**② 分区选择（`AnimatedVisibility(canSelectPartition)`）**

```kotlin
Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
    GlassDropdownPreference(
        backdrop = LocalPageBackdrop.current,
        items = if (isDownload) uiState.remoteDisplayPartitions else uiState.displayPartitions,
        selectedIndex = if (isDownload) uiState.remotePartitionSelectionIndex else uiState.partitionSelectionIndex,
        title = if (isDownload) stringResource(R.string.install_select_partition)                      // “选择分区”
                else "${stringResource(R.string.install_select_partition)} (${uiState.slotSuffix})",   // “选择分区 (_a)”
        startAction = { Icon(MiuixIcons.Symbol.ConvertFile.toImageVector(), null, Modifier.padding(end = 12.dp), tint = colorScheme.onSurface) },
        onSelectedIndexChange = actions.onSelectPartition,
    )
}
```

**③ 原厂备份开关（`AnimatedVisibility(canForceBackup)`）**

```kotlin
Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
    CheckboxPreference(
        title = stringResource(R.string.install_force_backup),           // “备份为原厂镜像”
        summary = stringResource(R.string.install_force_backup_summary), // “请确保你选择的 boot 镜像是原厂镜像”
        checked = uiState.forceBackup,
        onCheckedChange = actions.onSelectForceBackup,
    )
}
```

**④ 本地 LKM 选择卡**

```kotlin
Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
    BasicComponent(
        title = stringResource(R.string.install_upload_lkm_file),        // “使用本地 LKM 文件”
        summary = if (uiState.lkmSelection is LkmSelection.LkmUri)
            stringResource(R.string.selected_lkm, lastPathSegment ?: "(file)")   // “已选择的 LKM：%s”
        else null,
        onClick = actions.onUploadLkm,
        startAction = { Icon(MiuixIcons.Symbol.MoveFile.toImageVector(), null, Modifier.padding(end = 12.dp), tint = colorScheme.onSurface) },
        endActions = {
            if (selected) IconButton(onClick = actions.onClearLkm) { Icon(MiuixIcons.Symbol.Close1.toImageVector(), null, Modifier.size(16.dp), tint = colorScheme.onSurfaceVariantActions, contentDescription = stringResource(android.R.string.cancel)) }
            else Icon(Modifier.size(width = 10.dp, height = 16.dp).graphicsLayer { if (Rtl) scaleX = -1f }, MiuixIcons.Symbol.ChevronForward.toImageVector(), null, tint = colorScheme.onSurfaceVariantActions)
        },
    )
}
```
若选到非 `.ko` 文件，Toast `install_only_support_ko_file`（“仅支持选择 .ko 文件”）。

**⑤ 高级选项卡（可折叠）**

```kotlin
Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
    BasicComponent(
        title = stringResource(R.string.advanced_options),             // “高级选项”
        onClick = actions.onAdvancedOptionsClicked,
        endActions = {
            Icon(
                if (uiState.advancedOptionsShown) MiuixIcons.Symbol.ExpandLess.toImageVector() else MiuixIcons.Symbol.ExpandMore1.toImageVector(),
                contentDescription = stringResource(R.string.expand),     // “展开”
                modifier = Modifier.size(16.dp), tint = colorScheme.onSurfaceVariantActions,
            )
        },
    )
    AnimatedVisibility(uiState.advancedOptionsShown, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Column {
            CheckboxPreference(stringResource(R.string.allow_shell), stringResource(R.string.allow_shell_summary), checked = uiState.allowShell, onCheckedChange = actions.onSelectAllowShell)
            CheckboxPreference(stringResource(R.string.enable_adb), stringResource(R.string.enable_adb_summary), checked = uiState.enableAdb, onCheckedChange = actions.onSelectEnableAdb)
        }
    }
}
```

**⑥ 下一步按钮**

```kotlin
TextButton(
    text = stringResource(R.string.install_next),                     // “下一步”
    onClick = actions.onNext,
    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    enabled = uiState.installMethod != null,
    colors = ButtonDefaults.textButtonColorsPrimary(),
)
```

**⑦ 底部留白**：`Spacer(Modifier.height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + WindowInsets.captionBar.asPaddingValues().calculateBottomPadding()))`。

**加载/错误态**：`SnackbarHost` 承载探测镜像失败（`download_probe_failed` “探测镜像失败：%1$s”）与“镜像中未找到 boot、init_boot 或 vendor_boot 分区”（`download_no_boot_partition`）；下载 URL 输入由 `download_dialog_title`（“输入链接”）对话框承担（Material 侧完整实现，Miuix 用 `GlassTextField` 同一布局）。

**数据字段**（`InstallUiState`）

| 字段 | 含义 |
| --- | --- |
| `installMethod: InstallMethod?` | 当前安装方式 |
| `installMethodOptions: List<InstallMethod>` | 渲染顺序（见上表） |
| `lkmSelection: LkmSelection` | 本地 LKM 选择（`LkmUri(uri)` / 空） |
| `partitionSelectionIndex` / `displayPartitions: List<String>` | 本地镜像分区 |
| `remotePartitionSelectionIndex` / `remoteDisplayPartitions` | 远程镜像分区 |
| `currentKmi: String` | 本机 KMI（用于 `ChooseKmiDialogMiuix` 默认值） |
| `slotSuffix: String` | “_a”/“_b” |
| `canSelectPartition` | 是否显示分区选择 |
| `advancedOptionsShown` / `allowShell` / `enableAdb` | 高级选项 |
| `forceBackup` / `canForceBackup` | 原厂备份 |

`sealed class InstallMethod`：`SelectFile(uri: Uri? = null, label = R.string.select_file, summary: String?)`、`DownloadFile(url: String? = null, partition: String? = null, label = R.string.download_file, summary: String?)`、`DirectInstall`（label `direct_install`）、`DirectInstallToInactiveSlot`（label `install_inactive_slot`）。

**本屏中文字符串**

| key | 中文 |
| --- | --- |
| `install` | 安装 |
| `direct_install` | 直接安装（推荐） |
| `select_file` | 选择文件并修补 |
| `download_file` | 下载文件并修补 |
| `install_inactive_slot` | 安装到未使用的槽位（OTA 后） |
| `install_inactive_slot_warning` | 将在重启后强制切换到另一个槽位！注意只能在 OTA 更新完成后的重启之前使用 |
| `select_file_tip` | 建议选择 %1$s 分区镜像 |
| `select_file_tip_nogki` | 请选择要修补的 GKI 设备镜像文件 |
| `download_dialog_msg` | 完整 OTA 镜像或 factory 镜像 |
| `download_dialog_title` | 输入链接 |
| `download_no_boot_partition` | 镜像中未找到 boot、init_boot 或 vendor_boot 分区 |
| `download_probe_failed` | 探测镜像失败：%1$s |
| `install_select_partition` | 选择分区 |
| `install_force_backup` | 备份为原厂镜像 |
| `install_force_backup_summary` | 请确保你选择的 boot 镜像是原厂镜像 |
| `install_upload_lkm_file` | 使用本地 LKM 文件 |
| `selected_lkm` | 已选择的 LKM：%s |
| `install_only_support_ko_file` | 仅支持选择 .ko 文件 |
| `advanced_options` | 高级选项 |
| `expand` | 展开 |
| `allow_shell` | 总是给 shell 授予 Root 权限 |
| `allow_shell_summary` | 总是允许 adb shell 调用 SU 命令，非必要请勿开启！ |
| `enable_adb` | 启动时强制启用 ADB 调试 |
| `enable_adb_summary` | 强制允许 USB 调试并取消 adb 认证，非必要请勿开启！ |
| `install_next` | 下一步 |
| `select_kmi` | 选择 KMI |
| `current_kmi` | 本设备 KMI 版本：%s |
| `current_device_kmi` | 当前设备的 KMI |
| `confirm` | 确认 |

---

### 2.5 模块 `screen/module/ModuleMiuix.kt`（1018 行）

入口：`ModulePager(bottomInnerPadding, isCurrentPage, moduleViewModel)` → `ModulePagerMiuix(uiState, confirmDialogState, moduleEvent, actions, bottomInnerPadding)`。
返回栈：pager 第 2 页。顶部左侧图标进入模块仓库（`Route.ModuleRepo`）；FAB 进入文件选择 → `Route.Flash` 或 `Route.ScriptRun`；action 按钮 → `Route.ExecuteModuleAction`；WebUI → `WebUIActivity`。

**顶部栏**

```kotlin
val overlap = rememberTopBarOverlap(listState, scrollBehavior, !uiState.magiskInstalled && uiState.moduleList.isNotEmpty())
GlassTopAppBar(
    contentModifier = Modifier.glassSearchBarTransition(searchStatus.shouldExpand(), enableBlur) { 1f }.miuixPageTopBarInsets(),
    defaultWindowInsetsPadding = false,
    expandable = !shouldShowSplitPane(),
    titleAlpha = LocalRailTitleAlpha.current,
    centerObstructionStart = LocalRailCenterObstructionStart.current(),
    backdrop = backdrop,
    progressiveBlur = true,
    title = stringResource(R.string.module),        // “模块”
    isContentScrolled = overlap.value,
    backgroundAlpha = { if (overlap.value) 1f else 0f },
    actions = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!uiState.magiskInstalled) GlassSearchButton(searchStatus.label)
            GlassMenuButton(MiuixIcons.Symbol.Sort1.toImageVector(), contentDescription = stringResource(R.string.menu_sort)) { dismiss ->
                GlassPopupItem(module_sort_action_first, selected = uiState.sortActionFirst)
                GlassPopupItem(module_sort_enabled_first, selected = uiState.sortEnabledFirst)
            }
        }
    },
    navigationIcon = {
        GlassIconButton(onClick = { navigator.push(Route.ModuleRepo) }) {
            Icon(Modifier.size(28.dp), MiuixIcons.Symbol.Download.toImageVector(), tint = colorScheme.onSurface)
        }
    },
    scrollBehavior = scrollBehavior,
)
```
- `Download` 图标即「模块仓库」入口（无独立文案，contentDescription 为空）。

**Magisk 冲突终态**

```kotlin
if (uiState.magiskInstalled) {
    Box(
        Modifier.windowInsetsPadding(miuixPageHorizontalInsets()).fillMaxSize()
            .overScrollTopAppBar(scrollBehavior).nestedScroll(scrollBehavior.nestedScrollConnection)
            .verticalScroll(rememberScrollState(), overscrollEffect = null).padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.module_magisk_conflict), textAlign = TextAlign.Center)   // “因与 Magisk 有冲突，所有模块不可用！”
    }
    return
}
```
此时无搜索按钮、无 FAB、无列表。

**列容器与 FAB**

```kotlin
val contentPadding = innerPadding.verticalOnly().withContentPadding(
    extraTop = 6.dp,
    bottom = bottomInnerPadding + GlassFloatingActionButtonDefaults.Size + 20.dp + 12.dp,
)

if (uiState.moduleList.isEmpty()) {
    Box(Modifier.fillMaxSize().padding(contentPadding), contentAlignment = Alignment.Center) {
        if (uiState.hasLoaded) Text(stringResource(R.string.module_empty), textAlign = TextAlign.Center, color = Color.Gray)   // “没有安装模块”
    }
}

if (installButtonVisible /* !(isSafeMode || magiskInstalled) */) {
    GlassFloatingActionButton(
        backdrop = backdrop,
        modifier = Modifier.padding(bottom = bottomInnerPadding + 20.dp, end = 20.dp).align(Alignment.BottomEnd),
    ) { Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.module_install), Modifier.size(28.dp), tint = colorScheme.onPrimary) }
}
```
- FAB 底部偏移 = `bottomInnerPadding + 20.dp`，右侧 20 dp；内容留白再多 12 dp 避免遮挡最后一张卡。
- 点 FAB → `ActivityResultContracts.GetContent` 受限的 `ACTION_GET_CONTENT`（`type = "application/zip"`、`EXTRA_ALLOW_MULTIPLE = true`）。
  - 单选 → `ScriptRepository.peekOneshot(uri)`：是一次性脚本则 `Route.ScriptRun(arg, offerInstall = true, displayName = script.name)`，否则 `Route.Flash(FlashIt.FlashModules(listOf(uri)))`。
  - 多选 → 确认框（标题 `module`，正文 `module_install_prompt_with_name`，逐行编号）→ `Route.Flash(FlashIt.FlashModules(uris))`。

**列表项 `ModuleItem`（本屏最复杂组件）**

```kotlin
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ModuleItem(
    module: Module,
    updateUrl: String,
    onUndoUninstall: () -> Unit,
    onUninstall: () -> Unit,
    onCheckChanged: (Boolean) -> Unit,
    onUpdate: () -> Unit,
    onExecuteAction: () -> Unit,
    onAddActionShortcut: (ShortcutType) -> Unit,
    onOpenWebUi: () -> Unit,
)
```

配色与文本修饰：

```kotlin
val secondaryContainer = colorScheme.secondaryContainer.copy(alpha = 0.8f)
val actionIconTint      = colorScheme.onSurface.copy(alpha = if (isInDarkTheme()) 0.7f else 0.9f)
val updateBg            = colorScheme.tertiaryContainer.copy(alpha = 0.6f)
val updateTint          = colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
val textDecoration      = if (module.remove) TextDecoration.LineThrough else null
```

卡片与标题区：

```kotlin
Card(
    modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp),
    insideMargin = PaddingValues(16.dp),
    onClick = if (hasDescription) ({ expanded = !expanded }) else null,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 4.dp)) {
            // SubcomposeLayout：名字 +（metamodule 时）META 徽标
            Text(module.name, fontSize = 17.sp, fontWeight = FontWeight(550), color = onSurface, textDecoration = textDecoration)
            // META 徽标：12.sp / updateTint / clip(RoundedCornerShape(6.dp)).background(updateBg).padding(horizontal = 6.dp, vertical = 2.dp)
            //            / FontWeight(750) / maxLines = 1，位置 = 名字最后一行 getLineRight(last) + 6.dp，垂直居中
            Text("${stringResource(R.string.module_version)}: ${module.version}", fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp), fontWeight = FontWeight(550), color = onSurfaceVariantSummary, textDecoration = textDecoration)
            Text("${stringResource(R.string.module_author)}: ${module.author}", fontSize = 12.sp, modifier = Modifier.padding(bottom = 1.dp), fontWeight = FontWeight(550), color = onSurfaceVariantSummary, textDecoration = textDecoration)
            preinitWarning()?.let { Text(it, fontSize = 12.sp, modifier = Modifier.padding(bottom = 1.dp), fontWeight = FontWeight(550), color = colorScheme.error) }
            }
        Switch(enabled = !module.update, checked = module.enabled, onCheckedChange = { if (it != module.enabled) onCheckChanged(it) })
    }
    ExpandableDescriptionText(
        text = module.description, expanded = expanded,
        maxLinesLimit = LocalModuleDescriptionMaxLines.current,          // 默认 4
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        fontSize = 14.sp, color = onSurfaceVariantSummary, textDecoration = textDecoration,
    )
    HorizontalDivider(Modifier.padding(vertical = 8.dp), thickness = 0.5.dp, color = outline.copy(alpha = 0.5f))
    …底行动作区…
}
```

`preinitWarning()` 文案（`color = error`，12 sp）：
- `module_preinit_no_space` “preinit 未生效：/metadata 空间不足”
- `module_preinit_error` “preinit 未生效：preinit 目录无效”
- `module_preinit_bootloop` “多次启动失败，preinit 已停用”
- `module_preinit_unsupported` “preinit 未生效：当前内核不支持”

底行动作区（可执行/WebUI 胶囊 + 更新 + 卸载/撤销）：

```kotlin
Row(verticalAlignment = CenterVertically) {
    AnimatedVisibility(module.enabled && !module.remove && !module.update, enter = fadeIn(), exit = fadeOut()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (module.hasActionScript) {
                Row(
                    Modifier.heightIn(min = 35.dp).widthIn(min = 35.dp).clip(CircleShape).background(secondaryContainer)
                        .combinedClickable(onClick = onExecuteAction, onLongClick = { onAddActionShortcut(ShortcutType.Action) })
                        .padding(start = if (!hasWebUi && !hasUpdate) 6.dp else 0.dp, end = if (!hasWebUi && !hasUpdate) 8.dp else 0.dp),
                    verticalAlignment = CenterVertically,
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.action), Modifier.size(24.dp), tint = actionIconTint)   // “执行”
                    if (!hasWebUi && !hasUpdate) Text(stringResource(R.string.action), Modifier.padding(start = 3.dp, end = 4.dp), fontSize = 15.sp, fontWeight = Medium)
                }
            }
            if (module.hasWebUi) {
                Row(
                    Modifier.heightIn(min = 35.dp).widthIn(min = 35.dp).clip(CircleShape).background(secondaryContainer)
                        .combinedClickable(onClick = onOpenWebUi, onLongClick = { onAddActionShortcut(ShortcutType.WebUI) })
                        .padding(horizontal = if (!hasActionScript && !hasUpdate) 10.dp else 0.dp),
                    verticalAlignment = CenterVertically,
                ) {
                    Icon(Icons.Rounded.Code, contentDescription = stringResource(R.string.open), Modifier.size(22.dp), tint = actionIconTint)      // “打开”
                    if (!hasActionScript && !hasUpdate) Text(stringResource(R.string.open), Modifier.padding(start = 4.dp, end = 2.dp), fontSize = 15.sp)
                }
            }
        }
    }
    Spacer(Modifier.weight(1f))
    AnimatedVisibility(hasUpdate) {
        IconButton(
            onClick = onUpdate, enabled = !module.remove,
            modifier = Modifier.padding(end = 8.dp),
            backgroundColor = updateBg, minHeight = 35.dp, minWidth = 35.dp,
        ) {
            Row(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = CenterVertically) {
                Icon(MiuixIcons.Symbol.UploadCloud.toImageVector(), contentDescription = stringResource(R.string.module_update), Modifier.size(20.dp), tint = updateTint)  // “更新”
                Text(stringResource(R.string.module_update), Modifier.padding(start = 4.dp, end = 3.dp), fontSize = 15.sp, color = updateTint, fontWeight = Medium)
            }
        }
    }
    IconButton(
        onClick = if (module.remove) onUndoUninstall else onUninstall,
        modifier = Modifier, minHeight = 35.dp, minWidth = 35.dp,
        backgroundColor = if (module.remove) secondaryContainer.copy(alpha = 0.8f) else secondaryContainer,
    ) {
        Row(Modifier.padding(horizontal = animateDpAsState(if (!hasUpdate) 10.dp else 0.dp, tween(300)).value)) {
            Icon(if (module.remove) MiuixIcons.Symbol.Undo.toImageVector() else MiuixIcons.Symbol.Delete.toImageVector(), null, Modifier.size(20.dp), tint = actionIconTint)
            AnimatedVisibility(!hasUpdate, enter = expandHorizontally(), exit = shrinkHorizontally()) {
                Text(if (module.remove) stringResource(R.string.undo) else stringResource(R.string.uninstall), Modifier.padding(start = 4.dp, end = 3.dp), fontSize = 15.sp)   // “撤销”/“卸载”
            }
        }
    }
}
```

布局规则（复刻关键）：
- 有更新时，卸载按钮收窄成只显示 20 dp 图标（`horizontal` padding 动画 10 dp → 0 dp，`tween(300)`），文字同时 `shrinkHorizontally` 隐藏。
- 只有「动作脚本/WebUI 都没有更新按钮也没有」时才给文字标签，否则胶囊退化为纯图标圆钮（35 × 35 dp，`CircleShape`）。
- `Switch` 在有更新时 `enabled = false`；`module.remove` 时文字加删除线。

**长按菜单（`ModuleShortcutDialog`）**

```kotlin
GlassDialog(
    backdrop = LocalPageBackdrop.current,
    show = show,
    title = stringResource(R.string.module_shortcut_title),          // “创建快捷方式”
    onDismissRequest = onDismissRequest,
    content = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = CenterHorizontally) {
            Box(Modifier.padding(vertical = 16.dp).size(100.dp).clip(RoundedCornerShape(25.dp))) {
                // 预览：iconUri 非默认 → Image(uri)；否则白底 + ic_launcher_foreground 以 FixedScale(1.5f)
            }
            Row {
                GlassDialogButton(onClick = onPickShortcutIcon, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.module_shortcut_icon_pick), style = MiuixTheme.textStyles.button)    // “选择自定义图标”
                }
                AnimatedVisibility(iconUri != default) { GlassIconButton(onClick = …reset…) { Icon(MiuixIcons.Symbol.Undo.toImageVector(), null, Modifier.size(20.dp)) } }
            }
            GlassTextField(state = shortcutState.nameField, label = stringResource(R.string.module_shortcut_name_label))   // “快捷方式名称”
            if (shortcutState.hasExistingShortcut) GlassDialogButton(onClick = onDeleteShortcut, fillMaxWidth) { Text(module_shortcut_delete, style = textStyles.button) }
            GlassDialogButton(onClick = copyShortcutUrl, fillMaxWidth) { Text(module_shortcut_copy_scheme, style = textStyles.button) }  // “复制 URL Scheme”
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(onClick = onDismissRequest, Modifier.weight(1f)) { Text(android.R.string.cancel, style = textStyles.button) }
                GlassDialogButton(onClick = onConfirmShortcut, Modifier.weight(1f), role = GlassDialogButtonRole.Primary) {
                    Text(if (hasExistingShortcut) stringResource(R.string.module_update) else stringResource(android.R.string.ok), style = textStyles.button)
                }
            }
        }
    },
)
```
Toast 反馈：`module_shortcut_scheme_copied`（“已复制 URL Scheme”）、`module_shortcut_created`（“已在桌面创建快捷方式”）、`module_shortcut_updated`（“快捷方式已更新”）、`module_shortcut_not_supported`（“启动器不支持桌面快捷方式”）、`module_shortcut_permission_tip_xiaomi / _oppo / _default`。

**事件与 Snackbar**

```kotlin
ModuleEffect.Toast     -> Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
ModuleEffect.SnackBar  -> {
    snackbarJob?.cancel(); snackbarHostState.newestSnackbarData()?.dismiss()
    snackbarJob = scope.launch {
        val result = snackbarHostState.showSnackbar(
            message = message,
            actionLabel = if (isSoftRebootPreferred()) stringResource(R.string.reboot_soft) else stringResource(R.string.reboot),   // “软重启”/“重启”
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) reboot(if (isSoftRebootPreferred()) "soft_reboot" else "")
    }
}
```

**确认对话框**：所有 卸载 / 更新 / 多选安装 都走统一 `ModuleConfirmDialogState(request, title, content?, markdown, html, restricted, confirm?, dismiss?)` → `rememberConfirmDialog(...).showConfirm(...)` → `GlassConfirmDialog`。
- 卸载：`module_uninstall_confirm`；元模块用 `metamodule_uninstall_confirm`（更长警告）。
- 更新：标题 `module_changelog`，正文为 markdown 更新日志，确认按钮 `module_update`。
- 更新的下载经 `download(url, fileName, expected)`（仓库来源带 size + SHA-256 校验）；失败 Toast 对应 `module_repo_download_verify_failed` / `module_repo_download_url_blocked`。
- 安全模式/冲突时不允许装：Toast `safe_mode_module_disabled`（“处于安全模式下，禁止安装模块”）或 `module_magisk_conflict`。

**数据字段**（`ModuleUiState`）

| 字段 | 含义 |
| --- | --- |
| `isRefreshing` / `hasLoaded` | 刷新/是否加载过（`hasLoaded` 控制空态文案） |
| `modules: List<Module>` / `moduleList: List<Module>` | 原始/排序过滤后的模块列表 |
| `updateInfo: Map<String, ModuleUpdateInfo>` | id → {downloadUrl, …}，`downloadUrl.isNotBlank()` 即“有更新” |
| `searchStatus` / `searchResults` | 搜索层 |
| `sortEnabledFirst` / `sortActionFirst` | 排序开关（菜单两项） |
| `checkModuleUpdate` | 是否检查模块更新 |
| `isSafeMode` / `magiskInstalled` | 决定 FAB 是否出现、是否整屏被 Magisk 提示替换 |
| `confirmDialogState: ModuleConfirmDialogState?` | 待确认对话框 |
| 派生 `installButtonVisible` | `!(isSafeMode \|\| magiskInstalled)` |

`Module{id, name, version, author, description, enabled, update, remove, hasWebUi, hasActionScript, metamodule, …}`。

**本屏中文字符串**

| key | 中文 |
| --- | --- |
| `module` | 模块 |
| `module_empty` | 没有安装模块 |
| `module_magisk_conflict` | 因与 Magisk 有冲突，所有模块不可用！ |
| `menu_sort` | 排序 |
| `module_sort_action_first` | 可执行优先 |
| `module_sort_enabled_first` | 已启用优先 |
| `module_install` | 安装 |
| `module_version` | 版本 |
| `module_author` | 作者 |
| `module_update` | 更新 |
| `module_changelog` | 更新日志 |
| `uninstall` | 卸载 |
| `undo` | 撤销 |
| `action` | 执行 |
| `open` | 打开 |
| `module_uninstall_confirm` | 确定要卸载模块 %s 吗？ |
| `metamodule_uninstall_confirm` | 确定要卸载模块 %s 吗？此操作将影响所有模块，并且元模块提供的某些功能（如挂载）将不再工作 |
| `module_uninstall_success` | %s 已卸载 |
| `module_uninstall_failed` | 卸载失败：%s |
| `module_undo_uninstall_success` | 成功撤销卸载 %s |
| `module_undo_uninstall_failed` | 撤销卸载 %s 失败 |
| `module_failed_to_enable` | 无法启用模块：%s |
| `module_failed_to_disable` | 无法禁用模块：%s |
| `module_preinit_no_space` | preinit 未生效：/metadata 空间不足 |
| `module_preinit_error` | preinit 未生效：preinit 目录无效 |
| `module_preinit_bootloop` | 多次启动失败，preinit 已停用 |
| `module_preinit_unsupported` | preinit 未生效：当前内核不支持 |
| `safe_mode_module_disabled` | 处于安全模式下，禁止安装模块 |
| `module_install_prompt_with_name` | 将安装以下模块：%1$s |
| `module_downloading` | 正在下载模块：%s |
| `module_start_downloading` | 开始下载：%s |
| `reboot` / `reboot_soft` | 重启 / 软重启 |
| `reboot_to_apply` | 重启生效 |
| `no_such_module` | 模块 %s 不存在 |
| `module_unavailable` | 模块 %s 被禁用，待更新或待卸载 |
| `module_action_success` | 模块 action 执行成功。 |
| `module_shortcut_title` | 创建快捷方式 |
| `module_shortcut_name_label` | 快捷方式名称 |
| `module_shortcut_icon_pick` | 选择自定义图标 |
| `module_shortcut_delete` | 删除快捷方式 |
| `module_shortcut_copy_scheme` | 复制 URL Scheme |
| `module_shortcut_scheme_copied` | 已复制 URL Scheme |
| `module_shortcut_not_supported` | 启动器不支持桌面快捷方式 |
| `module_shortcut_created` | 已在桌面创建快捷方式 |
| `module_shortcut_updated` | 快捷方式已更新 |
| `module_shortcut_permission_tip_xiaomi` | 请在 Xiaomi 设置中为本应用启用「桌面快捷方式」权限 |
| `module_shortcut_permission_tip_oppo` | 请在 OPPO 设置中启用「创建桌面快捷方式」权限 |
| `module_shortcut_permission_tip_default` | 若创建快捷方式失败，请在系统设置中为本应用启用桌面快捷方式权限 |
| `settings_module_description_max_lines_summary` | 超过此行数的模块介绍将自动折叠，点击卡片可展开全文 |
| `processing` | 处理中… |

---

### 2.6 模块仓库 `screen/modulerepo/ModuleRepoMiuix.kt`（1363 行）

入口：`Route.ModuleRepo`（模块页顶栏 `Download` 图标）→ `ModuleRepoScreen()` → `ModuleRepoScreenMiuix(state, actions)`；详情 `Route.ModuleRepoDetail(module)` → `ModuleRepoDetailScreenMiuix(state, actions)`。
返回栈：浏览页与详情页都有 `ChevronBackward`。

#### 2.6.1 浏览页

**顶部栏**

```kotlin
GlassTopAppBar(
    expandable = !shouldShowSplitPane(),
    contentModifier = Modifier.glassSearchBarTransition(searchStatus.shouldExpand(), enableBlur) { 1f },
    backdrop = rememberBlurBackdrop(LocalEnableBlur.current),
    progressiveBlur = true,
    title = stringResource(R.string.module_repos),          // “模块仓库”
    actions = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassSearchButton(searchStatus.label)
            GlassMenuButton(MiuixIcons.Symbol.Sort1.toImageVector(), contentDescription = stringResource(R.string.menu_sort)) { dismiss ->
                GlassPopupItem(module_repos_sort_updated, selected = sortOrder == UPDATED)
                GlassPopupItem(module_repos_sort_name,    selected = sortOrder == NAME)
                GlassPopupItem(module_repos_sort_stars,   selected = sortOrder == STARS)
            }
        }
    },
    navigationIcon = {
        GlassIconButton(onClick = onBack) {
            Icon(Modifier.size(28.dp).graphicsLayer { if (Rtl) scaleX = -1f }, MiuixIcons.Symbol.ChevronBackward.toImageVector(), tint = colorScheme.onSurface, contentDescription = null)
        }
    },
    scrollBehavior = MiuixScrollBehavior(),
    isContentScrolled = overlap.value,
    backgroundAlpha = { if (overlap.value) 1f else 0f },
)
```

**空/加载态**

```kotlin
browsePadding = innerPadding.verticalOnly().withContentPadding(extraTop = 6.dp, bottom = 0.dp)
emptyPadding  = innerPadding.verticalOnly().withContentPadding(bottom = 0.dp)

Box(
    Modifier.fillMaxSize().overScrollTopAppBar(scrollBehavior).nestedScroll(scrollBehavior.nestedScrollConnection)
        .verticalScroll(rememberScrollState(), overscrollEffect = null).padding(emptyPadding),
    contentAlignment = Alignment.Center,
) {
    if (emptyMessage != null) {
        Column(horizontalAlignment = CenterHorizontally) {
            Text(emptyMessage, color = onSurfaceVariantSummary, fontSize = 16.sp)
            Spacer(Modifier.height(12.dp))
            TextButton(stringResource(R.string.network_retry), onClick = actions.onRefresh, modifier = Modifier.padding(horizontal = 24.dp).fillMaxWidth())  // “重试”
        }
    } else if (pullToRefreshState.refreshState == RefreshState.Idle) {
        InfiniteProgressIndicator()
    }
}
```

`emptyMessage` 优先级（`ModuleRepoUiState.emptyStateMessage`）：
1. `UnsupportedSchemaException` → `module_repo_unsupported_schema`（“模块仓库使用了更新的数据格式，请更新 KernelSU 管理器”）
2. `offline` → `network_offline`（“未连接到网络”）
3. `error != null` → `module_repo_load_failed`（“加载模块仓库失败”）
4. `hasLoaded` → `module_repo_empty`（“暂无模块”）
5. 否则 null（显示进度圈）

**列表项（仓库卡）**

```kotlin
Card(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
    insideMargin = PaddingValues(16.dp),
    showIndication = true,
    onClick = { onOpenRepoDetail(module) },
) {
    Column {
        Row(verticalAlignment = CenterVertically) {
            RepoModuleIcon(iconLoader, module.iconUrl, Modifier.padding(end = 6.dp), size = 20.dp)
            Text(module.moduleName, fontSize = 17.sp, fontWeight = FontWeight(550), color = onSurface, maxLines = 1, overflow = Ellipsis, modifier = Modifier.weight(1f, fill = false))
            RepoBadgesMiuix(metamodule = module.metamodule, isScript = module.script, installState = …)
        }
        Text("ID: ${module.moduleId}", fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp), fontWeight = FontWeight(550), color = onSurfaceVariantSummary)
        Text("${stringResource(R.string.module_author)}: ${module.authors}", fontSize = 12.sp, modifier = Modifier.padding(bottom = 1.dp), fontWeight = FontWeight(550), color = onSurfaceVariantSummary)
        if (module.summary.isNotEmpty()) RepoSummaryText(module, onModuleClick = { onOpenRepoDetail(module) })
        HorizontalDivider(Modifier.padding(vertical = 8.dp), thickness = 0.5.dp, color = outline.copy(alpha = 0.5f))
        Row(verticalAlignment = CenterVertically) {
            Text(module.latestVersion, fontSize = 12.sp, color = onSurfaceVariantSummary, maxLines = 1, overflow = Ellipsis)
            RepoStarsMiuix(module.stars, Modifier.padding(start = 12.dp))
            Spacer(Modifier.weight(1f))
            Text(module.latestReleaseTime, fontSize = 12.sp, color = onSurfaceVariantSummary, textAlign = TextAlign.End)
        }
    }
}
```

体积/颜色细则：
- `RepoModuleIcon`：`Image` 20×20 dp，`clip(RoundedCornerShape(6.dp))`；`url == null` 或未加载完成时什么都不画（不占位）。
- `RepoBadgesMiuix(metamodule, isScript, installState)`：`MiuixTag` = `Text(12.sp, tint, Modifier.padding(start = 6.dp).clip(RoundedCornerShape(6.dp)).background(background).padding(horizontal = 6.dp, vertical = 2.dp), FontWeight(750), maxLines = 1)`

  | 条件 | 文案 | 底 | 字 |
  | --- | --- | --- | --- |
  | `metamodule` | `"META"` | `tertiaryContainer.copy(alpha = 0.6f)` | `onTertiaryContainer.copy(alpha = 0.8f)` |
  | `isScript` | `module_repo_script_badge`“脚本” | `tertiaryContainer.copy(0.6f)` | `onTertiaryContainer.copy(0.8f)` |
  | `installState == UPDATABLE` | `module_repo_update_available`“可更新” | `primary.copy(alpha = 0.15f)` | `primary` |
  | `installState == INSTALLED` | `module_repo_installed`“已安装” | `secondaryContainer.copy(alpha = 0.8f)` | `onSecondaryContainer` |
  | `installState == NONE` | 不显示 | — | — |

- `RepoStarsMiuix(stars: Int?, modifier = Modifier)`：`stars == null || stars <= 0` 时**不渲染**；否则 `Row { Icon(MiuixIcons.Symbol.Unstar, size 14.dp, offset(y = (-0.5).dp), tint = onSurfaceVariantSummary, cd = module_repos_sort_stars); Text(formatStarCount(stars), 12.sp, onSurfaceVariantSummary, Modifier.padding(start = 4.dp)) }`
  `formatStarCount`：`< 1000` 原样；`< 1_000_000` 用 `k`；否则 `M`；百位以上取整（如 `123k`），否则保留一位小数（`1.2k`、`12.3k`）。
- `RepoSummaryText`：`ExpandableDescriptionText(text = module.summary, expanded, maxLinesLimit = LocalModuleDescriptionMaxLines.current, modifier = Modifier.fillMaxWidth().padding(top = 2.dp).clickable(indication = null) { if (canExpand) expanded = !expanded else onModuleClick() }, fontSize = 14.sp, color = onSurfaceVariantSummary, onCanExpandChange = { canExpand = it })`

**缓存提示与尾部**

```kotlin
if (state.stale) item(key = "__notice_stale", contentType = "notice") {
    Text(stringResource(R.string.module_repo_using_cache),      // “无法刷新模块仓库，正在显示上次获取的内容”
         fontSize = 12.sp, color = onSurfaceVariantSummary, modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp))
}
item { Spacer(Modifier.height(WindowInsets.systemBars.asPaddingValues().calculateBottomPadding())) }
```

**搜索结果项**：同卡片布局但 `pressFeedbackType = PressFeedbackType.Sink`；头部为 `Row { RepoModuleIcon; Row(weight(1f)) { Text(name); RepoBadgesMiuix }; RepoStarsMiuix(padding(start = 8.dp)) }`；无 `HorizontalDivider`、无版本行；列表首项多一个 `Spacer(Modifier.height(6.dp))`。

#### 2.6.2 详情页

**顶栏（自定义双层：模糊渐变 + GlassTopAppBar + 分段 Tab）**

```kotlin
val actionIconTint     = onSurface.copy(alpha = if (isInDarkTheme()) 0.7f else 0.9f)
val secondaryContainer = colorScheme.secondaryContainer.copy(alpha = 0.8f)
val scrim = Brush.verticalGradient(
    0f   to colorScheme.surface.copy(alpha = if (blurActive) 0.56f else 1f),
    0.6f to colorScheme.surface.copy(alpha = if (blurActive) 0.34f else 0.88f),
    1f   to Color.Transparent,
)

Box(Modifier.matchParentSize().graphicsLayer { alpha = backgroundAlpha() }
    .progressiveTextureBlur(backdrop, RectangleShape, GlassTopAppBarDefaults.ProgressiveBlurRadius.value,
                            ProgressiveBlur.Top.copy(curve = 0.6f), enabled = backgroundVisible)
    .background(scrim))

GlassTopAppBar(
    expandable = !shouldShowSplitPane(),
    backdrop = backdrop,
    title = detail?.module?.moduleName ?: module.moduleName,
    isContentScrolled = contentUnderTopBar,
    backgroundAlpha = { 0f },                       // 底栏渐变由上面的 Box 负责
    navigationIcon = {
        GlassIconButton(onBack) { Icon(Modifier.size(28.dp), MiuixIcons.Symbol.ChevronBackward.toImageVector(), tint = onSurface) }
    },
    actions = {
        if (webUrl.isNotEmpty()) GlassIconButton(onOpenWebUrl) { Icon(Modifier.size(28.dp), MiuixIcons.Symbol.HorizontalSplit.toImageVector(), tint = onBackground) }
    },
    bottomContent = {
        GlassSegmentedTabRow(
            backdrop = tabBackdrop,
            surfaceAlpha = if (blurActive && contentUnderTopBar) 1f else 0f,
            tabs = listOf(stringResource(R.string.tab_readme), stringResource(R.string.tab_releases), stringResource(R.string.tab_info)),  // 自述 / 版本 / 信息
            selectedIndex = pagerState.targetPage,
            onSelect = { index -> scope.launch { pagerState.springAnimateToPage(index) } },
            modifier = Modifier.padding(horizontal = 12.dp).padding(top = 6.dp, bottom = 12.dp),
        )
    },
    scrollBehavior = scrollBehavior,
)
```

**三页 pager**

```kotlin
val tabs = listOf(tab_readme, tab_releases, tab_info)
val pagerState = rememberPagerState(initialPage = 0, pageCount = { 3 })
val listStates = List(3) { rememberLazyListState() }
var loadChangelogs by remember { mutableStateOf(false) }        // targetPage == 1 时置 true
val pagePadding = PaddingValues(
    top = innerPadding.calculateTopPadding(), start/…, end/…,
    bottom = innerPadding.calculateBottomPadding() + WindowInsets.systemBars.asPaddingValues().calculateBottomPadding(),
)

HorizontalPager(
    modifier = Modifier.focusRestorer().fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
    state = pagerState, beyondViewportPageCount = 1, overscrollEffect = null,
) { page ->
    if (page == 0) { /* LocalPinnableContainer.pin() 保持 README 与其滚动位置常驻 */ }
    val listModifier = Modifier.focusRestorer().fillMaxHeight().scrollEndHaptic()
        .overScrollVertical(onOffsetChanged = { pageOverscroll[page].value = it < -1f })
        .nestedScroll(scrollBehavior.nestedScrollConnection)
    when (page) {
        0 -> ReadmePage(state, onRetry, pagePadding, listStates[0], listModifier)
        1 -> ReleasesPage(…, loadChangelogs, actionIconTint, secondaryContainer, confirmTitle, confirmDialog, scope, onInstallModule, context, setPendingDownload, uriHandler)
        2 -> InfoPage(state, pagePadding, listStates[2], listModifier, actionIconTint, secondaryContainer, uriHandler)
    }
}
```

**通用加载/错误判定 `detailStatusMiuix(state, onRetry): Boolean`（返回 false 表示该页只显示状态）**

| 条件 | 渲染 |
| --- | --- |
| `state.notInIndex` | `Box(fillParentMaxSize().padding(horizontal = 24.dp), Center)` > `Text(module_repo_not_in_index, color = onSurfaceVariantSummary, textAlign = Center)`（“该模块当前不在模块仓库索引中，无法从此处安装”） |
| `detail == null && loaded && loadFailed` | `Text(module_repo_load_failed, color = onSurfaceVariantSummary, fontSize = 16.sp)` + `Spacer(12.dp)` + `TextButton(network_retry, Modifier.padding(horizontal = 24.dp).fillMaxWidth())` |
| `detail == null` | `InfiniteProgressIndicator()` |
| 其他 | true（正常渲染） |

**Tab 1「自述」`ReadmePage`**

```kotlin
LazyDocumentColumn(
    content = detail?.readmeHtml,
    baseUrl = detail?.readmeBaseUrl,
    state = listState,
    listModifier = listModifier,
    contentPadding = innerPadding,
    notice = if (detail?.fromCache == true) { CachedDetailNoticeMiuix(Modifier.padding(horizontal = 24.dp).padding(top = 6.dp)) } else null,
)
```
- 内部：`readmeHtml != null` → `InfiniteProgressIndicator()`；`readmeFailed` → `Text(module_repo_readme_failed)` + `TextButton(network_retry)`；无 readme → `Text(module_repo_no_readme)`（“暂无说明文档”）。
- `CachedDetailNoticeMiuix` = `Text(module_repo_using_cache, 12.sp, onSurfaceVariantSummary)`。
- `LazyDocumentColumn` 会把 markdown/HTML 转成懒加载的原生 Compose 排版（依赖 commonmark + jsoup + androidsvg），图片仅允许仓库域名（`restrictedBaseUrl = RegistryUrls.DEFAULT_BASE_URL`）。

**Tab 2「版本」`ReleasesPage`**

- 首项（缓存提示）：`item(key = "__notice_cached")`，内容同上。
- `items(detail.releases, key = "release_${tag}", contentType = "release")`，每张卡：

```kotlin
Card(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
    Column {
        // 标题区 padding(start/end = 16.dp, top = 16.dp)
        Row { Text(tagName, 17.sp, 550, onSurface); …（如 latest 标记） }
        Text(publishedAt, 12.sp, Modifier.padding(top = 2.dp), onSurfaceVariantSummary)
        Text(module_repo_immutable_release, 12.sp, Modifier.padding(top = 4.dp), onSurfaceVariantSummary)   // “不可变的 GitHub Release”
        // changelog：padding(16.dp)，markdown
        // 资产/zip 行：padding(start/end = 16.dp, top/bottom = 8.dp)
        // 校验/证明行：padding(horizontal = 16.dp, bottom = 8.dp)
        //   module_repo_release_page: tagCommit.take(12)   “Release 页面”
        //   module_repo_attestation                        “构建来源证明（Attestation）”
        ReleaseZipRowMiuix(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp))
    }
}
```

**`ReleaseZipRowMiuix`**

- 容器：`padding(start = 16.dp, end = 16.dp, bottom = 16.dp)`。
- 文案 `module_repo_immutable_release`（同上）；按钮文案：`downloadedUri == null -> stringResource(R.string.download)`（“下载”）；已下载 → 图标 `MiuixIcons.Symbol.Play`（脚本）或 `MiuixIcons.Symbol.FileDownloads`（普通 zip）。
- 下载开始 Toast `module_start_downloading`（“开始下载：%s”）；下载完成后由 `pendingDownload` 触发确认框（标题 `module_changelog`、确认 `download_install`“安装”）。

**Tab 3「信息」`InfoPage`**

顶部说明块（`Column(Modifier.padding(horizontal = 18.dp))`，每条 14 sp）：
- `state.notInIndex` → `module_repo_not_in_index`（`color = error`）
- `state.isScript` → `lastRunText(context, state.lastRun)`（“上次运行:…” / “尚未在本设备上运行”）
- `detail.healthStale` → `module_repo_health_stale`（`onSurfaceVariantSummary`）
- `detail.fromCache` → `module_repo_using_cache`

随后若干 `InfoCardMiuix(title, verticalPadding = 16.dp, rows)`：

```kotlin
SmallTitle(text = title, modifier = Modifier.padding(top = 6.dp))
Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 6.dp),
     insideMargin = PaddingValues(horizontal = 16.dp, vertical = verticalPadding)) {
    Column { rows.forEachIndexed { index, row -> row(); if (index != rows.lastIndex) HorizontalDivider(Modifier.padding(vertical = 8.dp), 0.5.dp, outline.copy(0.5f)) } }
}
```

`InfoRowMiuix(title, value, url, actionIconTint, secondaryContainer, uriHandler, modifier)`：

```kotlin
Row(modifier.fillMaxWidth(), verticalAlignment = CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Column(Modifier.weight(1f)) {
        Text(title, fontSize = 14.sp, color = onSurface)
        if (!value.isNullOrEmpty()) Text(value, fontSize = 12.sp, color = onSurfaceVariantSummary, Modifier.padding(top = 2.dp))
    }
    if (!url.isNullOrEmpty()) IconButton(onClick = { uriHandler.openUri(url) }, backgroundColor = secondaryContainer, minHeight = 35.dp, minWidth = 35.dp) {
        Icon(Modifier.size(20.dp), MiuixIcons.Symbol.Link.toImageVector(), tint = actionIconTint, contentDescription = null)
    }
}
```

信息卡顺序与内容：

| 卡片标题 | `verticalPadding` | 行内容 |
| --- | --- | --- |
| `module_author`“作者” | 8.dp | 每位作者一行：`InfoRowMiuix(author.name, null, author.link, …)` |
| `module_repos_source_code`“源码” | 16.dp | `InfoRowMiuix(detail.sourceFullName, module_repo_source_commit(detail.sourceCommit.take(12)), detail.sourceUrl, …)` |
| `tab_info`“信息” | 16.dp | 依次：`module_version` + `"${latestVersion} (${latestVersionCode})"`；`module_repo_tags` + `tags.joinToString(", ")`（非空时）；`module_repo_stars` + `"${NumberFormat.getIntegerInstance().format(stars)} · ${starsRepository}"`（带星标页链接）；`module_repo_license`；`module_repo_homepage`（可点）；`module_repo_support`（可点）；固定末行 `module_repo_integrity` + `module_repo_integrity_desc`（无链接） |

尾部 `item { Spacer(Modifier.height(12.dp)) }`。

**交互汇总**：浏览卡点击 → 详情；下拉/`network_retry` → 重试；搜索 → 过滤 `modules`；排序菜单 → `UPDATED`（更新时间，默认）/`NAME`（`Collator` 本地化排序）/`STARS`（未知 null 排在 0 之后）；详情 `HorizontalSplit` 图标 → 外部仓库页；Releases 里的下载按钮 → 校验下载 → 安装确认。

**数据字段**

`ModuleRepoUiState`：`isRefreshing, hasLoaded, sortOrder: RepoSort{UPDATED,NAME,STARS}, offline, modules, searchStatus, searchResults, error, stale, installedVersions: Map<String, Int>`。
`ModuleRepoDetailUiState`：`module: RepoModuleArg, detail: RepoModuleDetail?, loaded, notInIndex, loadFailed, installedVersionCode: Int?, moduleInstallAllowed, lastRun: ScriptRunRecord?`；派生 `isScript`、`canInstall = detail != null && !notInIndex && (isScript || moduleInstallAllowed)`。
`RepoModuleArg(moduleId, moduleName, authors, authorsList: List<AuthorArg>, latestVersion, latestVersionCode: Int, latestReleaseTime, metamodule: Boolean, script: Boolean = false)`；`AuthorArg(name, link)`。

**本屏中文字符串**

| key | 中文 |
| --- | --- |
| `module_repos` | 模块仓库 |
| `module_repos_sort_updated` | 更新时间 |
| `module_repos_sort_name` | 名称 |
| `module_repos_sort_stars` | 星标数 |
| `module_repos_source_code` | 源码 |
| `module_author` | 作者 |
| `module_version` | 版本 |
| `module_repo_script_badge` | 脚本 |
| `module_repo_update_available` | 可更新 |
| `module_repo_installed` | 已安装 |
| `module_repo_using_cache` | 无法刷新模块仓库，正在显示上次获取的内容 |
| `module_repo_unsupported_schema` | 模块仓库使用了更新的数据格式，请更新 KernelSU 管理器 |
| `module_repo_load_failed` | 加载模块仓库失败 |
| `module_repo_empty` | 暂无模块 |
| `module_repo_not_in_index` | 该模块当前不在模块仓库索引中，无法从此处安装 |
| `module_repo_no_readme` | 暂无说明文档 |
| `module_repo_health_stale` | 模块仓库最近未能同步此模块，信息可能已过时 |
| `module_repo_immutable_release` | 不可变的 GitHub Release |
| `module_repo_source_commit` | 提交 %s |
| `module_repo_license` | 许可证 |
| `module_repo_homepage` | 主页 |
| `module_repo_support` | 支持 |
| `module_repo_integrity` | 完整性 |
| `module_repo_integrity_desc` | 仅从不可变的 GitHub Release 下载，安装前会校验记录的文件大小和 SHA-256 |
| `module_repo_tags` | 标签 |
| `module_repo_stars` | GitHub 星标 |
| `module_repo_attestation` | 构建来源证明（Attestation） |
| `module_repo_release_page` | Release 页面 |
| `module_repo_readme_failed` | 说明文档加载失败 |
| `module_repo_download_verify_failed` | %s 未通过完整性校验（大小或 SHA-256 不一致），已删除 |
| `module_repo_download_url_blocked` | 已阻止下载：仅允许从 GitHub Release 下载 |
| `module_update_unverifiable` | 无法通过模块仓库校验 %s 的更新，已取消下载 |
| `tab_readme` / `tab_releases` / `tab_info` | 自述 / 版本 / 信息 |
| `network_offline` / `network_retry` | 未连接到网络 / 重试 |
| `download` / `download_cancel` / `download_install` | 下载 / 取消 / 安装 |
| `download_channel_name` | 模块下载 |
| `download_progress_title` | 正在下载 %s |
| `download_complete_title` | 下载完成 |
| `download_complete_content` | %s 下载成功 |
| `download_failed_title` | 下载失败 |
| `download_failed_content` | %s 下载失败 |
| `module_start_downloading` | 开始下载：%s |
| `script_last_run` | 上次运行:%1$s,退出码 %2$d |
| `script_last_run_version` | 上次运行:%1$s(versionCode %2$d),退出码 %3$d |
| `script_never_run` | 尚未在本设备上运行 |
| `menu_sort` / `refresh_pulling` / `refresh_release` / `refresh_refresh` / `refresh_complete` | 排序 / 下拉刷新 / 松开刷新 / 正在刷新… / 刷新成功 |

---

### 2.7 设置 `screen/settings/SettingsMiuix.kt`（325 行）

入口：`SettingPager(navigator, bottomInnerPadding, isCurrentPage)` → `SettingPagerMiuix(uiState, actions, bottomInnerPadding)`。
返回栈：pager 第 3 页，无返回键。子页：主题设置 `Route.ColorPalette`（→ §2.7.1）、App Profile 模板 `Route.AppProfileTemplate`、关于 `Route.About`。

**顶部栏**

```kotlin
GlassTopAppBar(
    expandable = !shouldShowSplitPane(),
    titleAlpha = LocalRailTitleAlpha.current,
    centerObstructionStart = LocalRailCenterObstructionStart.current(),
    contentModifier = Modifier.miuixPageTopBarInsets(),
    defaultWindowInsetsPadding = false,
    backdrop = backdrop,
    progressiveBlur = true,
    title = stringResource(R.string.settings),      // “设置”
    scrollBehavior = scrollBehavior,
)
```
无 navigationIcon、无 actions。

**内容容器**

```kotlin
LazyColumn(
    modifier = Modifier.focusRestorer().fillMaxHeight().scrollEndHaptic()
        .overScrollTopAppBar(scrollBehavior).nestedScroll(scrollBehavior.nestedScrollConnection)
        .padding(horizontal = 12.dp),
    contentPadding = innerPadding,
    overscrollEffect = null,
) { item { …6 张卡 + Spacer… } }
```

卡片序列（除最后一张外均为 `Modifier.padding(top = 12.dp).fillMaxWidth()`；最后一张 `padding(vertical = 12.dp)`），**卡内 preference 之间无额外 padding**（miuix `*Preference` 自带 `InsideMargin`）：

**卡 1**
```kotlin
SwitchPreference(title = settings_check_update, summary = settings_check_update_summary, checked = uiState.checkUpdate, onCheckedChange = actions.onSetCheckUpdate)
KsuIsValid { SwitchPreference(title = settings_module_check_update, summary = settings_check_update_summary, checked = uiState.checkModuleUpdate, onCheckedChange = actions.onSetCheckModuleUpdate) }
```

**卡 2**
```kotlin
GlassDropdownPreference(
    backdrop = LocalPageBackdrop.current,
    title = settings_ui_mode, summary = settings_ui_mode_summary,
    items = UiMode.entries.map { it.name },                       // ["Miuix", "Material"]
    selectedIndex = if (uiState.uiMode == UiMode.Material.value) 1 else 0,
    onSelectedIndexChange = actions.onSetUiModeIndex,
)
ArrowPreference(title = settings_theme, summary = settings_theme_summary, onClick = actions.onOpenTheme)
```

**卡 3**（`KsuIsValid`）
```kotlin
ArrowPreference(title = settings_profile_template, summary = settings_profile_template_summary, onClick = actions.onOpenProfileTemplate)
```

**卡 4**（`KsuIsValid`，7 个开关/下拉）
```kotlin
GlassDropdownPreference(
    backdrop = LocalPageBackdrop.current,
    title = settings_sucompat,
    summary = when (uiState.suCompatStatus) {           // unsupported / managed / forced / supported / 其他
        "unsupported" -> feature_status_unsupported_summary
        "managed"     -> feature_status_managed_summary
        "forced"      -> feature_status_forced_summary
        else          -> settings_sucompat_summary
    },
    items = listOf(settings_mode_enable_by_default, settings_mode_disable_until_reboot, settings_mode_disable_always),
    enabled = uiState.suCompatStatus == "supported",
    selectedIndex = uiState.suCompatMode,
    onSelectedIndexChange = actions.onSetSuCompatMode,
)
SwitchPreference(settings_kernel_umount, <同规则 summary>, enabled = status == "supported", checked = isKernelUmountEnabled, onCheckedChange = onSetKernelUmountEnabled)
SwitchPreference(settings_selinux_hide, …, enabled = status == "supported", checked = isSelinuxHideEnabled, onCheckedChange = onSetSelinuxHideEnabled)
SwitchPreference(settings_sulog,        …, enabled = status == "supported", checked = isSulogEnabled,      onCheckedChange = onSetSulogEnabled)
SwitchPreference(settings_adb_root,     …, enabled = status == "supported", checked = isAdbRootEnabled,     onCheckedChange = onSetAdbRootEnabled)
SwitchPreference(settings_shell_su_adb_only, …, enabled = status == "supported", checked = isShellSuAdbOnlyEnabled, onCheckedChange = onSetShellSuAdbOnlyEnabled)
SwitchPreference(
    title = settings_soft_reboot, summary = settings_soft_reboot_summary,
    enabled = !uiState.isLateLoadMode,
    checked = uiState.isLateLoadMode || uiState.useSoftReboot,      // 越狱模式下强制显示为开且不可关
    onCheckedChange = actions.onSetUseSoftReboot,
)
```
本卡全部 5 个功能开关的 summary 采用同一状态映射：`"unsupported"/"managed"/"forced"` → `feature_status_*_summary`，其它 → 各自的 `settings_*_summary`。

**卡 5**（`KsuIsValid`）
```kotlin
SwitchPreference(settings_umount_modules_default, settings_umount_modules_default_summary, checked = isDefaultUmountModules, onCheckedChange = onSetDefaultUmountModules)
SwitchPreference(enable_web_debugging, enable_web_debugging_summary, checked = enableWebDebugging, onCheckedChange = onSetEnableWebDebugging)
SwitchPreference(settings_auto_jailbreak, settings_auto_jailbreak_summary, enabled = uiState.isLateLoadMode, checked = autoJailbreak, onCheckedChange = onSetAutoJailbreak)
```
（「自动越狱」仅在越狱模式下可编辑。）

**卡 6**（仅 `uiState.isLkmMode`）
```kotlin
ArrowPreference(title = settings_uninstall, enabled = !uiState.isLateLoadMode, onClick = { showUninstallDialog.value = true })
UninstallDialog(show = showUninstallDialog.value, onDismissRequest = { showUninstallDialog.value = false })
```

**卡 7**（最后一张，`padding(vertical = 12.dp)`）
```kotlin
ArrowPreference(title = send_log, onClick = { showSendLogDialog.value = true })
SendLogDialog(show, onDismissRequest, loadingDialog)
ArrowPreference(title = about, onClick = actions.onOpenAbout)
Spacer(Modifier.height(bottomInnerPadding))
```

**卸载对话框**（`component/uninstalldialog/UninstallDialogMiuix.kt`）

```kotlin
ModalGlassDialog(insideMargin = DpSize(0.dp, 0.dp), initialFocus = cancelFocus, firstFocus = firstOptionFocus, show, onDismissRequest = dismiss) {
    Text(stringResource(R.string.uninstall),                      // “卸载”
        Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 12.dp),
        fontSize = MiuixTheme.textStyles.title4.fontSize /* 18sp */, fontWeight = Medium, textAlign = Center, color = onSurface)
    GlassCard(Modifier.fillMaxWidth().padding(horizontal = 24.dp), insideMargin = PaddingValues(0.dp)) {
        ArrowPreference(title = settings_uninstall_permanent,   startAction = { Icon(MiuixIcons.Symbol.DeletedApps, padding(end = 4.dp), onSurface) }, insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp))
        ArrowPreference(title = settings_restore_stock_image,   startAction = { Icon(MiuixIcons.Symbol.RepairMode, padding(end = 4.dp), onSurface) },  insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp))
    }
    GlassDialogButton(onClick = dismiss, Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 24.dp).padding(horizontal = 24.dp)) {
        Text(stringResource(android.R.string.cancel), style = MiuixTheme.textStyles.button)
    }
}
```
点选后进入二次确认 `GlassConfirmDialog`（标题 = 所选类型标题，正文 = `settings_uninstall_permanent_message` 或 `settings_restore_stock_image_message`），确认 → 关闭对话框并 `navigator.push(Route.Flash(FlashIt.FlashUninstall | FlashIt.FlashRestore))`。

**发送日志对话框**（`component/miuix/SendLogDialog.kt`）

```kotlin
GlassDialog(backdrop = LocalPageBackdrop.current, show, onDismissRequest, insideMargin = DpSize(0.dp, 0.dp)) {
    Text(stringResource(R.string.send_log), Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 12.dp),
         fontSize = MiuixTheme.textStyles.title4.fontSize, fontWeight = Medium, textAlign = Center, color = onSurface)
    GlassCard(Modifier.fillMaxWidth().padding(horizontal = 24.dp), insideMargin = PaddingValues(0.dp)) {
        ArrowPreference(title = save_log, startAction = { Icon(MiuixIcons.Symbol.ArrowDown, padding(end = 4.dp), onSurface) },     // “保存日志”
            onClick = { exportBugreportLauncher.launch("KernelSU_bugreport_${yyyy-MM-dd_HH_mm}.tar.gz"); onDismissRequest() },
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp))
        ArrowPreference(title = send_log, startAction = { Icon(MiuixIcons.Symbol.SystemUpdate, padding(end = 4.dp), onSurface) },  // “发送日志”
            onClick = { …生成 bugreport → FileProvider → ACTION_SEND chooser… },
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp))
    }
    GlassDialogButton(onClick = onDismissRequest, Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 24.dp).padding(horizontal = 24.dp)) {
        Text(stringResource(android.R.string.cancel), style = MiuixTheme.textStyles.button)
    }
}
```
保存完成 Toast `log_saved`（“日志已保存”）。

**数据字段**（`SettingsUiState`）

| 字段 | 含义 |
| --- | --- |
| `uiMode: String` / `checkUpdate` / `checkModuleUpdate` | 界面风格与两个更新开关 |
| `themeMode / miuixMonet / keyColor / colorStyle / colorSpec` | 主题（跳转子页用） |
| `suCompatStatus: String` / `suCompatMode: Int` / `isSuEnabled` | 传统 SU 支持 |
| `kernelUmountStatus` / `isKernelUmountEnabled` | 内核级卸载模块 |
| `selinuxHideStatus` / `isSelinuxHideEnabled` | 隐藏 SELinux 修改 |
| `sulogStatus` / `isSulogEnabled` | SU 日志 |
| `adbRootStatus` / `isAdbRootEnabled` | adb root |
| `shellSuAdbOnlyStatus` / `isShellSuAdbOnlyEnabled` | 限制 shell 仅 ADB 取 Root |
| `isDefaultUmountModules` / `enableWebDebugging` / `autoJailbreak` | 卡 5 三项 |
| `isLkmMode` / `isLateLoadMode` / `useSoftReboot` | 决定卡 6 是否存在、若干 enabled 状态 |
| `enablePredictiveBack / enableSwipeDismiss / pagerInterceptionMode / enableBlur / enableFloatingBottomBar / enableFloatingBottomBarBlur / enableNavigationBadge / pageScale / moduleDescriptionMaxLines` | 实际在子页 §2.7.1 中编辑 |

**本屏中文字符串**

| key | 中文 |
| --- | --- |
| `settings` | 设置 |
| `settings_check_update` | 检查更新 |
| `settings_check_update_summary` | 在应用启动后自动检查是否有最新版 |
| `settings_module_check_update` | 检查模块更新 |
| `settings_ui_mode` | 界面风格 |
| `settings_ui_mode_summary` | 选择应用的界面风格 |
| `settings_theme` | 主题设置 |
| `settings_theme_summary` | 自定义更多主题选项 |
| `settings_profile_template` | App Profile 模板 |
| `settings_profile_template_summary` | 管理本地和在线的 App Profile 模板 |
| `settings_sucompat` | 传统 SU 命令支持 |
| `settings_sucompat_summary` | 允许通过 /system/bin/su 获取 Root 权限 |
| `settings_mode_enable_by_default` | 启用（默认） |
| `settings_mode_disable_until_reboot` | 禁用直到下次重启 |
| `settings_mode_disable_always` | 始终禁用 |
| `settings_kernel_umount` | 卸载模块（内核级） |
| `settings_kernel_umount_summary` | 在内核给需要的应用卸载模块 |
| `settings_selinux_hide` | 隐藏 SELinux 修改 |
| `settings_selinux_hide_summary` | 阻止应用检测 SELinux 修改 |
| `settings_sulog` | SU 日志 |
| `settings_sulog_summary` | 将 Root 相关事件记录到 KernelSU 的 SU 日志文件中 |
| `settings_adb_root_summary` | 以 Root 权限运行 adbd 守护进程 |
| `settings_shell_su_adb_only` | 限制 Shell 仅可通过 ADB 获取 Root |
| `settings_shell_su_adb_only_summary` | 授权 Shell 后的额外检查：仅由 adbd 或 KernelSU Root 进程（如 ADB 模块）启动的 shell 进程可获取 Root，防止应用提权到 shell 后进一步获取 Root |
| `settings_soft_reboot` | 使用软重启代替重启 |
| `settings_soft_reboot_summary` | 安装、更新或开关模块时使用软重启代替完整重启 |
| `settings_umount_modules_default` | 默认卸载模块 |
| `settings_umount_modules_default_summary` | App Profile 中「卸载模块」的全局默认值，如果启用，会将未自定义 Profile 的应用移除所有模块针对系统的修改 |
| `enable_web_debugging` | WebView 调试 |
| `enable_web_debugging_summary` | 可用于调试 WebUI，请仅在需要时启用 |
| `settings_auto_jailbreak` | 自动越狱 |
| `settings_auto_jailbreak_summary` | 开机检测到 Permissive SELinux 时自动使用 Magica 提权。需要授予本应用自启动权限！ |
| `settings_uninstall` | 卸载 |
| `settings_uninstall_permanent` | 永久卸载 |
| `settings_restore_stock_image` | 恢复原厂镜像 |
| `settings_uninstall_permanent_message` | 完全并永久卸载 KernelSU（Root 权限和所有模块） |
| `settings_restore_stock_image_message` | 恢复原厂镜像（若存在备份），一般在 OTA 前使用；如果你需要卸载 KernelSU，请使用「永久卸载」 |
| `send_log` | 发送日志 |
| `save_log` | 保存日志 |
| `log_saved` | 日志已保存 |
| `about` | 关于 |
| `feature_status_unsupported_summary` | 内核不支持此特性 |
| `feature_status_managed_summary` | 此功能由一个模块管理 |
| `feature_status_forced_summary` | 此功能已被启动配置强制指定 |
| `processing` | 处理中… |

#### 2.7.1 主题设置 `screen/colorpalette/ColorPaletteScreenMiuix.kt`（643 行）

顶部栏：`GlassTopAppBar(backdrop, progressiveBlur = true, expandable = !shouldShowSplitPane(), title = settings_theme, navigationIcon = GlassIconButton(onBack) { Icon(28.dp, ChevronBackward, tint = onBackground) }, scrollBehavior)`；`contentWindowInsets` 同独立页。

列表（`padding(horizontal = 12.dp)`，`contentPadding = innerPadding`）自上而下：

1. `Spacer(Modifier.height(32.dp))`
2. `ThemePreviewCardMiuix(enableBlur, enableFloatingBottomBar, enableFloatingBottomBarBlur)` —— 主题预览卡（真实渲染一套迷你界面）
3. `Spacer(Modifier.height(72.dp))`
4. `GlassSegmentedTabRow(backdrop = tabBackdrop /* = backdrop ?: rememberLayerBackdrop() */, surfaceAlpha = 0f, stroke = null, shadow = null, tabs = [主题模式_跟随系统, 浅色, 深色], selectedIndex = (if (themeMode >= 3) themeMode - 3 else themeMode).coerceIn(0, 2), onSelect = { actions.onSetThemeMode(it) })`
5. `Card(padding(top = 12.dp))`：
   - `SwitchPreference(settings_monet, checked = uiState.miuixMonet, onCheckedChange = actions.onSetMiuixMonet)`
   - `AnimatedVisibility(uiState.miuixMonet)` →
     - `GlassDropdownPreference(settings_key_color, items = [默认] + 15 色中文名, selectedIndex = (listOf(0) + keyColorOptions).indexOf(keyColor), onSelectedIndexChange = { actions.onSetKeyColor(colorValues[it]) })`
     - `AnimatedVisibility(uiState.keyColor != 0)` →
       - `GlassDropdownPreference(settings_color_style, items = PaletteStyle.entries.map { it.name }, selectedIndex = …, onSelectedIndexChange = { onSetColorStyle(styles[it].name) })`
       - `GlassDropdownPreference(settings_color_spec, items = if (isCmf) [SPEC_2026] else entries - SPEC_2026, selectedIndex = …, enabled = !isCmf, onSelectedIndexChange = { onSetColorSpec(specs[it].name) })`
6. `Card(padding(top = 12.dp))`：
   - `if (SDK_INT >= TIRAMISU) SwitchPreference(settings_enable_blur, settings_enable_blur_summary)`
   - `SwitchPreference(settings_floating_bottom_bar, settings_floating_bottom_bar_summary)`
   - `AnimatedVisibility(uiState.enableFloatingBottomBar && SDK_INT >= TIRAMISU) { SwitchPreference(settings_enable_glass, settings_enable_glass_summary) }`
   - `SwitchPreference(settings_navigation_badge, settings_navigation_badge_summary)`
7. `Card(padding(top = 12.dp))`：
   - `if (SDK_INT >= UPSIDE_DOWN_CAKE) SwitchPreference(settings_enable_predictive_back, settings_enable_predictive_back_summary)`
   - `SwitchPreference(settings_enable_swipe_dismiss, settings_enable_swipe_dismiss_summary)`
   - `GlassDropdownPreference(settings_pager_gesture_mode, items = [settings_pager_gesture_native, settings_pager_gesture_cross_axis], selectedIndex = uiState.pagerInterceptionMode, onSelectedIndexChange = actions.onSetPagerInterceptionMode)`
   - `ArrowPreference(settings_page_scale, summary = settings_page_scale_summary, endActions = { Text("${(sliderValue * 100).toInt()}%", color = onSurfaceVariantActions, fontSize = textStyles.body2.fontSize) }, onClick = { showScaleDialog.value = !showScaleDialog.value }, holdDownState = showScaleDialog.value, bottomAction = { Slider(value = sliderValue, onValueChange = { sliderValue = it; … }) })`
   - `ScaleDialog(show, onDismissRequest, volumeState = { sliderValue }, onVolumeChange = actions.onSetPageScale)`（见 §3.9）
   - 模块描述行数：`ArrowPreference(settings_module_description_max_lines, summary = settings_module_description_max_lines_summary, …)` + `GlassDropdownPreference`（`items = 1..10`，显示 `${n} 行`，`unit_lines`）
8. 末尾 `Spacer(audioAlarm + navigationBars.bottom)` 等安全区留白

**本子页中文**：`settings_theme`（主题设置）、`settings_theme_mode_system`（跟随系统）、`settings_theme_mode_light`（浅色）、`settings_theme_mode_dark`（深色）、`settings_monet`（启用 Monet 颜色）、`settings_key_color`（强调色）、`settings_key_color_default`（默认）、`settings_color_style`（色彩风格）、`settings_color_spec`（色彩标准）、`settings_enable_blur`（模糊）、`settings_enable_blur_summary`（启用顶栏和底栏的模糊效果）、`settings_floating_bottom_bar`（悬浮底栏）、`settings_floating_bottom_bar_summary`（使用 Apple 风格的悬浮底栏）、`settings_enable_glass`（液态玻璃）、`settings_enable_glass_summary`（启用悬浮底栏的液态玻璃效果）、`settings_navigation_badge`（导航栏角标）、`settings_navigation_badge_summary`（在导航栏显示已授权应用和已启用模块数量）、`settings_enable_predictive_back`（预测性返回手势）、`settings_enable_predictive_back_summary`（启用对预测性返回手势的支持）、`settings_enable_swipe_dismiss`（横移返回手势）、`settings_enable_swipe_dismiss_summary`（从屏幕边缘横移返回上一页）、`settings_pager_gesture_mode`（页面切换手势）、`settings_pager_gesture_native`（默认）、`settings_pager_gesture_cross_axis`（跨轴拦截）、`settings_page_scale`（界面缩放）、`settings_page_scale_summary`（调整全局显示比例）、`settings_module_description_max_lines`（模块描述最大行数）、`settings_module_description_max_lines_summary`（超过此行数的模块介绍将自动折叠，点击卡片可展开全文）、`unit_lines`（行）、`color_red` 红、`color_pink` 粉、`color_purple` 紫、`color_deep_purple` 深紫、`color_indigo` 靛青、`color_blue` 蓝、`color_cyan` 青、`color_teal` 青绿、`color_green` 绿、`color_yellow` 黄、`color_amber` 琥珀、`color_orange` 橙、`color_brown` 棕、`color_blue_grey` 灰蓝、`color_sakura` 樱花。

---

### 2.8 关于 `screen/about/AboutMiuix.kt`（414 行）

入口：设置页「关于」→ `Route.About` → `AboutScreen()` → `AboutScreenMiuix(state, actions)`。
返回栈：顶栏左侧 `ChevronBackward` → `actions.onBack`。

**顶部栏（随滚动淡入）**

```kotlin
val scrollProgress by remember {
    derivedStateOf {
        if (logoHeightPx <= 0) 0f else {
            val index = lazyListState.firstVisibleItemIndex
            val offset = lazyListState.firstVisibleItemScrollOffset
            if (index > 0) 1f else (offset.toFloat() / logoHeightPx).coerceIn(0f, 1f)
        }
    }
}

GlassTopAppBar(
    backdrop = barBlurBackdrop,
    progressiveBlur = true,
    expandable = false,                                   // 不展开大标题
    title = state.title,                                  // “关于”
    scrollBehavior = topAppBarScrollBehavior,
    titleAlpha = { ((scrollProgress - 0.35f) / 0.65f).coerceIn(0f, 1f) },   // 35% 后开始显形
    backgroundAlpha = { if (scrollProgress == 1f) 1f else 0f },
    isContentScrolled = lazyListState.canScrollBackward,
    navigationIcon = {
        GlassIconButton(onClick = actions.onBack) {
            Icon(Modifier.size(28.dp).graphicsLayer { if (Rtl) scaleX = -1f },
                 MiuixIcons.Symbol.ChevronBackward.toImageVector(), tint = colorScheme.onBackground)
        }
    },
)
```
`contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)`。

**结构：Logo 层 + 可滚列表（三层视差）**

```kotlin
BgEffectBackground(
    dynamicBackground = effectBackground,
    modifier = Modifier.fillMaxSize(),
    bgModifier = Modifier.layerBackdrop(backdrop),
    isFullSize = true,
    effectBackground = effectBackground,
    alpha = { 1f - scrollProgress },      // 滚动到顶后背景特效淡出
) {
    // (1) 固定 Logo 区
    Column(Modifier.fillMaxWidth().padding(top = logoPadding.top + 52.dp, start = …, end = …).onSizeChanged { logoHeightDp = … },
           horizontalAlignment = CenterHorizontally) { … }
    // (2) LazyColumn
    LazyColumn(state = lazyListState, modifier = Modifier.fillMaxSize().scrollEndHaptic().overScrollTopAppBar(topAppBarScrollBehavior).nestedScroll(...),
        contentPadding = PaddingValues(top = scrollPadding.top, start = …, end = …), overscrollEffect = null) {
        item(key = "logoSpacer") { Box(Modifier.fillMaxWidth().height(logoHeightDp + 52.dp + logoPadding.top - scrollPadding.top + 126.dp)) }
        item(key = "about") { …GlassCard 链接列表… }
    }
}
```

- `effectBackground = remember(enableBlur) { isRuntimeShaderSupported() && enableBlur && SDK_INT >= VANILLA_ICE_CREAM }`
- `scrollPadding = PaddingValues(top = innerPadding.top, start, end)`；`logoPadding = PaddingValues(top = innerPadding.top + 40.dp, start, end)`。

**Logo 区（三段视差动画）**

三段总长（`positionInWindow().y + size.height` 实测）：
`stage1 = logoAreaY - versionCodeY`（Logo 区底 → 版本行底）、`stage2 = versionCodeY - projectNameY`、`stage3 = projectNameY - iconY`；`versionCodeDelay = stage1 * 0.5f`。

```kotlin
versionCodeProgress = ((offset - versionCodeDelay) / (stage1 - versionCodeDelay).coerceAtLeast(1f)).coerceIn(0f, 1f)
projectNameProgress = ((offset - stage1) / stage2.coerceAtLeast(1f)).coerceIn(0f, 1f)
iconProgress        = ((offset - stage1 - stage2) / stage3.coerceAtLeast(1f)).coerceIn(0f, 1f)
```
三个 progress 均驱动 `alpha = 1 - p`、`scale = 1 - p * 0.05f`。`firstVisibleItemIndex > 0` 时三者直接置 1。

1. 图标：

```kotlin
Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier.size(88.dp).clipToBounds().graphicsLayer {
        clip = true; shape = RoundedCornerShape(24.dp)
        alpha = 1 - iconProgress
        scaleX = 1 - iconProgress * 0.05f; scaleY = 1 - iconProgress * 0.05f
    }.background(Color.White),
) {
    Image(Modifier.requiredSize(140.dp), painterResource(R.drawable.ic_launcher_foreground), contentDescription = null)
}
```
（88 dp 容器 + 24 dp 圆角 + 白色底 + 140 dp 前景图，超出部分裁切。）

2. 应用名：

```kotlin
Text(
    modifier = Modifier.padding(top = 12.dp, bottom = 5.dp)
        .graphicsLayer { alpha = 1 - projectNameProgress; scaleX = 1 - projectNameProgress * 0.05f; scaleY = … }
        .then(if (enableBlur) Modifier.textureBlur(backdrop = backdrop, shape = RoundedCornerShape(0.dp), blurRadius = 150f,
              colors = BlurColors(blendColors = logoBlend), contentBlendMode = ComposeBlendMode.DstIn, enabled = true) else Modifier),
    text = state.appName, color = colorScheme.onBackground,
    fontWeight = FontWeight.Bold, fontSize = 35.sp,
)
```

`logoBlend`（`BlendColorEntry(color, mode)`）：

| 主题 | 第 1 项 | 第 2 项 | 第 3 项 |
| --- | --- | --- | --- |
| 深色 | `Color(0xe6a1a1a1)` + `ColorDodge` | `Color(0x4de6e6e6)` + `LinearLight` | `Color(0xff1af500)` + `Lab` |
| 浅色 | `Color(0xcc4a4a4a)` + `ColorBurn` | `Color(0xff4f4f4f)` + `LinearLight` | `Color(0xff1af200)` + `Lab` |

3. 版本号：

```kotlin
Text(
    modifier = Modifier.fillMaxWidth()
        .graphicsLayer { alpha = 1 - versionCodeProgress; scaleX = 1 - versionCodeProgress * 0.05f; scaleY = … },
    color = colorScheme.onSurfaceVariantSummary,
    text = state.versionName, fontSize = 14.sp, textAlign = TextAlign.Center,
)
```

**滚动的链接卡**

```kotlin
item(key = "about") {
    Column(Modifier.fillParentMaxHeight().padding(bottom = innerPadding.calculateBottomPadding() + 12.dp)) {
        GlassCard(
            modifier = Modifier.padding(horizontal = 12.dp),
            colors = GlassCardDefaults.colors(
                color = if (effectBackground) GlassCardDefaults.color() else colorScheme.surfaceContainer,
            ),
        ) {
            state.links.forEach { link ->
                ArrowPreference(title = link.fullText, onClick = { actions.onOpenLink(link.url) })
            }
        }
        Spacer(Modifier.height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + WindowInsets.captionBar.asPaddingValues().calculateBottomPadding()))
    }
}
```

`links` 由 `about_source_code` 字符串经 `extractLinks(html)` 生成：按 `<br/>`/`<br>`/`\n` 切行，`Html.fromHtml(..., FROM_HTML_MODE_LEGACY)` 解析，取每行的 `URLSpan`；`link.fullText` 是整行文本（含相邻文字），`link.url` 是 href。

`AboutScreen.kt` 传入的两个占位实参：
- `%1$s` → `<b><a href="https://github.com/tiann/KernelSU">GitHub</a></b>`
- `%2$s` → `<b><a href="https://t.me/KernelSU">Telegram</a></b>`

`state = AboutUiState(title = 关于, appName = KernelSU, versionName = BuildConfig.VERSION_NAME, links = extractLinks(html))`。

**数据字段**：`AboutUiState(title, appName, versionName, links: List<LinkInfo{fullText, url}>)`；`AboutScreenActions(onBack, onOpenLink: (String) -> Unit)`。

**本屏中文字符串**

| key | 中文 |
| --- | --- |
| `about` | 关于 |
| `app_name` | KernelSU（`state.appName`） |
| `about_source_code` | 在 %1$s 查看源码<br/>加入我们的 %2$s 频道<br/>加入我们的 <b><a href="https://pd.qq.com/s/8lipl1brp">QQ</a></b> 频道 |

`versionName` 来自 `BuildConfig.VERSION_NAME`（非字符串资源）。

---

### 2.9 App Profile `screen/appprofile/AppProfileMiuix.kt`（587 行）

入口：`Route.AppProfile(uid)`（超级用户页点击条目）→ `AppProfileScreen()` → `AppProfileScreenMiuix(state, actions)`。
返回栈：顶栏 `ChevronBackward` → `onBack`；`MoreCircle` 菜单提供 启动 / 强制停止 / 重新启动。

**顶部栏**

```kotlin
private fun TopBar(
    onBack: () -> Unit,
    showActions: Boolean = true,
    packageName: String,
    userId: Int,                                              // = state.uid / 100000
    onLaunchApp: (String, Int) -> Unit = { _, _ -> },
    onForceStopApp: (String, Int) -> Unit = { _, _ -> },
    onRestartApp: (String, Int) -> Unit = { _, _ -> },
    scrollBehavior: ScrollBehavior,
    backdrop: LayerBackdrop?,
) {
    GlassTopAppBar(
        expandable = !shouldShowSplitPane(),
        backdrop = backdrop,
        progressiveBlur = true,
        title = stringResource(R.string.profile),              // “App Profile”
        navigationIcon = { GlassIconButton(onBack) { Icon(Modifier.size(28.dp), MiuixIcons.Symbol.ChevronBackward.toImageVector(), tint = colorScheme.onBackground) } },
        actions = {
            if (showActions) GlassMenuButton(MiuixIcons.Symbol.MoreCircle.toImageVector(), contentDescription = stringResource(R.string.settings)) { dismiss ->
                GlassPopupItem(launch_app, onClick = { dismiss(); onLaunchApp(packageName, userId) })      // “启动”
                GlassPopupItem(force_stop_app, onClick = { dismiss(); onForceStopApp(packageName, userId) }) // “强制停止”
                GlassPopupItem(restart_app, onClick = { dismiss(); onRestartApp(packageName, userId) })     // “重新启动”
            }
        },
        scrollBehavior = scrollBehavior,
    )
}
```
`showActions = !state.isUidGroup && !state.appGroup.primary.isWebViewZygote`。

**内容容器**

```kotlin
LazyColumn(
    modifier = Modifier.fillMaxHeight().padding(top = 16.dp).scrollEndHaptic()
        .overScrollTopAppBar(scrollBehavior).nestedScroll(scrollBehavior.nestedScrollConnection),
    contentPadding = innerPadding,
    overscrollEffect = null,
) {
    item {
        AppProfileInner(
            packageName = …, appLabel = …, appIcon = { AppIconImage(...) },
            appUid = …, sharedUserId = …, appVersionName = …, appVersionCode = …,
            profile = profile, isUidGroup = …, isSpecialApp = …,
            affectedApps = …, onViewTemplate = { navigator.push(Route.TemplateEditor(template, readOnly = true)) },
            onManageTemplate = { navigator.push(Route.AppProfileTemplate) },
            onProfileChange = { … 保存 … },
        )
        Spacer(Modifier.height(WindowInsets.navigationBars… + WindowInsets.captionBar…))
    }
}
```

**`AppProfileInner` 内部（自上而下 5 段）**

**① 应用头卡**

```kotlin
Card(
    Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
    insideMargin = PaddingValues(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
) {
    Row(verticalAlignment = CenterVertically) {
        AppIconImage(packageInfo = …, label = appLabel, modifier = Modifier.size(64.dp))       // 64 dp
        Column(Modifier.padding(start = 12.dp, end = 8.dp).weight(1f)) {
            Text(appLabel, Modifier.basicMarquee(), fontWeight = FontWeight(550), color = onSurface, maxLines = 1, softWrap = false)
            when {
                isSpecialApp -> Text(packageName, fontSize = 12.sp, color = onSurfaceVariantSummary, fontWeight = Medium, modifier = Modifier.basicMarquee())
                !isUidGroup  -> { Text("$appVersionName ($appVersionCode)", 12.sp, …); Text(packageName, 12.sp, …) }
                else         -> { if (sharedUserId.isNotEmpty()) Text(sharedUserId, 12.sp, …); Text(stringResource(R.string.group_contains_apps, affectedApps.size), 12.sp, …) }
            }
        }
        Column(Modifier.padding(start = 16.dp), horizontalAlignment = End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (userId != 0) {
                StatusTag("USER $userId", backgroundColor = primary.copy(alpha = 0.8f), contentColor = onPrimary)
                StatusTag("UID $appId", 同)
            } else {
                StatusTag("UID $appUid", 同)
            }
        }
    }
}
```

**② 授权开关卡（`if (!isSpecialApp)`）**

```kotlin
Card(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
    SwitchPreference(
        startAction = { Icon(MiuixIcons.Symbol.PrivacySecurity.toImageVector(), null, Modifier.padding(end = 4.dp), tint = colorScheme.onBackground) },
        title = stringResource(R.string.superuser),       // “超级用户”
        checked = isRootGranted,
        onCheckedChange = { onProfileChange(profile.copy(allowSu = it)) },
    )
}
```

**③ Profile 模式下拉**

```kotlin
// rootMode = Default / Template / Custom（rememberSaveable）
// nonRootMode = Default / Custom
// dropdownMode = if (isRootGranted) rootMode else nonRootMode

Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
    GlassDropdownPreference(
        backdrop = LocalPageBackdrop.current,
        title = stringResource(R.string.profile),                      // “App Profile”
        items = buildList {
            add(stringResource(R.string.profile_default))              // “默认”
            if (hasTemplate) add(stringResource(R.string.profile_template))   // “模板”
            add(stringResource(R.string.profile_custom))               // “自定义”
        },
        startAction = { Icon(MiuixIcons.Symbol.ContactsCircle.toImageVector(), null, Modifier.padding(end = 4.dp), tint = colorScheme.onBackground) },
        selectedIndex = 按 dropdownMode 映射（无模板时 Custom 索引前移）,
        onSelectedIndexChange = { mode → 切换 rootMode/nonRootMode，并写回 rootUseDefault/rootTemplate },
    )
}
```

**④ 按模式展开的详细配置**（`Spacer(Modifier.height(12.dp))` 之后）

```kotlin
AnimatedVisibility(isRootGranted, enter = fadeIn() + expandVertically()) {
    Card(Modifier.padding(horizontal = 12.dp).padding(bottom = if (rootMode != Default) 12.dp else 0.dp)) {
        AnimatedVisibility(rootMode == Template) { TemplateConfig(profile, onViewTemplate, onManageTemplate, onProfileChange) }
        AnimatedVisibility(rootMode == Custom)   { RootProfileConfig(enabled = true, profile, onProfileChange) }
    }
}
AnimatedVisibility(!isRootGranted) {
    Card(Modifier.padding(horizontal = 12.dp).padding(bottom = if (nonRootMode != Default) 12.dp else 0.dp)) {
        AnimatedVisibility(nonRootMode == Custom) { AppProfileConfig(fixedName = true, profile, enabled = true, onProfileChange) }
    }
}
```

**⑤ 影响的应用列表（`if (isUidGroup)`）**

```kotlin
SmallTitle(text = stringResource(R.string.app_profile_affects_following_apps), modifier = Modifier.padding(top = 4.dp))   // “影响以下应用”
Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
    Spacer(Modifier.height(3.dp))
    affectedApps.forEach { app ->
        BasicComponent(
            startAction = { AppIconImage(packageInfo = app.packageInfo, label = app.label, Modifier.padding(end = 1.dp).size(48.dp)) },
            title = app.label,
            summary = app.displayIdentifier,
            insideMargin = PaddingValues(start = 11.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        )
    }
    Spacer(Modifier.height(3.dp))
}
```

**模板配置 `TemplateConfigMiuix`（`component/profile/TemplateConfigMiuix.kt`）**

```kotlin
@Composable
fun TemplateConfigMiuix(
    modifier: Modifier = Modifier,
    profile: Natives.Profile,
    onViewTemplate: (id: String) -> Unit = {},
    onManageTemplate: () -> Unit = {},
    onProfileChange: (Natives.Profile) -> Unit
)
```
- 无本地模板（`listAppProfileTemplates().isEmpty()`）→ `ArrowPreference(title = app_profile_template_create, startAction = { Icon(Icons.Rounded.Create, null, Modifier.padding(end = 16.dp), tint = onBackground) }, onClick = onManageTemplate)`
- 有模板 →

```kotlin
Column(modifier) {
    GlassDropdownPreference(
        backdrop = LocalPageBackdrop.current,
        title = stringResource(R.string.profile_template),        // “模板”
        items = profileTemplates,
        selectedIndex = profileTemplates.indexOf(template).takeIf { it >= 0 } ?: 0,
        sizing = GlassPopupSizing(maxHeight = 280.dp),
        onSelectedIndexChange = { index ->
            // 选中后 setSepolicy(id, rules) 成功才写回：
            // rootTemplate = id, rootUseDefault = false,
            // uid/gid/groups/capabilities/context/namespace 全取模板值
        },
    )
    ArrowPreference(title = stringResource(R.string.app_profile_template_view), onClick = { onViewTemplate(template) })   // “查看模板”
}
```

**Root 配置 `RootProfileConfigMiuix`（`component/profile/RootProfileConfigMiuix.kt`，538 行）**

```kotlin
@Composable
fun RootProfileConfigMiuix(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    profile: Natives.Profile,
    onProfileChange: (Natives.Profile) -> Unit,
)
```
`Column` 内七段（每段一个 `ArrowPreference` / 下拉，点击弹出各自的编辑面板；面板 = `GlassDialog` + `CheckboxPreference` 列表 + 取消/确认）：

| 段 | 控件 | 标题 | 面板内容 | 写回字段 |
| --- | --- | --- | --- | --- |
| 1 | `SuperEditArrow(title = "UID", defaultValue = profile.uid)` | “UID” | `EditDialog`：`GlassTextField`（仅整数、`KeyboardType.Number`）+ 取消/确认 | `uid` + `rootUseDefault = false` |
| 2 | `SuperEditArrow(title = "GID", defaultValue = profile.gid)` | “GID” | 同上 | `gid` + `rootUseDefault = false` |
| 3 | `GroupsPanel` → `ArrowPreference(profile_groups)` | “组” | `CheckboxPreference` 列表（`Groups.entries`） | `groups = 选中项.map { it.gid }` + `rootUseDefault = false` |
| 4 | `CapsPanel` → `ArrowPreference(profile_capabilities)` | “权能” | `CheckboxPreference` 列表（`Capabilities.entries`） | `capabilities = 选中项.map { it.cap }` + `rootUseDefault = false` |
| 5 | `MountNameSpacePanel` → `GlassDropdownPreference(profile_namespace)` | “挂载命名空间” | items = `[profile_namespace_inherited, profile_namespace_global, profile_namespace_individual]`（继承 / 全局 / 独立） | `namespace` + `rootUseDefault = false` |
| 6 | `RootProfileFlagPanel` → `ArrowPreference(profile_flags)` | “标签” | `CheckboxPreference` 列表（`RootProfileFlags`），`profile_flags_desc_no_new_privs` 作为某一项的摘要 | `flags = it.toRawFlags()`（**不改 `rootUseDefault`**） |
| 7 | `SELinuxPanel` → `ArrowPreference(profile_selinux_context)` | “SELinux” | 面板内两个 `EditText`：`profile_selinux_domain`（域）与 `profile_selinux_rules`（规则） | `context = domain`、`rules = rules` + `rootUseDefault = false` |

所有面板的按钮排布一致：`Row(horizontalArrangement = SpaceBetween) { GlassDialogButton(weight 1f) { Text(android.R.string.cancel) }; Spacer(Modifier.width(20.dp)); GlassDialogButton(weight 1f, role = Primary) { Text(stringResource(R.string.confirm)) } }`，`Spacer(Modifier.height(12.dp))` 置于按钮之前。

**非 root 配置 `AppProfileConfigMiuix`（`component/profile/AppProfileConfigMiuix.kt`）**

```kotlin
Column(modifier) {
    if (!fixedName) EditText(title = profile_name, value = profile.name, onValueChange = { onProfileChange(profile.copy(name = it)) }, enabled = enabled)
    SwitchPreference(
        title = stringResource(R.string.profile_umount_modules),            // “卸载模块”
        summary = stringResource(R.string.profile_umount_modules_summary),  // 见 §0.5 中文表
        checked = if (enabled) profile.umountModules else Natives.isDefaultUmountModules(),
        enabled = enabled,
        onCheckedChange = { onProfileChange(profile.copy(umountModules = it, nonRootUseDefault = false)) },
    )
}
```

**交互**：授权开关即时写回 `allowSu`；模式下拉切换 `rootUseDefault`/`rootTemplate`；各详细项点开对话框编辑；越权失败（`failed_to_update_app_profile` / `failed_to_update_sepolicy` / `su_not_allowed`）通过 Toast 提示。

**数据字段**：`AppProfileUiState{uid: Int, appGroup: SuperUserViewModel.GroupedApps, isUidGroup: Boolean, profile: Natives.Profile, appVersionName, appVersionCode, sharedUserId, affectedApps}`；`Natives.Profile{allowSu, rootUseDefault, rootTemplate, uid, gid, groups: List<Int>, capabilities, context, rules, namespace, flags, umountModules, nonRootUseDefault, name}`。

**本屏中文字符串**

| key | 中文 |
| --- | --- |
| `profile` | App Profile（标题） |
| `superuser` | 超级用户 |
| `profile_default` | 默认 |
| `profile_template` | 模板 |
| `profile_custom` | 自定义 |
| `profile_name` | 名称 |
| `profile_namespace` | 挂载命名空间 |
| `profile_namespace_inherited` | 继承 |
| `profile_namespace_global` | 全局 |
| `profile_namespace_individual` | 独立 |
| `profile_groups` | 组 |
| `profile_flags` | 标签 |
| `profile_flags_desc_no_new_privs` | 禁止从此 Root Profile 的上下文中通过 KernelSU 进一步提升权限 |
| `profile_capabilities` | 权能 |
| `profile_selinux_context` | SELinux |
| `profile_selinux_domain` | 域 |
| `profile_selinux_rules` | 规则 |
| `profile_umount_modules` | 卸载模块 |
| `profile_umount_modules_summary` | 启用该选项后将允许 KernelSU 为本应用还原被模块修改过的文件 |
| `app_profile_affects_following_apps` | 影响以下应用 |
| `app_profile_template_create` | 创建模板 |
| `app_profile_template_view` | 查看模板 |
| `group_contains_apps` | 包含 %d 个应用 |
| `launch_app` | 启动 |
| `force_stop_app` | 强制停止 |
| `restart_app` | 重新启动 |
| `settings` | 设置（MoreCircle 的 contentDescription） |
| `confirm` | 确认 |
| `failed_to_update_app_profile` | 为 %s 更新 App Profile 失败！ |
| `failed_to_update_sepolicy` | 为 %s 更新 SELinux 策略失败 |
| `su_not_allowed` | 无法授予 %s 超级用户权限 |
| `app_profile_template_id` | 模板 ID |
| `app_profile_template_id_invalid` | 模板 ID 不合法 |
| `app_profile_template_id_exist` | 模板 ID 已存在！ |
| `app_profile_template_name` | 名字 |
| `app_profile_template_description` | 描述 |
| `app_profile_template_save` | 保存 |
| `app_profile_template_delete` | 删除 |
| `app_profile_template_edit` | 编辑模板 |
| `app_profile_import_export` | 导入/导出 |
| `app_profile_import_from_clipboard` | 从剪贴板导入 |
| `app_profile_export_to_clipboard` | 导出到剪贴板 |
| `app_profile_template_export_empty` | 没有可以导出的本地模板！ |
| `app_profile_template_import_success` | 导入成功 |
| `app_profile_template_save_failed` | 模板保存失败 |
| `app_profile_template_import_empty` | 剪贴板为空！ |

---

## 3. 组件规格

### 3.1 `BottomBarMiuix`

```kotlin
@Composable
fun BottomBarMiuix(
    blurBackdrop: LayerBackdrop?,
    backdrop: Backdrop,
    navigationBadge: NavigationBadgeState,
    modifier: Modifier,
)
```
- 布局：非悬浮 → `GlassNavigationBar`（`padding(horizontal = 24.dp)`、`widthIn(max = 400.dp)`）；悬浮 → `FloatingBottomBar`（`padding(start = 28.dp, end = 28.dp, bottom = 8.dp + navBarInset 或 28.dp)`）。
- 使用处：`MainActivity.MainScreen` 的 `Scaffold(bottomBar = …)`，由 `LocalUiMode` 分派 `BottomBar`。

### 3.2 `MainPagerState` / `rememberMainPagerState`

```kotlin
class MainPagerState(val pagerState: PagerState, private val coroutineScope: CoroutineScope, private val animatePageChanges: () -> Boolean) {
    var selectedPage: Int; private set
    var isNavigating: Boolean; private set
    fun animateToPage(targetIndex: Int)
    fun syncPage()
}

@Composable
fun rememberMainPagerState(
    pagerState: PagerState,
    coroutineScope: CoroutineScope = rememberCoroutineScope(),
    animatePageChanges: () -> Boolean = { true },
): MainPagerState
```
使用处：`MainActivity.MainScreen`（唯一创建点）；`BottomBarMiuix` / `NavigationRailMiuix` 通过 `LocalMainPagerState` 读取。

### 3.3 `NavigationBadgeState` / `useNavigationRail`

```kotlin
@Immutable
data class NavigationBadgeState(
    val superuserCount: Int = 0,
    val moduleEnabledCount: Int = 0,
    val moduleUpdatableCount: Int = 0,
)

@Composable
fun useNavigationRail(enableFloatingBottomBar: Boolean): Boolean

@Composable
fun BottomBar(blurBackdrop: LayerBackdrop?, backdrop: Backdrop, navigationBadge: NavigationBadgeState, modifier: Modifier = Modifier)

@Composable
internal fun rememberNavigationBadge(index: Int, state: NavigationBadgeState): (@Composable () -> Unit)?
internal fun navigationBadgeFor(index: Int, state: NavigationBadgeState, floating: Boolean = false): (@Composable () -> Unit)?
```

### 3.4 `NavigationRailMiuix` 与页面 insets

```kotlin
@Composable
internal fun NavigationRailMiuix(
    navigationBadge: NavigationBadgeState,
    state: GlassNavigationRailState = rememberMiuixNavigationRailState(),
    content: @Composable () -> Unit,
)

@Composable internal fun rememberMiuixNavigationRailState(): GlassNavigationRailState
@Composable internal fun miuixSafeInsets(): WindowInsets
@Composable internal fun miuixPageHorizontalInsets(): WindowInsets
@Composable internal fun Modifier.miuixPageTopBarInsets(): Modifier
@Composable internal fun WithMiuixPageRailInsets(freeze: () -> Boolean, content: @Composable () -> Unit)

internal val LocalRailTitleAlpha: ProvidableCompositionLocal<() -> Float>
internal val LocalRailCenterObstructionStart: ProvidableCompositionLocal<() -> Dp>
```

### 3.5 `WarningCard`（`component/miuix/WarningCard.kt`）

> 注意：仓库中**不存在** `component/WarningCard.kt`；唯一实现是 `component/miuix/WarningCard.kt`（85 行），`WarningLevel` 在同级 `component/WarningLevel.kt`。

```kotlin
@Composable
fun WarningCard(
    message: String,
    modifier: Modifier = Modifier,
    level: WarningLevel = WarningLevel.Error,
    onClick: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
)

enum class WarningLevel { Error, Notice }
```
布局：
```kotlin
Card(
    modifier = modifier,
    onClick = { onClick?.invoke() },
    colors = CardDefaults.defaultColors(color = level.containerColor(), contentColor = level.contentColor()),
    showIndication = onClick != null,
    pressFeedbackType = PressFeedbackType.Sink,
) {
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = SpaceBetween, verticalAlignment = CenterVertically) {
        Text(message, fontSize = 14.sp)
        action?.invoke()
    }
}
```
配色函数见 §0.6。使用处：主页（6 处）、SU 日志（4 处）。

### 3.6 `StatusTag` / `StatusTagMiuix`

```kotlin
@Composable
fun StatusTag(label: String, modifier: Modifier = Modifier, backgroundColor: Color, contentColor: Color)
// 按 LocalUiMode 分派 StatusTagMiuix / StatusTagMaterial

@Composable
fun StatusTagMiuix(label: String, modifier: Modifier = Modifier, backgroundColor: Color, contentColor: Color) {
    Box(modifier.background(color = backgroundColor, shape = RoundedCornerShape(6.dp))) {
        Text(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            text = label, color = contentColor, fontSize = 9.sp,
            fontWeight = FontWeight(750), maxLines = 1, softWrap = false,
        )
    }
}
```
使用处：主页自定义 LKM 徽标、SuperUser 四个标签、SU 日志摘要标签、App Profile `USER`/`UID` 标签。

### 3.7 搜索体系（`component/miuix/SuperSearchBar.kt`，194 行 + `component/SearchStatus.kt`）

```kotlin
@Stable
data class SearchStatus(
    val label: String,
    val searchText: String = "",
    val current: Status = Status.COLLAPSED,
    val resultStatus: ResultStatus = ResultStatus.DEFAULT,
) {
    fun isCollapsed(): Boolean
    fun shouldExpand(): Boolean
    enum class Status { EXPANDED, COLLAPSED }
    enum class ResultStatus { DEFAULT, EMPTY, LOAD, SHOW }
}

@Composable internal fun GlassSearchRoute(active: Boolean, content: @Composable () -> Unit)
@Composable internal fun SearchStatus.searchPageModifier(): Modifier
@Composable internal fun GlassSearchButton(label: String, onClick: () -> Unit)

@Composable
internal fun SearchStatus.SearchPager(
    onSearchStatusChange: (SearchStatus) -> Unit,
    defaultResult: @Composable (LazyListState, PaddingValues) -> Unit = { _, _ -> },
    result: @Composable (LazyListState, PaddingValues) -> Unit,
)

internal fun Modifier.deferredTopPadding(top: () -> Dp): Modifier
internal val LocalSearchTopPadding: ProvidableCompositionLocal<() -> Dp>
```

- `searchPageModifier()`：`Modifier.graphicsLayer { alpha = rememberGlassSearchBarAlpha(expanded).value }`，展开时再叠加 `focusProperties { onEnter = { cancelFocusChange() } }.focusGroup().clearAndSetSemantics {}`。
- `GlassSearchButton`：`GlassIconButton { Icon(MiuixIcons.Symbol.Search.toImageVector(), contentDescription = label.ifBlank { stringResource(android.R.string.search_go) }, Modifier.size(28.dp)) }`。
- `searchPadding`（结果列表顶部偏移）：

```kotlin
object : PaddingValues {
    override fun calculateLeftPadding(layoutDirection) = 0.dp
    override fun calculateRightPadding(layoutDirection) = 0.dp
    override fun calculateTopPadding() = safePadding.calculateTopPadding() + railPadding() + GlassSearchOverlayDefaults.BarHeight + GlassSearchOverlayDefaults.VerticalPadding * 2
    override fun calculateBottomPadding() = 0.dp
}
```
- `GlassScreenSearch(expanded, routeActive, query, onQueryChange, onDismiss, onExitFinished, label, topInsets = safeInsets.only(Top), bottomInsets = safeInsets.union(WindowInsets.ime).only(Bottom), horizontalInsets, searchPadding, searchTopPadding = railPadding, focusRequester, scrollOffset, modifier = Modifier.zIndex(5f))`
- `scrollOffset` 计算：`totalItemsCount == 0 → 0f`；`firstVisibleItemIndex > 0 → Float.MAX_VALUE`；否则 `(firstVisibleItemScrollOffset - overscroll).coerceAtLeast(0f)`。
- 使用处：SuperUser、Module、Sulog、ModuleRepo（浏览页）。

### 3.8 菜单体系（`component/miuix/GlassListMenu.kt`）

```kotlin
@Composable internal fun GlassMenuHost(content: @Composable () -> Unit)
@Composable internal fun GlassSearchHost(content: @Composable () -> Unit)
@Composable internal fun rememberGlassMenuState(): GlassMenuState
@Composable internal fun GlassMenuLayer(menu: GlassMenuState, content: @Composable BoxScope.() -> Unit)
@Composable internal fun GlassSearchLayer(content: @Composable BoxScope.() -> Unit)

@Composable
internal fun GlassMenuButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tint: Color = MiuixTheme.colorScheme.onSurface,
    content: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
)

@Composable
internal fun GlassMenuItem(text: String, selected: Boolean? = null, onClick: () -> Unit)
```

`GlassMenuButton` 结构：

```kotlin
val anchor = rememberGlassPopupAnchor()
val menu = rememberGlassMenuState()
val dismiss = remember(menu) { menu::dismiss }
GlassMenuLayer(menu) {
    GlassTransformPopup(
        show = menu.isOpen, onDismissRequest = dismiss, anchor = anchor,
        backdrop = LocalPageBackdrop.current,
        anchorContent = { Icon(icon, null, Modifier.size(28.dp), tint = tint) },
    ) { content(dismiss) }
}
GlassIconButton(
    onClick = { if (menu.isOpen) menu.dismiss() else menu.open() },
    modifier = modifier.glassPopupAnchor(anchor, GlassTopAppBarDefaults.ButtonSize / 2, floating = true),
) {
    Icon(icon, contentDescription, Modifier.size(28.dp).glassPopupAnchorContent(anchor), tint = tint)
}
```

- 菜单项在全局 `GlassMenuHost` 层渲染，**不受页面裁剪**；同一时刻只保留一个打开的菜单（`GlassMenuHostState.open()` 会先 `latest?.dismiss()`）。
- `GlassMenuItem`：选中色 `primary`，否则 `onSurfaceContainer`；行高 ≥ `GlassPopupDefaults.ItemMinHeight`(44 dp)，`heightIn(min).padding(horizontal = ItemPressInset).squircleClip(ItemPressRadius).clickable/selectable + MiuixIndication(itemPressedColor()).padding(horizontal = ItemPaddingHorizontal - ItemPressInset, vertical = ItemPaddingVertical)`；`Text(body1.fontSize, Medium)`；`selected != null` 时右侧 `Icon(MiuixIcons.Symbol.Ok, weight = SymbolWeights.Max, Modifier.padding(start = ItemIconGap).size(ItemTickSize), tint = if (selected) color else Color.Transparent)`。
  > 实际项目里与 `GlassPopupItem`（miuix 内建）混用；KernelSU 的菜单内容多数直接调用 `GlassPopupItem`。

### 3.9 对话框体系

`component/dialog/DialogMiuix.kt`（317 行）：

```kotlin
@Composable internal fun GlassModalFocusHost(activeDestination: Any? = null, content: @Composable () -> Unit)

@Composable
internal fun ModalGlassDialog(
    show: Boolean,
    initialFocus: FocusRequester,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    summary: String? = null,
    insideMargin: DpSize = DialogDefaults.insideMargin,
    firstFocus: FocusRequester = initialFocus,
    lastFocus: FocusRequester = initialFocus,
    dismissOnBack: Boolean = true,
    content: @Composable () -> Unit,
)

internal fun Modifier.dialogActionFocus(requester: FocusRequester, enabled: Boolean = true): Modifier

@Composable fun LoadingDialogMiuix(showDialog: MutableState<Boolean>)
@Composable fun ConfirmDialogMiuix(visuals: ConfirmDialogVisuals, confirm: () -> Unit, dismiss: () -> Unit, showDialog: MutableState<Boolean>)
@Composable internal fun GlassConfirmDialog(visuals: ConfirmDialogVisuals, show: Boolean, confirm: () -> Unit, dismiss: () -> Unit)
```

- `GlassModalFocusHost`：维护面板栈（`GlassModalPanel`），进/出对话框时保存/恢复页面焦点；`activeDestination` 变化时不恢复（跨页）。
- `ModalGlassDialog`：包 `GlassDialog`，加焦点组 + `onExit` 环绕（`Next → firstFocus`、`Previous → lastFocus`），并挂 `NavigationBackHandler(isBackEnabled = active && (!show || !dismissOnBack))` 吞掉返回键。
- `LoadingDialogMiuix`：`Box(fillMaxWidth, CenterStart)` > `Row(CenterVertically)`：`InfiniteProgressIndicator(color = onBackground)` + `Text(stringResource(R.string.processing), Modifier.padding(start = 12.dp), fontWeight = Medium)`；`dismissOnBack = false`。
- `GlassConfirmDialog`：`ModalGlassDialog(Modifier.windowInsetsPadding(systemBars.only(Top)), title = visuals.title)`，自定义 `Layout`：先内容（`MarkdownContent` 或 `Text`），再 `Row(SpaceBetween, padding(top = 12.dp))` 两个 `GlassDialogButton(weight = 1f)`（取消 / 确认，中间 `Spacer(20.dp)`），测量时把按钮固定在底部、正文占剩余高度。
- Handle API（`component/dialog/Dialog.kt`）：

```kotlin
@Composable fun rememberLoadingDialog(): LoadingDialogHandle        // showLoading() / withLoading { } / hide()
@Composable fun rememberConfirmDialog(onConfirm: (() -> Unit)? = null, onDismiss: (() -> Unit)? = null): ConfirmDialogHandle
@Composable fun rememberConfirmDialog(callback: ConfirmCallback): ConfirmDialogHandle
// handle.showConfirm(title, content = null, markdown = false, html = false, confirm = null, dismiss = null, restricted = false)
```

`ConfirmDialogVisuals{title, content?, isMarkdown, isHtml, confirm?, dismiss?, isRestricted}`。

### 3.10 `UninstallDialogMiuix`

```kotlin
@Composable
fun UninstallDialogMiuix(show: Boolean, onDismissRequest: () -> Unit)
```
布局见 §2.7。动作映射：

```kotlin
uninstallActions = mapOf(
    PERMANENT          to (FlashIt.FlashUninstall to MiuixIcons.Symbol.DeletedApps),
    RESTORE_STOCK_IMAGE to (FlashIt.FlashRestore  to MiuixIcons.Symbol.RepairMode),
)
```
使用处：设置页（`isLkmMode` 时）。

### 3.11 `ChooseKmiDialogMiuix`

```kotlin
@Composable
fun ChooseKmiDialogMiuix(show: Boolean, onDismissRequest: () -> Unit, onSelected: (String?) -> Unit)
```

```kotlin
GlassDialog(
    backdrop = LocalPageBackdrop.current, show = show,
    title = stringResource(R.string.select_kmi),                                    // “选择 KMI”
    summary = stringResource(R.string.current_kmi, currentKmi.ifBlank { "Unknown" }), // “本设备 KMI 版本：%s”
    onDismissRequest = cancel,
    insideMargin = DpSize(0.dp, 24.dp),
) {
    Column(Modifier.heightIn(max = 500.dp)) {
        LazyColumn(Modifier.weight(1f, fill = false)) {
            items(supportedKMIs) { kmi ->
                CheckboxPreference(
                    title = kmi,
                    summary = if (kmi == currentKmi) stringResource(R.string.current_device_kmi) else null,   // “当前设备的 KMI”
                    insideMargin = PaddingValues(horizontal = 30.dp, vertical = 16.dp),
                    checkboxLocation = CheckboxLocation.End,
                    checked = currentSelection.value == kmi,
                    holdDownState = currentSelection.value == kmi,
                    onCheckedChange = { _ -> currentSelection.value = kmi },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.padding(horizontal = 24.dp), horizontalArrangement = SpaceBetween) {
            GlassDialogButton(onClick = cancel, Modifier.weight(1f)) { Text(android.R.string.cancel, style = textStyles.button) }
            Spacer(Modifier.width(20.dp))
            GlassDialogButton(
                enabled = supportedKMIs.contains(currentSelection.value),
                onClick = { onSelected(currentSelection.value); onDismissRequest() },
                modifier = Modifier.weight(1f), role = GlassDialogButtonRole.Primary,
            ) { Text(stringResource(R.string.confirm), style = textStyles.button) }
        }
    }
}
```
数据来源：`getSupportedKmis()` / `getCurrentKmi()`（`produceState` 异步）。使用处：安装流程选择 KMI。

### 3.12 `RebootListPopupMiuix`

```kotlin
@Composable
fun RebootListPopupMiuix(modifier: Modifier = Modifier)
```
```kotlin
KsuIsValid {
    val onReboot = rememberRebootAction()
    GlassMenuButton(
        icon = MiuixIcons.Symbol.Close2.toImageVector(),
        contentDescription = stringResource(R.string.reboot),     // “重启”
        modifier = modifier, tint = colorScheme.onBackground,
    ) { dismiss ->
        getRebootListOption().forEach { option ->
            GlassPopupItem(text = stringResource(option.labelRes), onClick = { dismiss(); onReboot(option.reason) })
        }
    }
}
```
`RebootListOption(@StringRes labelRes: Int, reason: String)`，列表与顺序：

| 条件 | labelRes | 中文 | reason |
| --- | --- | --- | --- |
| 恒在 | `reboot` | 重启 | `""` |
| `isRebootingUserspaceSupported` | `reboot_userspace` | 用户空间重启 | `"userspace"` |
| 恒在 | `reboot_soft` | 软重启 | `"soft_reboot"` |
| 恒在 | `reboot_recovery` | 重启到 Recovery | `"recovery"` |
| 恒在 | `reboot_bootloader` | 重启到 Bootloader | `"bootloader"` |
| 恒在 | `reboot_download` | 重启到 Download | `"download"` |
| 恒在 | `reboot_edl` | 重启到 EDL | `"edl"` |

`rememberRebootAction()`：若 `Natives.isLateLoadMode && reason.isEmpty()`，先弹 `rememberConfirmDialog(title = reboot, content = jailbreak_reboot_warning)` 二次确认。使用处：主页顶栏。

### 3.13 `AppIconImage`（`component/AppIconImage.kt`）

```kotlin
@Composable fun AppIconImage(modifier: Modifier = Modifier, applicationInfo: ApplicationInfo, label: String)
@Composable fun AppIconImage(modifier: Modifier = Modifier, packageInfo: PackageInfo, label: String)
```
- 目标尺寸固定按 48 dp 取 bitmap（`targetSizePx = 48.dp.roundToPx()`），实际显示尺寸由调用方 `Modifier.size(...)` 决定（48/40/64 dp）。
- 命中缓存 → 直接 `Image(fillMaxSize, contentDescription = label)`；未命中 → `Crossfade(tween(150), label = "IconFade")`，加载中显示 `PlaceHolderBox`（`padding(4.dp).clip(RoundedCornerShape(12.dp)).background(secondaryContainer)`）。
- 刻意不用 miuix `Icon`，以避免图标被 tint。
- 使用处：SuperUser `GroupItem`(48)/`SimpleAppItem`(40)、App Profile 头部(64)/影响列表(48)。

### 3.14 `ScrollToTopOnChange`（`component/ScrollToTop.kt`）

```kotlin
@Composable
fun ScrollToTopOnChange(
    listState: LazyListState,
    vararg keys: Any?,
    onScrolledToTop: () -> Unit = {},
    isBusy: () -> Boolean = { false },
    observedList: () -> Any?,
)

suspend fun scrollToTopAfterListSettles(listState: LazyListState, isBusy: () -> Boolean = { false }, observedList: () -> Any?): Unit
```
- 常量：`LIST_QUIET_MILLIS = 250L`、`LIST_SETTLE_TIMEOUT_MS = 3000L`。
- 行为：`keys` 变化时（且不是首次组合）先 `requestScrollToItem(0)`，再逐帧钉住顶部，直到 `observedList` 连续 250 ms 无变化且 `!isBusy()`，最多 3 s；结束时再补一次 `requestScrollToItem(0)`。
- **首次组合与导航返回不滚动**（`NavDisplay` 重建页面会重置记忆）。
- 使用处：SuperUser（key = sortConfig、showSystemApps、showOnlyPrimaryUserApps、refreshTick）、SU 日志（key = selectedFilters、selectedFilePath）。

### 3.15 `KsuIsValid`（`component/KsuValidCheck.kt`）

```kotlin
@Composable
fun KsuIsValid(content: @Composable () -> Unit) {
    val isManager = Natives.isManager
    val ksuVersion = if (isManager) Natives.version else null
    if (ksuVersion != null) content()
}
```
使用处：设置卡 1/3/4/5、`RebootListPopupMiuix`、模块相关入口。

### 3.16 `DropdownItem`（`component/miuix/DropdownItem.kt`）

```kotlin
@Composable
fun DropdownItem(
    modifier: Modifier = Modifier,
    text: String,
    optionSize: Int,
    index: Int,
    dropdownColors: DropdownColors = DropdownDefaults.dropdownColors(),
    onSelectedIndexChange: (Int) -> Unit,
)
```
`Row(clickable.background(dropdownColors.containerColor).padding(horizontal = 20.dp).padding(top = if (index == 0) 20.dp else 12.dp, bottom = if (index == optionSize - 1) 20.dp else 12.dp), CenterVertically)` + `Text(fontSize = MiuixTheme.textStyles.body1.fontSize, fontWeight = Medium, color = dropdownColors.contentColor)`。
> 本仓库里它是自定义下拉项模板（首个/末个选项额外 20 dp 到边缘）；实际下拉开合多用 miuix `GlassDropdownPreference`。

### 3.17 `ScaleDialog`（`component/miuix/ScaleDialog.kt`）

```kotlin
@Composable
fun ScaleDialog(show: Boolean, onDismissRequest: () -> Unit, volumeState: () -> Float, onVolumeChange: (Float) -> Unit)
```
```kotlin
GlassDialog(backdrop = LocalPageBackdrop.current, show, title = stringResource(R.string.settings_page_scale), summary = "80% - 110%", onDismissRequest) {
    val field = remember(show) { TextFieldState((volumeState() * 100).toInt().toString()) }
    GlassTextField(Modifier.padding(bottom = 16.dp), state = field, lineLimits = TextFieldLineLimits.SingleLine,
        inputTransformation = InputTransformation { if (!asCharSequence().all(Char::isDigit)) revertAllChanges() },
        trailingIcon = { Text("%", Modifier.padding(horizontal = 16.dp), color = onSurfaceVariantActions) })
    Row(horizontalArrangement = SpaceBetween) {
        GlassDialogButton(onClick = onDismissRequest, Modifier.weight(1f)) { Text(android.R.string.cancel, style = textStyles.button) }
        Spacer(Modifier.width(20.dp))
        GlassDialogButton(onClick = {
            val clamped = field.text.toString().toIntOrNull()?.coerceIn(80, 110) ?: (volumeState() * 100).toInt()
            onVolumeChange(clamped / 100f); onDismissRequest()
        }, Modifier.weight(1f), role = Primary) { Text(android.R.string.ok, style = textStyles.button) }
    }
}
```
使用处：主题设置页「界面缩放」。

### 3.18 `SendLogDialog`（`component/miuix/SendLogDialog.kt`）

```kotlin
@Composable
fun SendLogDialog(show: Boolean, onDismissRequest: () -> Unit, loadingDialog: LoadingDialogHandle)
```
布局见 §2.7。使用处：设置页「发送日志」。

### 3.19 `EditText` / `SuperEditArrow`（`component/miuix/`)

```kotlin
@Composable
fun EditText(
    modifier: Modifier = Modifier,
    title: String,
    value: String,
    onValueChange: (String) -> Unit = {},
    summary: String? = null,
    textHint: String = "",
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    titleColor: BasicComponentColors = EditTextDefaults.titleColor(),
    summaryColor: BasicComponentColors = EditTextDefaults.summaryColor(),
    rightActionColor: BasicComponentColors = EditTextDefaults.rightActionColors(),
    isError: Boolean = false,
)

@Composable
fun SuperEditArrow(
    modifier: Modifier = Modifier,
    title: String,
    titleColor: BasicComponentColors = BasicComponentDefaults.titleColor(),
    defaultValue: Int = -1,
    summaryColor: BasicComponentColors = BasicComponentDefaults.summaryColor(),
    startAction: @Composable (() -> Unit)? = null,
    insideMargin: PaddingValues = BasicComponentDefaults.InsideMargin,
    enabled: Boolean = true,
    onValueChange: ((Int) -> Unit)? = null,
)
```
- `EditText`：`Box(clickable(indication = null){ if (enabled) 聚焦 }.heightIn(min = 56.dp).fillMaxWidth().padding(EditTextDefaults.InsideMargin))` 内 `Layout`：左列标题（`headline1.fontSize`、Medium）+ 可选 summary（`body2.fontSize`），右侧 `BasicTextField(textStyle = main.copy(textAlign = End))`；错误时文本色 `Color.Red.copy(alpha = if (isSystemInDarkTheme()) 0.3f else 0.6f)`；光标色 `colorScheme.primary`；空值时显示 `textHint`。
- `SuperEditArrow`：`ArrowPreference(title, summary = defaultValue.toString(), onClick = { field = TextFieldState(...); showDialog = true }, holdDownState = showDialog)` + `EditDialog`（`GlassDialog` + `GlassTextField` + 数字键盘 + 取消/确认，确认在内容为 `"-"` 时禁用）。
- 使用处：Root Profile 的 UID/GID（`SuperEditArrow`）、App Profile 名称与 SELinux 域/规则（`EditText`）。

### 3.20 `RepoModuleIcon` / `formatStarCount` / `RepoStarsMiuix` / `MiuixTag` / `RepoBadgesMiuix`

```kotlin
@Composable internal fun rememberRepoIconLoader(): RepoIconLoader
@Composable internal fun RepoModuleIcon(loader: RepoIconLoader, url: String?, modifier: Modifier = Modifier, size: Dp = 24.dp)
fun formatStarCount(count: Int): String
@Composable private fun RepoStarsMiuix(stars: Int?, modifier: Modifier = Modifier)
@Composable private fun MiuixTag(text: String, background: Color, tint: Color)
@Composable private fun RepoBadgesMiuix(metamodule: Boolean, isScript: Boolean, installState: RepoInstallState)
```
- `RepoModuleIcon` 只在 bitmap 就绪时渲染（`clip(RoundedCornerShape(6.dp))`），不显示占位。
- `formatStarCount`：`<1000` 原样；`<1_000_000` 用 `k`；否则 `M`；`value >= unit * 100` 时整数（`123k`），否则一位小数（`1.2k`）。
- 使用处：模块仓库浏览页/搜索结果。

### 3.21 `ExpandableDescriptionText`

```kotlin
@Composable
internal fun ExpandableDescriptionText(
    text: String,
    expanded: Boolean,
    maxLinesLimit: Int,
    modifier: Modifier = Modifier,
    fontSize: TextUnit,
    color: Color,
    textDecoration: TextDecoration? = null,
    onCanExpandChange: (Boolean) -> Unit = {},
)
```
使用处：模块卡描述（`maxLinesLimit = LocalModuleDescriptionMaxLines.current`）、仓库卡摘要。

---

## 4. 依赖清单

### 4.1 版本锚点

```toml
[versions]
miuix = "0.9.5-rc05"
kotlin = "2.5.0"
compose-bom = "2026.12.00"
activity-compose = "1.13.0"
navigationevent = "1.2.0"
materialkolor = "6.1.0"
```

`app/build.gradle.kts` 关键片段：

```kotlin
implementation(platform(libs.androidx.compose.bom))
implementation(libs.androidx.compose.ui)
implementation(libs.androidx.compose.foundation)
implementation(libs.androidx.compose.material3)
implementation(libs.androidx.compose.material.icons.extended)
implementation(libs.androidx.activity.compose)
implementation(libs.androidx.core.splashscreen)
implementation(libs.androidx.navigationevent.compose)

// miuix 0.9.5-rc05 —— 六个模块必须同版本
implementation(libs.miuix.ui)
implementation(libs.miuix.icons.symbol)
implementation(libs.miuix.nav)
implementation(libs.miuix.preference)
implementation(libs.miuix.blur)
implementation(libs.miuix.glass)

implementation(libs.material.kolor)
implementation(libs.commonmark)
implementation(libs.commonmark.ext.gfm.tables)
implementation(libs.commonmark.ext.gfm.strikethrough)
implementation(libs.commonmark.ext.autolink)
implementation(libs.commonmark.ext.task.list.items)
implementation(libs.jsoup)
implementation(libs.androidsvg)
implementation(libs.syntaxmp.tokenizer)
implementation(libs.appiconloader)
implementation(libs.androidx.webkit)
implementation(platform(libs.okhttp.bom))
```

> 版本必须整体对齐：`miuix-*` 六个 artifact 必须同一 `0.9.5-rc05`；`compose-bom` 必须晚于 miuix 编译所用版本（本项目 `2026.12.00`）。

### 4.2 composable 来源归属表（复刻时必须严格区分）

| Composable / API | 来源 | 包 |
| --- | --- | --- |
| `MiuixTheme`, `MiuixTheme.colorScheme`, `MiuixTheme.textStyles`, `MiuixTheme.isDynamicColor` | miuix-ui | `top.yukonga.miuix.kmp.theme` |
| `ThemeController`, `ColorSchemeMode`, `ThemePaletteStyle`, `ThemeColorSpec`, `rememberMiuixThemeController` | miuix-ui | `top.yukonga.miuix.kmp.theme` |
| `Scaffold`, `Card`, `CardDefaults`, `SmallTitle`, `SmallTitleDefaults`, `BasicComponent`, `BasicComponentDefaults`, `BasicComponentColors`, `Text`, `Icon`, `IconButton`, `TextButton`, `ButtonDefaults`, `Switch`, `HorizontalDivider`, `InfiniteProgressIndicator`, `Badge`, `BadgedBox`, `MiuixIndication`, `SnackbarHost`, `SnackbarHostState`, `SnackbarDuration`, `SnackbarResult`, `PullToRefresh`, `rememberPullToRefreshState`, `RefreshState`, `MiuixScrollBehavior`, `ScrollBehavior`, `MiuixScrollBehaviorDefaults`, `Slider`, `squircleClip` | miuix-ui | `top.yukonga.miuix.kmp.basic` / `.utils` / `.theme` |
| `MiuixIcons.Symbol.*`, `SymbolWeights`, `toImageVector(weight)` | miuix-icons-symbol | `top.yukonga.miuix.kmp.icon` / `.icon.symbol` / `.symbol` |
| `NavDisplay`, `NavDisplayEffects`, `NavSwipeDirection`, `Navigator`, `rememberNavigator`, `NavKey`, `entry`, `resultBackStack`, `setResult` | miuix-nav | `top.yukonga.miuix.kmp.nav`（仓库内封装于 `ui/navigation3/`） |
| `SwitchPreference`, `ArrowPreference`, `CheckboxPreference`, `CheckboxLocation`, `EditPreference` | miuix-preference | `top.yukonga.miuix.kmp.preference` |
| `LayerBackdrop`, `rememberLayerBackdrop`, `Modifier.layerBackdrop`, `Modifier.textureBlur`, `Modifier.progressiveTextureBlur`, `BlurColors`, `BlendColorEntry`, `BlurBlendMode`, `ProgressiveBlur`, `BgEffectBackground`, `isRuntimeShaderSupported` | miuix-blur | `top.yukonga.miuix.kmp.blur` |
| `GlassTopAppBar`, `GlassTopAppBarDefaults`, `GlassIconButton`, `GlassDialog`, `GlassDialogButton`, `GlassDialogButtonRole`, `DialogDefaults`, `GlassCard`, `GlassCardDefaults`, `GlassTextField`, `TextFieldState`, `TextFieldLineLimits`, `InputTransformation`, `GlassDropdownPreference`, `GlassPopupSizing`, `GlassPopupDefaults`, `GlassPopupItem`, `GlassSegmentedTabRow`, `GlassFloatingActionButton`, `GlassFloatingActionButtonDefaults`, `GlassNavigationBar`, `GlassNavigationItem`, `GlassNavigationRail`, `GlassNavigationRailState`, `GlassNavigationRailDefaults`, `rememberGlassNavigationRailState`, `GlassTransformPopup`, `GlassPopupAnchor`, `rememberGlassPopupAnchor`, `glassPopupAnchor`, `glassPopupAnchorContent`, `GlassScreenSearch`, `GlassSearchOverlayDefaults`, `GlassSearchBarTransition`, `glassSearchBarTransition`, `rememberGlassSearchBarAlpha`, `GlassMenuButton`(项目封装), `GlassConfirmDialog`(项目封装) | miuix-glass | `top.yukonga.miuix.kmp.glass` |
| `NavDisplay` 配套的 `rememberNavigationEventState`, `NavigationEventInfo`, `NavigationBackHandler`, `dropUnlessResumed` | androidx | `androidx.navigationevent.compose` |
| `HorizontalPager`, `PagerState`, `rememberPagerState`, `PagerNavigationSpringSpec`, `springAnimateToPage`, `flingBehavior`, `pageNestedScrollConnection`, `focusRestorer`, `scrollEndHaptic`(miuix) / `overscrollEffect`(compose) | 混合：Pager 系 androidx，`scrollEndHaptic` 与 `overScrollVertical` 来自 miuix | `androidx.compose.foundation.pager` / `top.yukonga.miuix.kmp.utils` |
| `enableEdgeToEdge`, `SystemBarStyle`, `installSplashScreen` | androidx | `androidx.activity` / `androidx.core.splashscreen` |
| `Icons.Rounded.Add / PlayArrow / Code / Undo / Delete / ErrorOutline / CheckCircleOutline / Create` | androidx material-icons-extended | `androidx.compose.material.icons.rounded` |
| `NavDisplayEffects(cornerClipRadius = …)` | miuix-nav | 同上 |
| `LocalWindowInfo`, `WindowInsets.systemBars/captionBar/displayCutout/ime`, `WindowInsetsSides` | androidx | `androidx.compose.foundation.layout` |
| `Modifier.overScrollVertical` | miuix | `top.yukonga.miuix.kmp.utils`（项目内 `util/TopAppBarScroll.kt` 封装为 `overScrollTopAppBar`） |

### 4.3 0.9.5-rc05 相对 0.9.4 的新 API 使用核查

| 检查项 | 结论 | 证据 |
| --- | --- | --- |
| 是否使用 `miuix-icons-symbol`（0.9.5 才独立成 artifact） | **是** | `build.gradle.kts:235` `implementation(libs.miuix.icons.symbol)`；全项目图标均为 `MiuixIcons.Symbol.*.toImageVector(weight = SymbolWeights.Medium/Max/Regular)`，例如 `MainScreen` 底栏、`HomeMiuix` 的 `Tags/Processor/PhoneBackupRestore/FingerprintFacePassword/Security2/Filter/Favorites/BookCourseSchedule` |
| 是否使用 `miuix-glass`（0.9.5 才独立成 artifact） | **是** | `build.gradle.kts:239` `implementation(libs.miuix.glass)`；`GlassTopAppBar`/`GlassDialog`/`GlassSegmentedTabRow`/`GlassScreenSearch`/`GlassFloatingActionButton`/`GlassNavigationRail` 均来自 `top.yukonga.miuix.kmp.glass` |
| 是否使用 `GlassTopAppBar` 的 `contentModifier` + `glassSearchBarTransition` | 是 | 4 个可搜索屏的公共写法（SuperUser/Module/Sulog/ModuleRepo） |
| 是否使用 `GlassTopAppBar(backgroundAlpha = {...})` 函数型参数 | 是 | SuperUser/Module/Sulog/ModuleRepo/仓库详情/关于 |
| 是否使用 `GlassTopAppBar(titleAlpha = {...}, centerObstructionStart = {...})` | 是 | 配合 `NavigationRailMiuix` 的侧栏联动；Home/Module/Settings/SuperUser |
| 是否使用 `GlassPopupSizing(maxHeight = …)` | 是 | `TemplateConfigMiuix`（280 dp） |
| 是否使用 `CheckboxPreference(checkboxLocation = CheckboxLocation.End)` | 是 | `ChooseKmiDialogMiuix` |
| 是否使用 `Modifier.squircleClip` + `GlassPopupDefaults.ItemPressRadius` | 是 | 项目自定义 `GlassMenuItem` |
| 是否使用 `miuix-icons-material` / `miuix-shapes` / `miuix-datetime` | **否** | 依赖表未声明，源码无 import |
| 是否自建 `ColorScheme`（绕过 miuix 主题） | **否**（miuix 分支） | `MiuixTheme.kt` 只构造 `ThemeController` |

### 4.4 在别的工程里对齐版本的最小步骤

1. `libs.versions.toml` 里锁死 `miuix = "0.9.5-rc05"` 与 `compose-bom = "2026.12.00"`（bom 不能低于 miuix 编译版本，否则 `GlassSegmentedTabRow`/`squircleClip` 等 API 会解析失败）。
2. 六个 miuix artifact **必须同时引入**——`miuix-glass` 依赖 `miuix-blur` 与 `miuix-ui`，`miuix-nav` 依赖 `navigationevent`；少引一个会得到 `NoClassDefFoundError: top.yukonga.miuix.kmp.glass.*`。
3. `minSdk` 至少要覆盖 `isRuntimeShaderSupported()`（RuntimeShader 需 API 33）；本项目对 `enableBlur` 的开关还额外要求 `SDK_INT >= TIRAMISU`（33），对 `BgEffectBackground` 额外要求 `VANILLA_ICE_CREAM`（35）。
4. 主题只用 `MiuixTheme(controller = …)` 包裹，不要在外层再套 material3 主题（会污染 `LocalContentColor`）。
5. 顶栏/底栏/对话框一律走 `Glass*`，`Card`/`SwitchPreference`/`ArrowPreference` 走普通 miuix 组件——两套在 0.9.5 中是刻意分开的：`Glass*` 需要 `backdrop`，普通组件不需要。

---

## 附录 A：文件与行数索引（源码侧）

| 文件 | 行数 |
| --- | --- |
| `ui/MainActivity.kt` | 625 |
| `ui/theme/MiuixTheme.kt` | 90 |
| `ui/theme/Theme.kt` | 202 |
| `ui/theme/Colors.kt` | 21 |
| `ui/component/bottombar/BottomBar.kt` | 171 |
| `ui/component/bottombar/BottomBarMiuix.kt` | 176 |
| `ui/component/bottombar/NavigationRailMiuix.kt` | 268 |
| `ui/component/miuix/WarningCard.kt` | 85 |
| `ui/component/miuix/SuperSearchBar.kt` | 194 |
| `ui/component/miuix/GlassListMenu.kt` | 279 |
| `ui/component/miuix/DropdownItem.kt` | 43 |
| `ui/component/miuix/ScaleDialog.kt` | 60 |
| `ui/component/miuix/SendLogDialog.kt` | 147 |
| `ui/component/miuix/EditText.kt` | 191 |
| `ui/component/miuix/SuperEditArrow.kt` | 152 |
| `ui/component/dialog/DialogMiuix.kt` | 317 |
| `ui/component/dialog/Dialog.kt` | 375 |
| `ui/component/uninstalldialog/UninstallDialogMiuix.kt` | 142 |
| `ui/component/choosekmidialog/ChooseKmiDialogMiuix.kt` | 99 |
| `ui/component/rebootlistpopup/RebootListPopupMiuix.kt` | 40 |
| `ui/component/statustag/StatusTagMiuix.kt` | 31 |
| `ui/component/AppIconImage.kt` | 100 |
| `ui/component/ScrollToTop.kt` | 89 |
| `ui/screen/home/HomeMiuix.kt` | 722 |
| `ui/screen/superuser/SuperUserMiuix.kt` | 525 |
| `ui/screen/sulog/SulogMiuix.kt` | 565 |
| `ui/screen/install/InstallMiuix.kt` | 377 |
| `ui/screen/module/ModuleMiuix.kt` | 1018 |
| `ui/screen/modulerepo/ModuleRepoMiuix.kt` | 1363 |
| `ui/screen/settings/SettingsMiuix.kt` | 325 |
| `ui/screen/colorpalette/ColorPaletteScreenMiuix.kt` | 643 |
| `ui/screen/about/AboutMiuix.kt` | 414 |
| `ui/screen/appprofile/AppProfileMiuix.kt` | 587 |
| `ui/util/WindowSize.kt` | 17 |
| `ui/util/BlurExt.kt` | 12 |
| `ui/util/TopAppBarScroll.kt` | 20 |
| `res/values-zh-rCN/strings.xml` | 372 |

## 附录 B：复刻检查清单

- [ ] `miuix` 六模块同版本引入，`compose-bom ≥ 2026.12.00`
- [ ] `MiuixTheme(controller = ThemeController(...))` 包裹全应用，`LocalContentColor = onBackground`
- [ ] `enableEdgeToEdge` 双透明 + `isNavigationBarContrastEnforced = false`
- [ ] 45 个 `Glass*` 组件都传了 `backdrop`（页级或 `LocalPageBackdrop`）
- [ ] 主页面 `LazyColumn` 使用 `contentPadding = innerPadding`（不是 `padding(innerPadding)`）+ `overscrollEffect = null`
- [ ] 顶栏 `isContentScrolled` + `backgroundAlpha` 由 `rememberTopBarOverlap(...)` 驱动
- [ ] 卡片水平外边距 12 dp、卡间距 12 dp、`insideMargin` 按屏区分
- [ ] 840 dp 阈值与悬浮底栏互斥规则
- [ ] `StatusTag` 9 sp / FontWeight(750) / 圆角 6 dp
- [ ] 所有 `ChevronBackward`/`ChevronForward` 在 RTL 下 `scaleX = -1f`
- [ ] 图标全部 `MiuixIcons.Symbol.*`（个别按钮用 `Icons.Rounded.*`，与源码一致）
- [ ] 12 个屏幕的中文文案逐一比对 `values-zh-rCN/strings.xml`

