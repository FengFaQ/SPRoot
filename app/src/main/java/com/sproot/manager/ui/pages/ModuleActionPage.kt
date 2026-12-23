package com.sproot.manager.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproot.manager.core.AppLog
import com.sproot.manager.ui.component.KeyEventBlocker
import com.sproot.manager.ui.component.bottombar.miuixPageHorizontalInsets
import com.sproot.manager.ui.theme.LocalEnableBlur
import com.sproot.manager.ui.util.copyToClipboard
import com.sproot.manager.ui.util.overScrollTopAppBar
import com.sproot.manager.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingActionButton
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Copy
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun ModuleActionLogPager(
    title: String,
    text: String,
    isRunning: Boolean,
    failed: Boolean,
    onBack: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)

    val threshold = with(LocalDensity.current) { 100.dp.toPx() }
    val fabVisible by remember {
        var previousScroll = 0
        var scrollDelta = 0f
        var visible = true
        derivedStateOf {
            val currentScroll = scrollState.value
            scrollDelta = (scrollDelta + (currentScroll - previousScroll).toFloat())
                .coerceIn(-threshold, threshold)
            previousScroll = currentScroll
            if (currentScroll <= 0) {
                visible = scrollState.maxValue <= 0
                scrollDelta = 0f
            } else if (!visible && scrollDelta >= threshold) {
                visible = true
                scrollDelta = 0f
            } else if (visible && scrollDelta <= -threshold) {
                visible = false
                scrollDelta = 0f
            }
            visible
        }
    }
    val offsetHeight by animateDpAsState(
        targetValue = if (fabVisible) {
            0.dp
        } else {
            180.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        },
        animationSpec = tween(durationMillis = 350),
    )

    BackHandler(enabled = isRunning) { }

    val latestText = rememberUpdatedState(text)

    Scaffold(
        topBar = {
            ActionLogTopBar(
                title = title,
                onBack = { if (!isRunning) onBack() },
                onCopy = {
                    context.copyToClipboard("action 输出", latestText.value)
                },
                backdrop = backdrop,
                scrollBehavior = scrollBehavior,
                isContentScrolled = scrollState.canScrollBackward,
            )
        },
        popupHost = { },
        floatingActionButton = {
            if (!isRunning) {
                GlassFloatingActionButton(
                    onClick = onClose,
                    backdrop = backdrop,
                    modifier = Modifier
                        .offset { IntOffset(x = 0, y = offsetHeight.roundToPx()) }
                        .padding(
                            bottom = WindowInsets.navigationBars.asPaddingValues()
                                .calculateBottomPadding() +
                                WindowInsets.captionBar.asPaddingValues()
                                    .calculateBottomPadding() + 20.dp,
                            end = 20.dp,
                        ),
                ) {
                    Icon(
                        imageVector = MiuixIcons.Symbol.Close1.toImageVector(),
                        contentDescription = "关闭输出页",
                        modifier = Modifier.size(28.dp),
                        tint = colorScheme.onPrimary,
                    )
                }
            }
        },
        contentWindowInsets = miuixPageHorizontalInsets(),
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        KeyEventBlocker { it.key == Key.VolumeDown || it.key == Key.VolumeUp }
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .padding(
                        start = innerPadding.calculateStartPadding(layoutDirection),
                        end = innerPadding.calculateEndPadding(layoutDirection),
                    )
                    .overScrollTopAppBar(scrollBehavior)
                    .verticalScroll(state = scrollState, overscrollEffect = null),
            ) {
                Spacer(Modifier.height(innerPadding.calculateTopPadding()))
                ActionLogStatus(isRunning = isRunning, failed = failed)
                LaunchedEffect(text) {
                    scrollState.animateScrollTo(scrollState.maxValue)
                }
                Text(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    text = text,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colorScheme.onSurface,
                )
                Spacer(
                    Modifier.height(
                        12.dp + WindowInsets.navigationBars.asPaddingValues()
                            .calculateBottomPadding() +
                            WindowInsets.captionBar.asPaddingValues().calculateBottomPadding(),
                    ),
                )
            }
        }
    }
}

@Composable
private fun ActionLogTopBar(
    title: String,
    onBack: () -> Unit,
    onCopy: () -> Unit,
    backdrop: LayerBackdrop?,
    scrollBehavior: ScrollBehavior,
    isContentScrolled: Boolean,
) {
    GlassTopAppBar(
        defaultWindowInsetsPadding = false,
        expandable = false,
        titleAlpha = { 1f },
        backdrop = backdrop,
        progressiveBlur = true,
        title = title,
        navigationIcon = {
            GlassIconButton(onClick = onBack) {
                Icon(
                    imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                    contentDescription = "返回",
                    tint = colorScheme.onBackground,
                    modifier = Modifier.size(28.dp),
                )
            }
        },
        actions = {
            GlassIconButton(onClick = onCopy) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Copy.toImageVector(),
                    contentDescription = "复制全部输出",
                    tint = colorScheme.onBackground,
                    modifier = Modifier.size(28.dp),
                )
            }
        },
        scrollBehavior = scrollBehavior,
        isContentScrolled = isContentScrolled,
        backgroundAlpha = { if (isContentScrolled) 1f else 0f },
    )
}

@Composable
private fun ActionLogStatus(isRunning: Boolean, failed: Boolean) {
    val (label, color) = when {
        isRunning -> "正在运行 action…" to colorScheme.onSurfaceVariantSummary
        failed -> "执行失败：以下为完整输出" to colorScheme.error
        else -> "执行完成" to colorScheme.primary
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 15.sp,
            modifier = Modifier.padding(16.dp),
        )
    }
}

internal fun buildActionOutputText(
    moduleName: String,
    exitCode: Int,
    stdout: String?,
    stderr: String?,
    message: String?,
): String = buildString {
    append("模块：").append(moduleName).append('\n')
    append("exit code：").append(exitCode).append('\n')
    message?.takeIf { it.isNotBlank() }?.let { append("说明：").append(it).append('\n') }
    val out = stdout?.trim().orEmpty()
    append('\n').append("──── stdout ────").append('\n')
    append(if (out.isEmpty()) "（空）" else out)
    val err = stderr?.trim().orEmpty()
    append('\n').append('\n').append("──── stderr ────").append('\n')
    append(if (err.isEmpty()) "（空）" else err)
    append('\n')
}
