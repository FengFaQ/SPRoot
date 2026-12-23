package com.sproot.manager.ui

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import com.sproot.manager.ui.component.bottombar.BottomBar
import com.sproot.manager.ui.component.bottombar.LocalMainPagerState
import com.sproot.manager.ui.component.bottombar.LocalNavigationBadgeReporter
import com.sproot.manager.ui.component.bottombar.NavigationRailMiuix
import com.sproot.manager.ui.component.bottombar.WithMiuixPageRailInsets
import com.sproot.manager.ui.component.bottombar.rememberMainPagerState
import com.sproot.manager.ui.component.bottombar.rememberMiuixNavigationRailState
import com.sproot.manager.ui.component.bottombar.rememberNavigationBadgeReporter
import com.sproot.manager.ui.component.bottombar.useNavigationRail
import com.sproot.manager.ui.component.miuix.GlassMenuHost
import com.sproot.manager.ui.pages.AboutPager
import com.sproot.manager.ui.pages.AuthPager
import com.sproot.manager.ui.pages.BuiltinComponentsPager
import com.sproot.manager.ui.pages.ColorPalettePager
import com.sproot.manager.ui.pages.HomePager
import com.sproot.manager.ui.pages.ModulePager
import com.sproot.manager.ui.pages.PatchPager
import com.sproot.manager.ui.pages.SettingsPager
import com.sproot.manager.ui.theme.AppSettings
import com.sproot.manager.ui.theme.LocalColorMode
import com.sproot.manager.ui.theme.LocalEnableBlur
import com.sproot.manager.ui.theme.LocalModuleDescriptionMaxLines
import com.sproot.manager.ui.theme.SPRootTheme
import com.sproot.manager.ui.theme.ThemePrefs
import com.sproot.manager.ui.theme.isInDarkTheme
import com.sproot.manager.ui.util.LocalPageBackdrop
import com.sproot.manager.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs

private object MainPagerConfig {
    const val PAGE_COUNT = 4
}

@Composable
fun AppRoot(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var appSettings by remember { mutableStateOf(ThemePrefs.load(context)) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showPatch by rememberSaveable { mutableStateOf(false) }
    var showColorPalette by rememberSaveable { mutableStateOf(false) }
    var showBuiltinComponents by rememberSaveable { mutableStateOf(false) }
    var moduleDescriptionMaxLines by remember {
        mutableIntStateOf(ThemePrefs.loadModuleDescriptionMaxLines(context))
    }
    var pageScale by remember { mutableFloatStateOf(ThemePrefs.loadPageScale(context)) }

    val systemDensity = LocalDensity.current
    val scaledDensity = remember(systemDensity, pageScale) {
        Density(systemDensity.density * pageScale, systemDensity.fontScale)
    }

    SPRootTheme(appSettings = appSettings) {
        ApplySystemBarAppearance()
        CompositionLocalProvider(
            LocalEnableBlur provides appSettings.enableBlur,
            LocalModuleDescriptionMaxLines provides moduleDescriptionMaxLines,
            LocalColorMode provides appSettings.colorMode.value,
            LocalDensity provides scaledDensity,
        ) {
            GlassMenuHost {
                when {
                    showPatch -> {
                        BackHandler(enabled = true) { showPatch = false }
                        PatchPager(onBack = { showPatch = false })
                    }

                    showAbout -> {
                        BackHandler(enabled = true) { showAbout = false }
                        AboutPager(onBack = { showAbout = false })
                    }

                    showColorPalette -> {
                        BackHandler(enabled = true) { showColorPalette = false }
                        ColorPalettePager(
                            appSettings = appSettings,
                            onSettingsChange = { next ->
                                appSettings = next
                                ThemePrefs.save(context, next)
                            },
                            moduleDescriptionMaxLines = moduleDescriptionMaxLines,
                            onModuleDescriptionMaxLinesChange = { lines ->
                                moduleDescriptionMaxLines = lines
                                ThemePrefs.saveModuleDescriptionMaxLines(context, lines)
                            },
                            pageScale = pageScale,
                            onPageScaleChange = { scale ->
                                pageScale = scale
                                ThemePrefs.savePageScale(context, scale)
                            },
                            onBack = { showColorPalette = false },
                        )
                    }

                    showBuiltinComponents -> {
                        BackHandler(enabled = true) { showBuiltinComponents = false }
                        BuiltinComponentsPager(onBack = { showBuiltinComponents = false })
                    }

                    else -> MainScreen(
                        modifier = modifier,
                        appSettings = appSettings,
                        onOpenAbout = { showAbout = true },
                        onOpenPatch = { showPatch = true },
                        onOpenColorPalette = { showColorPalette = true },
                        onOpenBuiltinComponents = { showBuiltinComponents = true },
                    )
                }
            }
        }
    }
}

@Composable
private fun MainScreen(
    modifier: Modifier = Modifier,
    appSettings: AppSettings,
    onOpenAbout: () -> Unit,
    onOpenPatch: () -> Unit,
    onOpenColorPalette: () -> Unit,
    onOpenBuiltinComponents: () -> Unit,
) {
    val useNavigationRail = useNavigationRail()
    val glassRailState = if (useNavigationRail) rememberMiuixNavigationRailState() else null
    val pagerState = rememberPagerState(initialPage = 0) { MainPagerConfig.PAGE_COUNT }
    val mainPagerState = rememberMainPagerState(
        pagerState = pagerState,
        animatePageChanges = { glassRailState?.let { !it.expanded } ?: !useNavigationRail },
    )
    val blurBackdrop = rememberBlurBackdrop(appSettings.enableBlur && !useNavigationRail)
    val pageBackdrop = rememberPageBackdrop()
    val badgeReporter = rememberNavigationBadgeReporter()

    BackHandler(enabled = mainPagerState.selectedPage != 0) {
        mainPagerState.animateToPage(0)
    }
    LaunchedEffect(pagerState.currentPage) {
        mainPagerState.syncPage()
    }

    val navBarBottomPadding = WindowInsets.systemBars.asPaddingValues().calculateBottomPadding()
    val railAnimating = remember(glassRailState) {
        if (glassRailState == null) null else derivedStateOf {
            glassRailState.progress != if (glassRailState.expanded) 1f else 0f
        }
    }

    val pagerContent = @Composable { bottomInnerPadding: Dp ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (blurBackdrop != null) Modifier.layerBackdrop(blurBackdrop) else Modifier),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                overscrollEffect = null,
            ) { page ->
                val isCurrentPage = page == mainPagerState.selectedPage
                MainPagerPage(
                    page = page,
                    railAnimating = railAnimating?.let { { it.value } } ?: { false },
                ) {
                    when (page) {
                        0 -> HomePager(
                            bottomInnerPadding = bottomInnerPadding,
                            isCurrentPage = isCurrentPage,
                            onGoPatch = onOpenPatch,
                            onOpenAbout = onOpenAbout,
                        )

                        1 -> AuthPager(
                            bottomInnerPadding = bottomInnerPadding,
                            isCurrentPage = isCurrentPage,
                        )

                        2 -> ModulePager(
                            bottomInnerPadding = bottomInnerPadding,
                            isCurrentPage = isCurrentPage,
                        )

                        else -> SettingsPager(
                            bottomInnerPadding = bottomInnerPadding,
                            isCurrentPage = isCurrentPage,
                            onOpenAbout = onOpenAbout,
                            onOpenColorPalette = onOpenColorPalette,
                            onOpenBuiltinComponents = onOpenBuiltinComponents,
                        )
                    }
                }
            }
        }
    }

    CompositionLocalProvider(
        LocalMainPagerState provides mainPagerState,
        LocalPageBackdrop provides pageBackdrop,
        LocalNavigationBadgeReporter provides badgeReporter,
    ) {
        if (glassRailState != null) {
            Scaffold(modifier = modifier, popupHost = {}) { _ ->
                NavigationRailMiuix(navigationBadge = badgeReporter.state, state = glassRailState) {
                    pagerContent(navBarBottomPadding)
                }
            }
        } else {
            Scaffold(
                modifier = modifier,
                popupHost = {},
                bottomBar = {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        BottomBar(
                            blurBackdrop = blurBackdrop,
                            backdrop = pageBackdrop,
                            navigationBadge = badgeReporter.state,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                },
            ) { innerPadding ->
                pagerContent(innerPadding.calculateBottomPadding())
            }
        }
    }
}

@Composable
private fun MainPagerPage(
    page: Int,
    railAnimating: () -> Boolean,
    content: @Composable () -> Unit,
) {
    val pagerState = LocalMainPagerState.current.pagerState
    val shouldFreeze = remember(pagerState, page, railAnimating) {
        {
            railAnimating() &&
                abs(page - (pagerState.currentPage + pagerState.currentPageOffsetFraction)) >= 1f
        }
    }
    WithMiuixPageRailInsets(freeze = shouldFreeze) {
        content()
    }
}

@Composable
private fun rememberPageBackdrop(): LayerBackdrop {
    val surface = MiuixTheme.colorScheme.surface
    return rememberLayerBackdrop(backgroundColor = surface) {
        drawRect(surface)
        drawContent()
    }
}

@Composable
private fun ApplySystemBarAppearance() {
    val darkTheme = isInDarkTheme()
    val activity = LocalActivity.current as? ComponentActivity
    LaunchedEffect(darkTheme, activity) {
        if (activity == null) return@LaunchedEffect
        activity.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ) { darkTheme },
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ) { darkTheme },
        )
        activity.window.isNavigationBarContrastEnforced = false
    }
}
