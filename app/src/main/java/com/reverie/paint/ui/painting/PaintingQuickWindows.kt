/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.reverie.paint.core.*
import com.reverie.paint.model.isFloatingWindowUnpositioned
import com.reverie.paint.ui.theme.Motion
import dev.chrisbanes.haze.HazeState

/**
 * Overlay layer hosting persistent floating tool windows:
 * Reference Window, Quick Action Window, Quick Brush Window,
 * Quick Color Window, Quick Layer Window, and Countdown Timer.
 */
@Composable
internal fun BoxScope.PaintingQuickWindows(
    vm: PaintViewModel,
    hazeState: HazeState,
    onOpenFullLayerPanel: () -> Unit,
    onOpenLayerDetails: (Long) -> Unit,
    chromeRevealed: Boolean = true,
) {
    // 常驻浮窗在边缘工具栏开始滑入后错峰 ~90ms 轻柔绽放, 避开扭曲波扫屏与沉浸态布局稳定期
    var quickWindowsRevealed by remember {
        mutableStateOf(chromeRevealed && Motion.currentSpeed == com.reverie.paint.model.UiAnimationSpeed.OFF)
    }
    LaunchedEffect(chromeRevealed) {
        if (!chromeRevealed) {
            quickWindowsRevealed = false
        } else if (!quickWindowsRevealed) {
            val staggerMs = when (Motion.currentSpeed) {
                com.reverie.paint.model.UiAnimationSpeed.OFF -> 0L
                com.reverie.paint.model.UiAnimationSpeed.FAST -> 40L
                com.reverie.paint.model.UiAnimationSpeed.NORMAL -> 90L
            }
            if (staggerMs > 0L) kotlinx.coroutines.delay(staggerMs)
            quickWindowsRevealed = true
        }
    }

    // ---- Reference Window & Quick Windows 布局状态管理 ----
    // 仅初次打开或未定位过时居中显示; 后续打开或旋转时保持用户拖拽位置 (横竖屏独立记忆各方向坐标)
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val screenW = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenH = with(density) { configuration.screenHeightDp.dp.toPx() }
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ||
        (configuration.orientation == android.content.res.Configuration.ORIENTATION_UNDEFINED && screenW > screenH)

    Box(
        Modifier
            .matchParentSize()
            .onSizeChanged { size ->
                vm.floatingHostWidthPx = size.width.toFloat()
                vm.floatingHostHeightPx = size.height.toFloat()
                vm.clampQuickWindowsToSafeArea(
                    size.width.toFloat(),
                    size.height.toFloat(),
                    density.density,
                    persist = true,
                )
            },
    )

    var isInitialLaunch by remember { mutableStateOf(true) }
    var lastW by remember { mutableFloatStateOf(screenW) }
    var lastH by remember { mutableFloatStateOf(screenH) }

    // 仅在横竖屏切换或屏幕尺寸变动的一瞬间，处理横竖屏布局切换并将超出新视口的小窗拉回安全区内
    LaunchedEffect(screenW, screenH, isLandscape) {
        if (screenW <= 0f || screenH <= 0f) return@LaunchedEffect
        if (isInitialLaunch) {
            isInitialLaunch = false
            lastW = screenW
            lastH = screenH
            if (isLandscape != vm.isLandscapeMode) {
                vm.handleOrientationChange(
                    newIsLandscape = isLandscape,
                    screenWidthPx = screenW,
                    screenHeightPx = screenH,
                    density = density.density,
                )
            }
            return@LaunchedEffect
        }
        if (screenW != lastW || screenH != lastH || isLandscape != vm.isLandscapeMode) {
            lastW = screenW
            lastH = screenH
            vm.handleOrientationChange(
                newIsLandscape = isLandscape,
                screenWidthPx = screenW,
                screenHeightPx = screenH,
                density = density.density,
            )
        }
    }

    LaunchedEffect(vm.referenceWindowOpen) {
        if (vm.referenceWindowOpen && !vm.referenceWindowWasOpen) {
            if (isFloatingWindowUnpositioned(vm.referenceWindowX, vm.referenceWindowY)) {
                val panelW = with(density) { vm.referenceWindowWidth.dp.toPx() }
                val panelH = with(density) { vm.referenceWindowHeight.dp.toPx() }
                vm.referenceWindowX = ((screenW - panelW) / 2f).coerceAtLeast(0f)
                vm.referenceWindowY = ((screenH - panelH) / 2f).coerceAtLeast(0f)
            }
        }
        vm.referenceWindowWasOpen = vm.referenceWindowOpen
    }

    LaunchedEffect(vm.quickActionWindowOpen) {
        if (vm.quickActionWindowOpen && !vm.quickActionWindowWasOpen) {
            if (isFloatingWindowUnpositioned(vm.quickActionWindowX, vm.quickActionWindowY)) {
                val panelW = if (vm.quickActionWindowWidth > 0f) vm.quickActionWindowWidth else with(density) { 200.dp.toPx() }
                val panelH = if (vm.quickActionWindowHeight > 0f) vm.quickActionWindowHeight else with(density) { 160.dp.toPx() }
                vm.quickActionWindowX = ((screenW - panelW) / 2f).coerceAtLeast(0f)
                vm.quickActionWindowY = ((screenH - panelH) / 2f).coerceAtLeast(0f)
                vm.persistQuickActionsState()
            }
        }
        vm.quickActionWindowWasOpen = vm.quickActionWindowOpen
    }

    LaunchedEffect(vm.countdownWindowOpen, screenW, screenH) {
        if (vm.countdownWindowOpen && !vm.countdownWindowWasOpen) {
            if (screenW <= 0f || screenH <= 0f) return@LaunchedEffect
            if (vm.countdownWindowX < 0f || vm.countdownWindowY < 0f) {
                val panelW = if (vm.countdownWindowWidth > 0f) {
                    vm.countdownWindowWidth
                } else {
                    with(density) { 150.dp.toPx() }
                }
                val panelH = if (vm.countdownWindowHeight > 0f) {
                    vm.countdownWindowHeight
                } else {
                    with(density) { 42.dp.toPx() }
                }
                vm.countdownWindowX = ((screenW - panelW) / 2f).coerceAtLeast(0f)
                vm.countdownWindowY = ((screenH - panelH) / 2f).coerceAtLeast(0f)
                vm.persistCountdownWindowState()
            }
        }
        vm.countdownWindowWasOpen = vm.countdownWindowOpen
    }

    LaunchedEffect(vm.pluginWindowOpen, screenW, screenH) {
        if (vm.pluginWindowOpen && !vm.pluginWindowWasOpen) {
            if (screenW <= 0f || screenH <= 0f) return@LaunchedEffect
            if (isFloatingWindowUnpositioned(vm.pluginWindowX, vm.pluginWindowY)) {
                val panelW = if (vm.pluginWindowWidth > 0f) vm.pluginWindowWidth else with(density) { 240.dp.toPx() }
                val panelH = if (vm.pluginWindowHeight > 0f) vm.pluginWindowHeight else with(density) { 200.dp.toPx() }
                vm.pluginWindowX = ((screenW - panelW) / 2f).coerceAtLeast(0f)
                vm.pluginWindowY = ((screenH - panelH) / 2f).coerceAtLeast(0f)
                vm.persistPluginWindowState()
            }
        }
        vm.pluginWindowWasOpen = vm.pluginWindowOpen
    }

    LaunchedEffect(vm.quickBrushWindowOpen) {
        if (vm.quickBrushWindowOpen && !vm.quickBrushWindowWasOpen) {
            if (isFloatingWindowUnpositioned(vm.quickBrushWindowX, vm.quickBrushWindowY)) {
                val panelW = if (vm.quickBrushWindowWidth > 0f) vm.quickBrushWindowWidth else with(density) { 240.dp.toPx() }
                val panelH = if (vm.quickBrushWindowHeight > 0f) vm.quickBrushWindowHeight else with(density) { 54.dp.toPx() }
                vm.quickBrushWindowX = ((screenW - panelW) / 2f).coerceAtLeast(0f)
                vm.quickBrushWindowY = ((screenH - panelH) / 2f).coerceAtLeast(0f)
                vm.persistQuickBrushState()
            }
        }
        vm.quickBrushWindowWasOpen = vm.quickBrushWindowOpen
    }

    LaunchedEffect(vm.quickColorWindowOpen) {
        if (vm.quickColorWindowOpen && !vm.quickColorWindowWasOpen) {
            if (isFloatingWindowUnpositioned(vm.quickColorWindowX, vm.quickColorWindowY)) {
                val panelW = if (vm.quickColorWindowWidth > 0f) vm.quickColorWindowWidth else with(density) { 212.dp.toPx() }
                val panelH = if (vm.quickColorWindowHeight > 0f) vm.quickColorWindowHeight else with(density) { 272.dp.toPx() }
                vm.quickColorWindowX = ((screenW - panelW) / 2f).coerceAtLeast(0f)
                vm.quickColorWindowY = ((screenH - panelH) / 2f).coerceAtLeast(0f)
                vm.persistQuickColorState()
            }
        }
        vm.quickColorWindowWasOpen = vm.quickColorWindowOpen
    }

    LaunchedEffect(vm.quickOklchWindowOpen) {
        if (vm.quickOklchWindowOpen && !vm.quickOklchWindowWasOpen) {
            if (isFloatingWindowUnpositioned(vm.quickOklchWindowX, vm.quickOklchWindowY)) {
                val panelW = if (vm.quickOklchWindowWidth > 0f) vm.quickOklchWindowWidth else with(density) { 244.dp.toPx() }
                val panelH = if (vm.quickOklchWindowHeight > 0f) vm.quickOklchWindowHeight else with(density) { 320.dp.toPx() }
                vm.quickOklchWindowX = ((screenW - panelW) / 2f).coerceAtLeast(0f)
                vm.quickOklchWindowY = ((screenH - panelH) / 2f).coerceAtLeast(0f)
                vm.persistQuickOklchState()
            }
        }
        vm.quickOklchWindowWasOpen = vm.quickOklchWindowOpen
    }

    LaunchedEffect(vm.quickLayerWindowOpen) {
        if (vm.quickLayerWindowOpen && !vm.quickLayerWindowWasOpen) {
            if (isFloatingWindowUnpositioned(vm.quickLayerWindowX, vm.quickLayerWindowY)) {
                val panelW = if (vm.quickLayerWindowWidth > 0f) vm.quickLayerWindowWidth else with(density) { 156.dp.toPx() }
                val panelH = if (vm.quickLayerWindowHeight > 0f) vm.quickLayerWindowHeight else with(density) { 290.dp.toPx() }
                vm.quickLayerWindowX = ((screenW - panelW) / 2f).coerceAtLeast(0f)
                vm.quickLayerWindowY = ((screenH - panelH) / 2f).coerceAtLeast(0f)
                vm.persistQuickLayerState()
            }
        }
        vm.quickLayerWindowWasOpen = vm.quickLayerWindowOpen
    }

    // ---- Persistent Floating Reference Window (常态固定显示参考窗口) ----
    AnimatedVisibility(
        visible = vm.referenceWindowOpen && quickWindowsRevealed,
        enter = fadeIn(Motion.enterSpring()) + androidx.compose.animation.scaleIn(Motion.enterSpring(), initialScale = 0.92f),
        exit = fadeOut(Motion.exitTween(150)) + androidx.compose.animation.scaleOut(Motion.exitTween(150), targetScale = 0.92f),
        modifier = Modifier.zIndex(70f),
    ) {
        ReferenceWindow(
            vm = vm,
            onClose = {
                vm.referenceWindowOpen = false
                vm.persistReferenceState()
                vm.scheduleReleaseUnusedTileSnapshots()
            },
            hazeState = hazeState,
            opacity = vm.popupPanelOpacity,
        )
    }

    // ---- Persistent Floating Quick Action Window (常驻悬浮快捷操作小窗) ----
    AnimatedVisibility(
        visible = vm.quickActionWindowOpen && quickWindowsRevealed,
        enter = fadeIn(Motion.enterSpring()) + androidx.compose.animation.scaleIn(Motion.enterSpring(), initialScale = 0.92f),
        exit = fadeOut(Motion.exitTween(150)) + androidx.compose.animation.scaleOut(Motion.exitTween(150), targetScale = 0.92f),
        modifier = Modifier.zIndex(75f),
    ) {
        com.reverie.paint.ui.painting.quickaction.QuickActionWindow(
            vm = vm,
            onClose = {
                vm.quickActionWindowOpen = false
                vm.persistQuickActionsState()
            },
            hazeState = hazeState,
            opacity = vm.popupPanelOpacity,
        )
    }

    // ---- Persistent Floating Quick Brush Window (常驻悬浮快捷笔刷小窗) ----
    AnimatedVisibility(
        visible = vm.quickBrushWindowOpen && quickWindowsRevealed,
        enter = fadeIn(Motion.enterSpring()) + androidx.compose.animation.scaleIn(Motion.enterSpring(), initialScale = 0.92f),
        exit = fadeOut(Motion.exitTween(150)) + androidx.compose.animation.scaleOut(Motion.exitTween(150), targetScale = 0.92f),
        modifier = Modifier.zIndex(76f),
    ) {
        com.reverie.paint.ui.painting.quickbrush.QuickBrushWindow(
            vm = vm,
            onClose = {
                vm.quickBrushWindowOpen = false
                vm.persistQuickBrushState()
            },
            hazeState = hazeState,
            opacity = vm.popupPanelOpacity,
        )
    }

    // ---- Persistent Floating Quick Color Window (常驻悬浮快捷颜色小窗) ----
    AnimatedVisibility(
        visible = vm.quickColorWindowOpen && quickWindowsRevealed,
        enter = fadeIn(Motion.enterSpring()) + androidx.compose.animation.scaleIn(Motion.enterSpring(), initialScale = 0.92f),
        exit = fadeOut(Motion.exitTween(150)) + androidx.compose.animation.scaleOut(Motion.exitTween(150), targetScale = 0.92f),
        modifier = Modifier.zIndex(77f),
    ) {
        com.reverie.paint.ui.painting.quickcolor.QuickColorWindow(
            vm = vm,
            hazeState = hazeState,
            opacity = vm.popupPanelOpacity,
            onClose = {
                // 走 toggle 以同时清掉「临时态」标记, 避免下次打开继承错误生命周期
                vm.toggleQuickColor(atPointer = false)
            },
        )
    }

    // ---- Persistent Floating Quick OKLCH Window (常驻悬浮 OKLCH 调色小窗) ----
    AnimatedVisibility(
        visible = vm.quickOklchWindowOpen && quickWindowsRevealed,
        enter = fadeIn(Motion.enterSpring()) + androidx.compose.animation.scaleIn(Motion.enterSpring(), initialScale = 0.92f),
        exit = fadeOut(Motion.exitTween(150)) + androidx.compose.animation.scaleOut(Motion.exitTween(150), targetScale = 0.92f),
        modifier = Modifier.zIndex(77.5f),
    ) {
        com.reverie.paint.ui.painting.quickoklch.QuickOklchWindow(
            vm = vm,
            onClose = {
                vm.quickOklchWindowOpen = false
                vm.persistQuickOklchState()
            },
            hazeState = hazeState,
            opacity = vm.popupPanelOpacity,
        )
    }

    // ---- Persistent Floating Quick Layer Window (常驻悬浮快捷图层小窗) ----
    AnimatedVisibility(
        visible = vm.quickLayerWindowOpen && quickWindowsRevealed,
        enter = fadeIn(Motion.enterSpring()) + androidx.compose.animation.scaleIn(Motion.enterSpring(), initialScale = 0.92f),
        exit = fadeOut(Motion.exitTween(150)) + androidx.compose.animation.scaleOut(Motion.exitTween(150), targetScale = 0.92f),
        modifier = Modifier.zIndex(78f),
    ) {
        com.reverie.paint.ui.painting.quicklayer.QuickLayerWindow(
            vm = vm,
            onClose = {
                vm.quickLayerWindowOpen = false
                vm.persistQuickLayerState()
            },
            onOpenFullLayerPanel = onOpenFullLayerPanel,
            onOpenLayerDetails = onOpenLayerDetails,
            hazeState = hazeState,
            opacity = vm.popupPanelOpacity,
        )
    }

    AnimatedVisibility(
        visible = vm.countdownWindowOpen && quickWindowsRevealed,
        enter = fadeIn(Motion.enterSpring()) + androidx.compose.animation.scaleIn(Motion.enterSpring(), initialScale = 0.92f),
        exit = fadeOut(Motion.exitTween(150)) + androidx.compose.animation.scaleOut(Motion.exitTween(150), targetScale = 0.92f),
        modifier = Modifier.zIndex(79f),
    ) {
        CountdownTimerWindow(
            vm = vm,
            onClose = {
                vm.countdownWindowOpen = false
                vm.persistCountdownWindowState()
            },
            opacity = vm.popupPanelOpacity,
            hazeState = hazeState,
        )
    }

    // ---- 插件声明式悬浮面板 (manifest panels[], 最多同时两个) ----
    com.reverie.paint.ui.painting.plugin.PluginPanelHost(
        vm = vm,
        visible = quickWindowsRevealed,
        hazeState = hazeState,
        opacity = vm.popupPanelOpacity,
        modifier = Modifier.zIndex(79.5f),
    )

    // ---- Persistent Floating Plugin Window (常驻悬浮插件快捷小窗) ----
    AnimatedVisibility(
        visible = vm.pluginWindowOpen && quickWindowsRevealed,
        enter = fadeIn(Motion.enterSpring()) + androidx.compose.animation.scaleIn(Motion.enterSpring(), initialScale = 0.92f),
        exit = fadeOut(Motion.exitTween(150)) + androidx.compose.animation.scaleOut(Motion.exitTween(150), targetScale = 0.92f),
        modifier = Modifier.zIndex(80f),
    ) {
        com.reverie.paint.ui.painting.plugin.PluginWindow(
            vm = vm,
            onClose = {
                vm.pluginWindowOpen = false
                vm.persistPluginWindowState()
            },
            hazeState = hazeState,
            opacity = vm.popupPanelOpacity,
        )
    }
}
