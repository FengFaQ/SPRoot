# SPRoot UI 复刻契约（KernelSU → SPRoot）

本文件是 KernelSU UI 逐页移植的**唯一共享契约**。所有参与移植的代理在动手前必须完整阅读。

## 0. 总目标

把 `https://github.com/tiann/KernelSU` 的 manager UI **完全复刻**到 SPRoot，
再把 KernelSU 的功能用 SPRoot 已有能力实现。**UI 层要求像素级贴齐**：
间距、字号、字重、圆角、动画时长与缓动、玻璃层次、颜色语义，全部照抄 KSU，
不要"顺手优化"，不要引入 SPRoot 旧风格（`SectionCard` / `InfoRow` / `StatusBadge` /
`NavigationBar` / `BlurredBar` 一律淘汰）。

## 1. 路径与包名

| 角色 | 路径 |
| --- | --- |
| SPRoot 工程根 | `D:\dsh\SPROOT` |
| SPRoot UI 根 | `D:\dsh\SPROOT\app\src\main\java\com\sproot\manager\ui` |
| SPRoot 包名 | `com.sproot.manager`（UI 为 `com.sproot.manager.ui`） |
| KSU 参考实现 | `D:\dsh\KernelSU\manager\app\src\main\java\me\weishu\kernelsu\ui` |
| miuix 公开 API 转储 | `D:\dsh\.111\tmp\miuix-api.txt`（`javap -public`，按 `##### MODULE` 分段） |

## 2. 硬约束（违反即返工）

1. **禁止本地编译**。用户明确要求：本机不得运行 gradle / cargo / 任何构建，也禁止跑大型工程。
   代码正确性靠"读 AAR 签名 + 逐行照抄 KSU"保证，编译验证走 GitHub Actions。**不要执行 `gradlew`。**
2. **禁止 git 操作**（add/commit/push）。由主代理统一提交。
3. **不得新增依赖**。离线依赖缓存已锁定，以下**不可用**（引入必然构建失败）：
   `androidx.compose.material3`、`androidx.compose.material`（含 material-icons-extended）、
   `me.zhanghai.android.appiconloader`、`com.caverock:androidsvg`。
   可用：`miuix.ui/nav/preference/blur/material/glass/icons-symbol`、`androidx.navigationevent.compose`、
   `androidx.lifecycle.runtime.compose`、compose-bom 2026.12.00。
4. **SPRoot 无 INTERNET 权限**（`AndroidManifest.xml` 明确不申请）。KSU 里一切联网功能
   （模块仓库 ModuleRepo、模块更新检查与下载、在线文档跳转、发日志上传）**不移植，UI 也不留假入口**。
5. **字符串硬编码中文**（SPRoot 既有约定，`res/values/strings.xml` 只有 `app_name`）。
   不要新增 `stringResource` 引用，除非该键确实已存在于 `strings.xml`。
6. 文件统一 UTF-8，KDoc 中文，保留 KSU 原注释的意图（可翻译成中文，但不要删掉解释"为什么"的注释）。

## 3. 已建好的基础设施（直接用，不要重复实现）

### `ui/util/`
- `ContentPadding.kt`：`PaddingValues.withContentPadding(extraTop: Dp = 0.dp, bottom: Dp? = null)`、`.horizontalOnly()`、`.verticalOnly()`
- `TopAppBarScroll.kt`：`rememberTopBarOverlap(listState, scrollBehavior, hasList = true)`、`Modifier.overScrollTopAppBar(scrollBehavior)`
- `WindowSize.kt`：`shouldShowSplitPane()`（可用宽度 ≥ 840dp）
- `BlurExt.kt`：`LocalPageBackdrop`（`compositionLocalOf<LayerBackdrop?>`）、`rememberBlurBackdrop(enableBlur: Boolean)`
- `Clipboard.kt`：`Context.copyToClipboard(label, text)`、`maskSecret(raw)` —— **必须在主线程调用**（内部有 `Toast`，后台线程会抛 `Can't toast on a thread that has not called Looper.prepare()`）
- `UiPrefs.kt`：页面级视图偏好的持久化（`PREFS = "sproot_ui"`，枚举**按名字**存）——`loadAuthSortName`/`saveAuthSortName`（KSU 四维：NAME / PACKAGE_NAME / INSTALL_TIME / UPDATE_TIME）、`loadAuthSortReversed`/`saveAuthSortReversed`、`loadAuthShowSystemApps`/`saveAuthShowSystemApps`（默认 false）、`loadModuleSortEnabledFirst`/`saveModuleSortEnabledFirst`、`loadModuleSortActionFirst`/`saveModuleSortActionFirst`（两个独立布尔，默认 false，旧单选键 `ENABLED_FIRST` 自动迁移）。授权页不再有 KSU 之外的筛选/重读菜单项。
  **为什么必须落盘**：主分页是 `HorizontalPager(beyondViewportPageCount = 1)`，离开两屏之外的页面会被回收（composition 销毁），`remember { mutableStateOf(...) }` 里的排序/筛选随之丢回默认值。KSU 存在 `SettingsRepository`（`superuserSortOption` / `showSystemApps` 等），SPRoot 对应本对象。
  与 `ThemePrefs` 分库的理由：主题偏好属于「外观」（换主题整棵树重算），这些是「列表怎么摆」，混进 `AppSettings` 只会让数据类变胖。
  枚举按名字（不按序号）存取 —— 序号存法在枚举增删成员时会静默错位。调用方用 `entries.firstOrNull { it.name == raw } ?: 默认值` 自行匹配，所以本对象不需要知道各页面的私有枚举类型。

### `ui/component/`
- `SearchStatus.kt`：`@Stable data class SearchStatus(label, searchText = "", current: Status = Status.COLLAPSED, resultStatus: ResultStatus = ResultStatus.DEFAULT)` + `isCollapsed()` / `shouldExpand()`；**`Status` 与 `ResultStatus` 是顶层 enum**
- `ObserveAsEvents.kt`：`ObserveAsEvents(events: Flow<T>, minActiveState, onEvent)`
- `ScrollToTop.kt`：`ScrollToTopOnChange(listState, vararg keys, onScrolledToTop, isBusy, observedList)`
- `KeyEventBlocker.kt`：`Modifier.moveFocusOnTab()`、`KeyEventBlocker(predicate)`

### `ui/components/`（遗留目录，四个）
- `StatusTag.kt`：`StatusTag(label, modifier, backgroundColor, contentColor)`
- `WarningCard.kt`：`WarningCard(message, modifier, level: WarningLevel, onClick, action)`、`enum WarningLevel { Error, Notice }`
- `ConfirmDialog.kt`：`ConfirmDialog(show, title, message, onConfirm, onDismiss, confirmText, dismissText)`
- `RebootMenu.kt`：`RebootMenuButton(modifier)` —— KSU `RebootListPopupMiuix()` 的对应物（`GlassMenuButton` + `Close2` 图标 + `GlassPopupItem` 列表），每个选项都先过一道 `ConfirmDialog`，真正执行在 `core/Reboot.kt`。放在这里是因为它和 `ConfirmDialog` 同属「KSU 组件对应物」，不是可随意复用的通用控件。
- 已删除：`Widgets.kt`（`SectionCard`/`InfoRow`/`StatusBadge`/`LogPanel`/`ActionRow`/`HSpacer`/`VSpacer`/`BodyText`/`formatTime` 全为零引用死代码）；`copyToClipboard`/`maskSecret` 已迁到 `ui/util/Clipboard.kt`。

### `ui/component/miuix/`
- `GlassListMenu.kt`：`GlassMenuHost`、`GlassSearchHost`、`GlassMenuLayer`、`GlassSearchLayer`、`GlassMenuButton(icon, contentDescription, modifier, tint, content)`、`GlassMenuItem`、`rememberGlassMenuState`
- `SuperSearchBar.kt`：`Modifier.deferredTopPadding(top: () -> Dp)`、`LocalSearchTopPadding`、`GlassSearchRoute(active, content)`、`SearchStatus.searchPageModifier()`、`GlassSearchButton(label, onClick)`、`SearchStatus.SearchPager(onSearchStatusChange, defaultResult, result)`
- `GlassScreenSearch.kt`：`GlassScreenSearch(...)`（由 `SearchPager` 内部调用，页面一般不用直接调）

### `ui/component/bottombar/`
- `LocalMainPagerState`、`MainPagerState`（`selectedPage` / `isNavigating` / `animateToPage` / `syncPage`）、`rememberMainPagerState(pagerState, coroutineScope, animatePageChanges: () -> Boolean)`
- `NavigationBadgeState(pendingAuthCount, moduleEnabledCount)`、`badgeFor`、`rememberNavigationBadge`
- `NavigationBadgeReporter` + `LocalNavigationBadgeReporter` + `rememberNavigationBadgeReporter()`：**页面拿到数据后上报计数**（`reportPendingAuthCount` / `reportEnabledModuleCount`），`AppRoot` 不重复拉取。与 KSU 的字段差异：KSU `superuserCount` = 已授权应用数（Accent），SPRoot 上报的是**待授权数**（`AuthState.ASK`，Alert 色）；KSU `moduleUpdatableCount` 因无 INTERNET 去掉。
- `BottomBarDestination { Home, Auth, Module, Setting }`（`label: String` 中文，`icon: ImageVector`）
- `BottomBar`、`BottomBarMiuix`、`useNavigationRail()`、`NavigationRailMiuix(navigationBadge, state, content)`
- 页面 insets：`miuixSafeInsets()`、`miuixPageHorizontalInsets()`、`Modifier.miuixPageTopBarInsets()`、`WithMiuixPageRailInsets(freeze, content)`
- 侧栏联动局部量：`LocalRailTitleAlpha`、`LocalRailCenterObstructionStart`
- `rememberMiuixNavigationRailState()`

### `ui/theme/`
- `Theme.kt`：`AppSettings(colorMode: ColorMode = SYSTEM, keyColor: Int = 0, paletteStyle: PaletteStyle = TonalSpot, colorSpec: ColorSpec = SPEC_2025, enableBlur: Boolean = true)`（**5 字段**）、`enum ColorMode { SYSTEM, LIGHT, DARK, MONET_SYSTEM, MONET_LIGHT, MONET_DARK }`（**无 `DARK_AMOLED`**）、`enum PaletteStyle { TonalSpot … Content }`（**无 `Cmf`**）、`enum ColorSpec { SPEC_2021, SPEC_2025 }`（**无 SPEC_2026**）、`PaletteStyle.supportsSpec2025`、`ColorSpec.effectiveFor(style)`、`LocalColorMode`、`LocalEnableBlur`、`LocalModuleDescriptionMaxLines`（默认 `DEFAULT_MODULE_DESCRIPTION_MAX_LINES = 4`）、`isInDarkTheme()`
  - 为什么砍三个值：KSU 的 `ColorSpec.SpecVersion` 来自 materialkolor（含 `SPEC_2026`），SPRoot 不引该库；miuix 的 `ThemePaletteStyle` 有 `Cmf` 但 `ThemeColorSpec` 只有 `Spec2021/Spec2025`，保留 `Cmf` 会得到没有规范落点的空档。`DARK_AMOLED` 在 KSU 的 miuix 分支没有任何页面写入 6，属死值。
- `MiuixTheme.kt`：`SPRootTheme(appSettings, content)` —— 内部 `ThemeController(colorSchemeMode = …, keyColor, isDark, paletteStyle = paletteStyle.toMiuix(), colorSpec = colorSpec.toMiuix())`
- `ThemePrefs.kt`：`load` / `save` / `saveColorMode` / `saveKeyColor` / `savePaletteStyle` / `saveColorSpec` / `loadEnableBlur` / `saveEnableBlur` / `loadNavigationRailExpanded` / `saveNavigationRailExpanded` / `loadModuleDescriptionMaxLines` / `saveModuleDescriptionMaxLines` / `loadPageScale` / `savePageScale`

## 4. 图标规则（最容易踩坑的地方）

miuix 0.9.5 的图标是**变体字号系统的 `VariableSymbol`**，不是 Compose 的 `ImageVector`：

```kotlin
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.symbol.SymbolWeights

MiuixIcons.Symbol.Search.toImageVector()                       // 默认字重
MiuixIcons.Symbol.OuterScreenApps.toImageVector(weight = SymbolWeights.Max)
```

- **必须先确认名字存在**：在 `D:\dsh\.111\tmp\miuix-api.txt` 里搜 `get<Name>(` 或 `public static final .* <Name>`。
  也可以用 `python tools/miuix_api.py <类名> --grep <子串>` 对 AAR 里的类做 `javap`
  （`--grep` 只是过滤某个类内部的成员，**不能单独用**，裸调报 `error: 需要类名`）。
  已验证**存在**：`HomeScreen PrivacySecurity OuterScreenApps AppSettings Search Close1 Close2 Sort1 Sort2
  Delete Undo UploadCloud Download Ok Add Play ChevronBackward ChevronForward Back Refresh Info Settings Lock Power
  Document File Folder FolderFill Share Copy Edit Filter Favorites Processor Phone Tags Security2 Key Rocket
  GridView Menu More MoreCircle Link Save Notes Bookmark Help Cancel Store Tasks Tune Update SystemUpdate Install
  Error1 Error2 ErrorCorrection Log1 Log2 Layers Theme SecurityStatus Privacy Report Repair1 Repair2 RepairMode
  Reset Prohibit Blocklist Blacklist Unlock GesturePassword FingerprintFacePassword PhoneBackupRestore
  BookCourseSchedule Pause Import ExpandLess ExpandMore1 ExpandMore2 ConvertFile MoveFile Sidebar
  SidebarExpand SidebarCollapse Data AllSdCardData ArrowDown`
- 已验证**不存在**（不要用）：`Code Check CheckCircle CheckCircleOutline ErrorOutline Warning ArrowBack ArrowUp Star
  Terminal Bug Tag Uninstall Settings2 Storage Question LongExposure Handwriting Font Display SuperArrowPreference`
  → 替代：错误 = `Error1`/`Error2`，成功 = `Ok`，返回 = `ChevronBackward`，存储 = `Data`/`AllSdCardData`，警告 = `Error1` 或 `Info`。
  （`tools/kt_audit.py` 会硬拦用了不存在的 Symbol 图标；`tools/miuix_params.py` 拦具名参数错误；
  `tools/miuix_arg_types.py` 拦具名参数的**类型**不匹配。）
- **`*Preference` / `BasicComponent` 的 `titleColor` / `summaryColor` 不是 `Color`**，而是
  `top.yukonga.miuix.kmp.basic.BasicComponentColors`（内部是 `color` + `disabledColor` 两个 `long`）。
  标红必须写 `titleColor = BasicComponentDefaults.titleColor(colorScheme.error)`；
  直接传 `colorScheme.error` 会让 CI 报
  `Argument type mismatch: actual type is 'Color', but 'BasicComponentColors' was expected.`
  （2026-12-09 真实事故，`SettingsPage.kt` 的「卸载 AP」行）。`SwitchPreference` 的
  `switchColors` 类型是 `SwitchColors`（工厂 `SwitchDefaults.switchColors(...)`）、
  `CheckboxPreference` 的 `checkboxColors` 是 `CheckboxColors`，同理——要么传对应 `*Defaults`
  工厂的返回值，要么整个省略用默认值。
- 旧依赖 `miuix.icons`（`MiuixIcons.Home` 之类 `top.yukonga.miuix.kmp.icon.extended.*`）**正在废弃**，
  新代码一律用 `MiuixIcons.Symbol.*`。

## 5. 页面函数签名契约（不可改，否则 `AppRoot` 编译失败）

```kotlin
@Composable fun HomePager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true, onGoPatch: () -> Unit = {}, onOpenAbout: () -> Unit = {})
@Composable fun AuthPager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true)
@Composable fun ModulePager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true)
@Composable fun SettingsPager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true, onOpenAbout: () -> Unit = {}, onOpenColorPalette: () -> Unit = {})
@Composable fun ColorPalettePager(appSettings: AppSettings, onSettingsChange: (AppSettings) -> Unit, moduleDescriptionMaxLines: Int, onModuleDescriptionMaxLinesChange: (Int) -> Unit, pageScale: Float, onPageScaleChange: (Float) -> Unit, onBack: () -> Unit = {})
@Composable fun PatchPager(bottomInnerPadding: Dp = 0.dp, onBack: () -> Unit = {})
@Composable fun AboutPager(onBack: () -> Unit = {})
```

**三级页（压在二级页之上，不进底栏分页）**：

```kotlin
@Composable fun ModuleActionLogPager(
    title: String, text: String, isRunning: Boolean, failed: Boolean,
    onBack: () -> Unit, onClose: () -> Unit,
)
```

`ModuleActionLogPager` 由 `ModulesPage.kt` 内部状态驱动（`actionLogTitle != null` 即打开），
复刻 KSU `executemoduleaction/ExecuteModuleActionMiuix.kt`：整屏 monospace 滚动 + 运行中吞返回键
+ 结束态 FAB 关闭；顶栏右侧是「复制全部输出」而非 KSU 的「保存到 Downloads」（避开 Android 8~9 存储权限）。
**它不在 `AppRoot` 的 `when` 里**，`ModulePager` 自己在主列表/详情页之前 `if (actionLogTitle != null) { …; return }`。

**主题状态归 `AppRoot` 持有**（`appSettings` / `moduleDescriptionMaxLines` / `pageScale` 三者），
设置页与主题页都只拿「值 + setter」，持久化在 `AppRoot` 里统一 `ThemePrefs.save*` —— 页面不碰 `ThemePrefs` 的写入。

**已完成的页面（照抄即可，不要再改）**：`HomePage.kt`（KSU `HomeMiuix.kt` 版式，含 `ActivatedStatusCard` 绿卡 / 两张 `InfoCard`（管理器·内核·设备·指纹 / SELinux 状态·Seccomp 状态）/ `ActionLinks`；顶栏右侧**只有** `RebootMenuButton()` —— 对齐 KSU 的 `RebootListPopupMiuix()`，不再有多余的更多菜单）、`SettingsPage.kt`（KSU `SettingsMiuix.kt` 版式，单 `item {}` + 裸 `Card(padding(top = 12.dp))` + `*Preference`，零图标；含「卸载 AP」破坏性入口、**可操作**的「内置组件」卡（把 `assets/builtin/` 的官方 release zip 经 `apd module install` 装成模块；Mountify 装完再注入 `MOUNT_DEVICE_NAME="APatch"` 并回读确认，逻辑在 `core/BuiltinComponents.kt`）与**只读**的「Zygisk 组件」卡 —— 数据取自 `apd selftest --json` 的 `zygisk` check，按 §8「不假装能用」不放任何开关）、`AboutPage.kt`（KSU `AboutMiuix.kt` 版式，含 `BgEffectBackground` 视差 hero）、`ColorPalettePage.kt`、`AuthPage.kt`（KSU `SuperUserMiuix.kt` 版式：行尾只有 Chevron、行内无开关；排序/分组优先级/搜索默认「最近安装」与 KSU `SuperUserViewModel` 一致，安装/更新时间由 `AuthRepository.installedUserApps` 从 PackageManager 的 PackageInfo 补齐；「更多」菜单只有「显示系统应用」；点卡片进详情页改 allow/deny/ask 与 exclude；审计日志条目卡片可点开 `AuthLogDetailDialog`，照 KSU `sulog/SulogMiuix.kt` 的 `SulogDetailDialog` 做 `lastEntry` 兜底 + `SelectionContainer` + Monospace + 全宽 Primary `GlassDialogButton`；KSU 的 `showOnlyPrimaryUserApps` **不移植** —— SPRoot/apd 不分多用户；交互式 ask 由全局 `ui/components/RootRequestPrompt.kt` 承接）、`ModulesPage.kt`（KSU `ModuleMiuix.kt` 版式 + `ExpandableDescriptionText` + `SubcomposeLayout` 徽章 + `focusRestorer`；排序菜单两项「可执行优先 / 已启用优先」为独立勾选，比较器照抄 `ModuleViewModel.moduleComparator`，行内仅 META 徽章、执行按钮按 enabled/remove/update 条件显示）、`PatchPage.kt`（KSU `install/InstallMiuix.kt` 卡片流：裸 `Card(padding(top = 12.dp))` + 条件卡 `AnimatedVisibility` + 末尾全宽 `TextButton` 主操作 + `focusRestorer`）、`ModuleActionPage.kt`（KSU `ExecuteModuleActionMiuix.kt` 版式，三级页）。
（除 `PatchPager`/`AboutPager` 是二级页，其余都是主分页的第 0/1/2/3 页。）

## 6. 页面骨架模板（KSU 范式，必须遵守）

以模块页为例，所有主分页都长这样：

```kotlin
@Composable
fun XxxPager(bottomInnerPadding: Dp, isCurrentPage: Boolean) {
    var searchStatus by remember { mutableStateOf(SearchStatus(label = "搜索")) }
    val enableBlur = LocalEnableBlur.current
    val scrollBehavior = MiuixScrollBehavior()
    val useNavigationRail = shouldShowSplitPane()
    // 1) 页面根：searchPageModifier 负责搜索展开时淡出；Scaffold 的 contentWindowInsets
    //    用 miuixPageHorizontalInsets() 让横屏刘海/侧栏自动让位。
    Scaffold(
        modifier = searchStatus.searchPageModifier(),
        contentWindowInsets = miuixPageHorizontalInsets(),
        popupHost = {},
        topBar = {
            GlassTopAppBar(
                title = "标题",
                expandable = !useNavigationRail,
                titleAlpha = LocalRailTitleAlpha.current,
                centerObstructionStart = LocalRailCenterObstructionStart.current(),
                contentModifier = Modifier
                    .glassSearchBarTransition(searchStatus.shouldExpand(), enableBlur) { 1f }
                    .miuixPageTopBarInsets(),
                defaultWindowInsetsPadding = false,
                backdrop = rememberBlurBackdrop(enableBlur),
                progressiveBlur = true,
                isContentScrolled = overlap,
                backgroundAlpha = { if (overlap) 1f else 0f },
                actions = { /* GlassSearchButton + GlassMenuButton */ },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        // 2) 列表
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxHeight().overScrollTopAppBar(scrollBehavior),
            contentPadding = innerPadding.withContentPadding(extraTop = 6.dp, bottom = bottomInnerPadding + 12.dp),
            overscrollEffect = null,
        ) { ... }
    }
    // 3) 搜索层
    searchStatus.SearchPager(onSearchStatusChange = { searchStatus = it }, result = { ... })
}
```

- `overlap` 来自 `rememberTopBarOverlap(listState, scrollBehavior)`。
- 顶栏必须用 `GlassTopAppBar`（在 `top.yukonga.miuix.kmp.glass`），**不要**用 `TopAppBar` + `BlurredBar`。
- 列表 `contentPadding` 一律用 `innerPadding.withContentPadding(extraTop = 6.dp, bottom = …)`。
- 长列表加 `Modifier.focusRestorer()`（键盘/遥控器焦点恢复）。
- 返回顶部：`ScrollToTopOnChange(listState, 搜索词 或 排序 等 key…)`。

## 7. 数据层对接（SPRoot 侧真实 API，勿臆造）

包 `com.sproot.manager.core`，位于 `D:\dsh\SPROOT\app\src\main\java\com\sproot\manager\core`。
涉及页面时**先读源码确认签名**，不要凭记忆调用。关键字：
`ApdClient`（`exec`/退出码语义 124 超时 / 125 提权被拒 / 126 不可执行 / 127 不存在 / 2 参数不符）、
`AuthRepository`（`unifiedList(context, superKey, includeSystemApps = false)` / `installedUserApps(context, includeSystemApps = false)` / `list` / `setState` / `revoke` / **`setExclude`** / `log`，字段 `ListResult` / `UnifiedResult` / `AuthOpResult` / `LogResult`）、
`AuthModels`（`AuthState { ALLOW, DENY, ASK, NONE }` + `AuthApp` + `AuthLogEntry` + `PendingAuthRequest`）、
`Modules`（`ModuleInfo` / `ModulesResult` / `ModuleRepository.list|setEnabled|install|uninstall|undoUninstall|runAction|validateZip`）、
`InstallState`、`PatchEngine`、`DaemonBootstrap`、`KeyMatch`、`SecretStore`、`AppLog`、`Capabilities`、
`BackupStore`、`ModuleFailureHints`、`ModuleExitCode`、`PatchPipeline`（`PatchUiState`）。

**apd 后端能力边界**（`D:\dsh\SPROOT\apd\src\cli.rs` 实测，改写 UI 前必须核对）：
- `apd auth list|set|log|pending|respond|revoke|grant|exclude|unexclude [--json]`；`auth set` 的两个正交维度是
  `--state allow|deny|ask`（可省略）与 `--exclude [BOOL]`（`num_args=0..=1`，裸 `--exclude` 只能置 true，
  **清标记必须写 `--exclude false`**）。
- 交互式 `ask`：daemon 授权 socket 遇到 `ask` 请求时在 root-only `/data/adb/ap/auth_pending/` 写 `<id>.json`
  （目录 0700/文件 0600，命令仅作展示：控制字符压平、最多 512 字符），最多等 `AUTH_PROMPT_TIMEOUT_SECS=60`；
  管理器仅在 Activity `RESUMED` 时每秒经 root-exec 调 `apd auth pending --json`，用户允许/拒绝后调
  `apd auth respond --id <id> --decision allow|deny [--remember] --json` 原子写 `<id>.decision`。只有
  `--remember` 才把持久状态改为 allow/deny；超时、管理器不在前台、读取失败一律按 `ask_pending` 拒绝，
  **绝不 fail-open**。审计只在最终结果确定后记一条 request（allow / deny / ask_pending）。
- `apd module install|uninstall|undo-uninstall|enable|disable|action|list|config`；
  `module list --json` 的字段 = v1.0 八键 `{id, name, version, versionCode, author, description, enabled, update_pending}`
  **加 v1.1 三键** `{metamodule, remove, action}`（见 `apd/src/module.rs` 的 `list_modules_json`，
  契约 `docs/NEW-DOC-05` §3.1.1，三方键集由 `quality/static/check_module_json_schema.py` 锁定）。
  客户端对应 `ModuleInfo.metamodule / removePending / hasAction` —— 分别驱动 `META` 徽章、
  「撤销卸载」按钮（`removePending` 为真时唯一正确动作）、「运行 action」按钮。
  **仍然没有** `install_status` / `webui` / `update_url`，`ModuleInfo.installStatus` 在真实数据里恒为空串。
  `module undo-uninstall <id>`（60s）与 `module action <id>`（180s，脚本输出即输出、不保证 JSON）
  已封装为 `ModuleRepository.undoUninstall` / `runAction`。
- `apd deploy` / `undeploy [--keep-modules]` / `version --json` / `daemon`（`daemon` 仅 rc 可调，管理器不得拉起）。
  客户端封装：`ApdClient.deployApd(context, superKey, sourceDir)`（120s，**用 nativeLibraryDir 的引导器执行**，
  因为此时 `/data/adb/apd` 还不存在）、`ApdClient.undeployApd(context, superKey, keepModules)`（120s，
  同样用引导器执行 —— `undeploy()` 最后一步就删 `/data/adb/apd`，拿它当执行体等于「运行中删自己」）。
  `undeploy()` 的删除顺序（`apd/src/deploy.rs`）：`bin/su` → `/data/<key 前 16 位>` 隐藏目录 →
  **`/data/adb/sproot/key`** → `/data/adb/sproot/` → `bin/{busybox,resetprop,magiskpolicy}` 与模块脚本用的
  `apd` 符号链接 → 模块目录（**仅在未给 `--keep-modules` 时**）→ 工作目录 `/data/adb/ap/` → `/data/adb/apd`。
  **密钥一删，旧修补镜像永久失配** → UI 必须二次确认且文案写全恢复途径（重新修补 + 刷入）。
  设置页的「卸载 AP」卡即此入口，`titleColor = colorScheme.error`，默认 `keepModules = true`。
- `apd module install <zip> --json` 会真的执行模块自带的 `customize.sh`（`apd/src/module.rs:207`
  `Command::new(/data/adb/ap/bin/busybox)`），因此**依赖 `libbusybox.so` 已随 APK 部署**
  （`deploy.rs` step 3）。脚本环境关键项：`APATCH=true`、`APATCH_VER=<VERSION_NAME>`、
  **`APATCH_VER_CODE=defs::APATCH_SCRIPT_VER_CODE`（`"11170"`）—— 不是 `VERSION_CODE`**。
  内置的 NeoZygisk 要求 ≥10762、Mountify 要求 ≥11170（否则 abort 或退化成非元模块）。
  `apd -V` 另有一套兼容值 `APATCH_COMPAT_VERSION=10762`（外部 Zygisk 方案比对用），两者不可混。
  内置组件安装（`core/BuiltinComponents.kt`）：`assets/builtin/*.zip` → `cacheDir`（`validateZip` +
  size + sha256 三重校验，任何一步失败即删半成品）→ `ModuleRepository.install`（300s）→
  Mountify 额外走 `busybox sed -i 's|^MOUNT_DEVICE_NAME=.*$|MOUNT_DEVICE_NAME="APatch"|' /data/adb/mountify/config.sh`
  并 `busybox cat` 回读逐字比对。**改的是运行期持久副本，zip 内原始文件不动**
  （`customize.sh` 只在文件缺失或 versionCode<166 时才搬 config.sh，所以重复安装幂等）。
  注入必须用 argv 数组（`ApdClient.rootExec`），**不许 `sh -c`**。
- **没有** `feature` 子命令 → KSU 设置页那 12 个内核 feature 开关一律不移植。
- `apd selftest --json` → `{ok, stage, summary, checks:[{name, ok, critical, status, detail}]}`，
  `status` 四态 `ok|fail|unknown|pending`（`pending` 在 `stage=undeployed` 时出现，`ok=true` 但**不是通过**，
  必须显示成「待部署」且中性色）。客户端 `ApdSelfTest.Result` 已解析 `checks[]`：
  `Result.checks: List<Check>`（惰性，`by lazy`）+ `Result.check(name): Check?`。
  ⚠️ **不要用 `MiniJson.objectOf(stdout)["checks"]`** —— `MiniJson.parseFlatObject` 会跳过嵌套值
  （`MiniJson.kt:172`），数组拿不到；`ApdSelfTest.extractChecksArray(stdout)` 先按括号配平切出原文，
  再交给 `MiniJson.arrayOfObjects`。checks 原文单独存 `checksRaw`（`raw` 被截断到 4000 字符装不下 21 条）。
  设置页「Zygisk 组件」卡读的就是其中的 `zygisk` 项（detail 是单行 `key=value`，
  由 `parseKeyValueDetail` 按空白切成 map；`zygiskd_pid` 是 Rust `{:?}` 形态 `Some(1234)`/`None`，要剥壳）。
- **没有**分区（slot_a/slot_b）/ 安装方式 / LKM 概念 → 修补页只处理用户显式选择的单个 boot.img。
- **重启没有 apd 子命令**：`apd/src/cli.rs` 的 `enum Commands` 里没有 reboot，整个 `apd/**` 扫
  `soft-reboot|powerctl|svc power|/system/bin/reboot` 也是零命中；而重启需要
  `android.permission.REBOOT`，本 App 的 `AndroidManifest.xml` 刻意不申请（权限面越小越好，
  一切提权都收在 apd 的 root-exec 一条通道上）。所以 `core/Reboot.kt` 走的是
  `ApdClient.rootExec` 直接 exec 系统二进制：
  reason 为空 → `listOf("/system/bin/svc", "power", "reboot")`（**不能多传一个空参数**），
  非空 → 末尾追加 reason；失败再退回 `listOf("/system/bin/reboot", reason)`。
  `recovery` 额外先 exec `/system/bin/input keyevent 26`（KEYCODE_POWER）—— 与 KSU `KsuCli.reboot`
  同样为了掩盖屏幕上的 "Factory data reset" 字样，这一步失败只 `AppLog.warn`，不阻断重启。
- **不提供「软重启」**：KSU 的 `soft_reboot` 依赖 ksud 的 Waitsys、`resetprop` 等
  `sys.boot_completed=0`、以及阶段脚本重跑，SPRoot 没有等价物。降级成普通重启就是一个假入口
  （用户以为软重启还能保住 zygisk 状态，实际整机重启），所以选项表里直接不出现它。
  `userspace`（用户空间重启）是 Android 自身的能力，按
  `PowerManager.isRebootingUserspaceSupported` 决定是否出现在列表里。

## 8. 交付要求

- 只改分配给你的文件，**不要动**别人的文件；共享基础设施如确需扩展，先在报告里说明。
- 完成后报告：改了哪些文件、新增/替换了哪些 KSU 组件、哪些 KSU 能力因 SPRoot 缺能力而省略、
  以及任何你**无法确认存在**的 miuix API 调用（列出调用点），供主代理复核。
