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

### `ui/component/`
- `SearchStatus.kt`：`@Stable data class SearchStatus(label, searchText = "", current: Status = Status.COLLAPSED, resultStatus: ResultStatus = ResultStatus.DEFAULT)` + `isCollapsed()` / `shouldExpand()`；**`Status` 与 `ResultStatus` 是顶层 enum**
- `ObserveAsEvents.kt`：`ObserveAsEvents(events: Flow<T>, minActiveState, onEvent)`
- `ScrollToTop.kt`：`ScrollToTopOnChange(listState, vararg keys, onScrolledToTop, isBusy, observedList)`
- `KeyEventBlocker.kt`：`Modifier.moveFocusOnTab()`、`KeyEventBlocker(predicate)`
- `StatusTag.kt`：`StatusTag(label, modifier, backgroundColor, contentColor)`
- `WarningCard.kt`：`WarningCard(message, modifier, level: WarningLevel, onClick, action)`、`enum WarningLevel { Error, Notice }`
- `ConfirmDialog.kt`：`ConfirmDialog(show, title, message, onConfirm, onDismiss, confirmText, dismissText)`

### `ui/component/miuix/`
- `GlassListMenu.kt`：`GlassMenuHost`、`GlassSearchHost`、`GlassMenuLayer`、`GlassSearchLayer`、`GlassMenuButton(icon, contentDescription, modifier, tint, content)`、`GlassMenuItem`、`rememberGlassMenuState`
- `SuperSearchBar.kt`：`Modifier.deferredTopPadding(top: () -> Dp)`、`LocalSearchTopPadding`、`GlassSearchRoute(active, content)`、`SearchStatus.searchPageModifier()`、`GlassSearchButton(label, onClick)`、`SearchStatus.SearchPager(onSearchStatusChange, defaultResult, result)`
- `GlassScreenSearch.kt`：`GlassScreenSearch(...)`（由 `SearchPager` 内部调用，页面一般不用直接调）

### `ui/component/bottombar/`
- `LocalMainPagerState`、`MainPagerState`（`selectedPage` / `isNavigating` / `animateToPage` / `syncPage`）、`rememberMainPagerState(pagerState, coroutineScope, animatePageChanges: () -> Boolean)`
- `NavigationBadgeState(superuserCount, moduleEnabledCount)`、`badgeFor`、`rememberNavigationBadge`
- `BottomBarDestination { Home, Auth, Module, Setting }`（`label: String` 中文，`icon: ImageVector`）
- `BottomBar`、`BottomBarMiuix`、`useNavigationRail()`、`NavigationRailMiuix(navigationBadge, state, content)`
- 页面 insets：`miuixSafeInsets()`、`miuixPageHorizontalInsets()`、`Modifier.miuixPageTopBarInsets()`、`WithMiuixPageRailInsets(freeze, content)`
- 侧栏联动局部量：`LocalRailTitleAlpha`、`LocalRailCenterObstructionStart`
- `rememberMiuixNavigationRailState()`

### `ui/theme/`
- `Theme.kt`：`AppSettings(colorMode, keyColor, enableBlur = true)`、`LocalColorMode`、`LocalEnableBlur`、`LocalModuleDescriptionMaxLines`（默认 `DEFAULT_MODULE_DESCRIPTION_MAX_LINES = 4`）、`isInDarkTheme()`
- `MiuixTheme.kt`：`SPRootTheme(appSettings, content)`
- `ThemePrefs.kt`：`load` / `saveColorMode` / `saveKeyColor` / `loadEnableBlur` / `saveEnableBlur` / `loadNavigationRailExpanded` / `saveNavigationRailExpanded` / `loadModuleDescriptionMaxLines` / `saveModuleDescriptionMaxLines`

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
  已验证**存在**：`HomeScreen PrivacySecurity OuterScreenApps AppSettings Search Close1 Close2 Sort1
  Delete Undo UploadCloud Download Ok Add Play ChevronBackward Back Refresh Info Settings Lock Power
  Document File Folder Share Copy Edit Filter Favorites Processor Phone Tags Security2 Key Rocket
  GridView Menu More ChevronForward Link Save Notes MoreCircle Help Cancel Store`
- 已验证**不存在**（不要用）：`Code Check Warning Error ArrowBack Star Terminal Bug Tag Uninstall Settings2`
- 旧依赖 `miuix.icons`（`MiuixIcons.Home` 之类 `top.yukonga.miuix.kmp.icon.extended.*`）**正在废弃**，
  新代码一律用 `MiuixIcons.Symbol.*`。

## 5. 页面函数签名契约（不可改，否则 `AppRoot` 编译失败）

```kotlin
@Composable fun HomePager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true, onGoPatch: () -> Unit = {}, onOpenAbout: () -> Unit = {})
@Composable fun AuthPager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true)
@Composable fun ModulePager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true)
@Composable fun SettingsPager(bottomInnerPadding: Dp = 0.dp, isCurrentPage: Boolean = true, onOpenAbout: () -> Unit = {}, onOpenColorPalette: () -> Unit = {})
@Composable fun ColorPalettePager(appSettings: AppSettings, onSettingsChange: (AppSettings) -> Unit, moduleDescriptionMaxLines: Int, onModuleDescriptionMaxLinesChange: (Int) -> Unit, pageScale: Float, onPageScaleChange: (Float) -> Unit, onBack: () -> Unit = {})
@Composable fun PatchPager(onBack: () -> Unit)
@Composable fun AboutPager(onBack: () -> Unit)
```

**主题状态归 `AppRoot` 持有**（`appSettings` / `moduleDescriptionMaxLines` / `pageScale` 三者），
设置页与主题页都只拿「值 + setter」，持久化在 `AppRoot` 里统一 `ThemePrefs.save*` —— 页面不碰 `ThemePrefs` 的写入。

**已完成的页面（照抄即可，不要再改）**：`HomePage.kt`（KSU `HomeMiuix.kt` 版式，含 `ActivatedStatusCard` 绿卡 / 两张 `InfoCard` / `ActionLinks`）、`SettingsPage.kt`（KSU `SettingsMiuix.kt` 版式，单 `item {}` + 裸 `Card(padding(top = 12.dp))` + `*Preference`，零图标）。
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
`ApdClient`（`exec`/退出码语义）、`AuthRepository`、`AuthModels`、`Models`、`Modules`（`ModuleInfo`）、
`InstallState`、`PatchEngine`、`DaemonBootstrap`、`KeyMatch`、`SecretStore`、`AppLog`、`Capabilities`、
`BackupStore`、`ModuleFailureHints`、`ModuleExitCode`、`InstallState.Status`。

## 8. 交付要求

- 只改分配给你的文件，**不要动**别人的文件；共享基础设施如确需扩展，先在报告里说明。
- 完成后报告：改了哪些文件、新增/替换了哪些 KSU 组件、哪些 KSU 能力因 SPRoot 缺能力而省略、
  以及任何你**无法确认存在**的 miuix API 调用（列出调用点），供主代理复核。
