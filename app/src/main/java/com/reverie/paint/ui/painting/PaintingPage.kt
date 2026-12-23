/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import com.reverie.paint.ui.painting.canvas.activeTouchView
import com.reverie.paint.ui.painting.canvas.abortAndClearRealInk
import com.reverie.paint.model.CanvasFit
import com.reverie.paint.model.InfiniteCanvasViewport
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.LayerPanelRoute
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.ui.painting.workspace.*
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.blur
import androidx.compose.ui.layout.ContentScale
import com.reverie.paint.ui.theme.Theme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.max
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.reverie.paint.R
import com.reverie.paint.core.*
import kotlinx.coroutines.isActive
import com.reverie.paint.model.CanvasOrientation
import com.reverie.paint.model.InfiniteTileWindow
import com.reverie.paint.model.Tool
import com.reverie.paint.model.ToolGroup
import com.reverie.paint.model.TopBarActions
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.painting.animation.AnimationTimelinePanel
import com.reverie.paint.ui.painting.animation.ShiftTraceCapsule
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import com.reverie.paint.ui.theme.Motion
import kotlin.math.roundToInt
import com.reverie.paint.ui.painting.brush.BrushPanel
import com.reverie.paint.ui.painting.brush.BrushStudioPage
import com.reverie.paint.ui.painting.canvas.CanvasView
import com.reverie.paint.model.TransformMode
import com.reverie.paint.core.TransformState
import com.reverie.paint.ui.painting.canvas.widgetToImage
import com.reverie.paint.ui.painting.canvas.clearMeasure
import com.reverie.paint.ui.theme.parseColor
import com.reverie.paint.ui.painting.layers.LayerPanel
import com.reverie.paint.ui.painting.layers.LayerDragOverlay
import com.reverie.paint.ui.painting.layers.FilterSession
import com.reverie.paint.ui.painting.layers.RecentFilter
import com.reverie.paint.ui.painting.canvas.pickShortcutLayer
import com.reverie.paint.ui.painting.layers.FilterSessionController
import com.reverie.paint.ui.painting.layers.FilterTopPillHUD
import com.reverie.paint.ui.painting.layers.filterItemNameRes
import com.reverie.paint.ui.painting.layers.FilterBottomDock
import com.reverie.paint.model.CanvasAdjustMode
import com.reverie.paint.model.BackKeyAction
import com.reverie.paint.model.RotationSnap
import com.reverie.paint.ui.painting.plugin.PluginCanvasOverlay
import com.reverie.paint.ui.painting.canvas.CanvasAdjustOverlay
import com.reverie.paint.ui.painting.canvas.UndoScrubBar
import com.reverie.paint.ui.painting.panels.CanvasAdjustPanel
import com.reverie.paint.ui.painting.panels.EncloseFillPanel
import com.reverie.paint.ui.painting.panels.FillPanel
import com.reverie.paint.ui.painting.panels.GradientPanel
import com.reverie.paint.ui.painting.panels.LiquifyPanel
import com.reverie.paint.ui.painting.panels.PanelToolPanel
import com.reverie.paint.ui.painting.panels.PickerLayerSourceBar
import com.reverie.paint.ui.painting.panels.SelectionFloatPanel
import com.reverie.paint.ui.painting.panels.SettingsPanel
import com.reverie.paint.ui.painting.panels.ShapeToolPanel
import com.reverie.paint.ui.painting.panels.ToolFloatChip
import com.reverie.paint.ui.painting.panels.ToolFloatPanel
import com.reverie.paint.ui.painting.panels.ToolRail
import com.reverie.paint.ui.painting.panels.TransformPanel
import com.reverie.paint.ui.painting.panels.*
import com.reverie.paint.ui.components.transition.paintingChromeEntrance
import com.reverie.paint.ui.components.transition.rememberChromeEntranceProgress
import com.reverie.paint.ui.painting.canvas.animateFitCanvas
import com.reverie.paint.ui.painting.canvas.cancelCanvasTransformAnimators
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.glassBorder

private class FillDiffusionWave(
    val id: Long,
    val origin: Offset,
    val color: Color,
    val anim: Animatable<Float, AnimationVector1D>,
)

/**
 * Painting page: full-bleed canvas with touch painting + gestures,
 * overlaid by the top bar, left tool rail and popup panels.
 *
 * 画世界 Pro style: left tool rail with vertical sliders, top operation
 * bar, dark grid workspace with a centered white canvas.
 */
@Composable
fun PaintingPage(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // 组合期解析文案: 选择栏的 lambda 里不能直接调 stringResource/查资源
    val undoVertexText = stringResource(R.string.toast_undo_vertex)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            focusRequester.requestFocus()
        } catch (_: Exception) {}
        vm.checkOnboardingTrigger()
    }
    // Gesture-driven transforms: exposed as State objects so CanvasView/
    // CanvasOverlay read them inside draw lambdas — pinch writes then only
    // invalidate canvas redraw instead of recomposing this whole page.
    val zoomState = remember { mutableFloatStateOf(1f) }
    var zoom by zoomState
    val rotationState = remember { mutableFloatStateOf(0f) }
    var rotation by rotationState
    val panXState = remember { mutableFloatStateOf(0f) }
    var panX by panXState
    val panYState = remember { mutableFloatStateOf(0f) }
    var panY by panYState
    var fitScale by remember { mutableFloatStateOf(1f) }

    fun setCenteredTransform(newZoom: Float = zoom, newRotation: Float = rotation, newFit: Float = fitScale) {
        if (!vm.isInfiniteCanvas) {
            zoom = newZoom
            rotation = newRotation
            return
        }
        val next = InfiniteCanvasViewport.centered(zoom, rotation, panX, panY, fitScale, newZoom, newRotation, newFit)
        vm.activeTouchView?.cancelCanvasTransformAnimators()
        panX = next.panX
        panY = next.panY
        zoom = next.zoom
        rotation = next.rotation
    }

    fun stepZoom(increase: Boolean) {
        val requested = if (increase) zoom * 1.2f else zoom / 1.2f
        if (vm.isInfiniteCanvas) setCenteredTransform(newZoom = requested)
        else zoom = if (increase) requested.coerceAtMost(16f) else requested.coerceAtLeast(0.1f)
    }

    var canvasTouchView by remember { mutableStateOf<com.reverie.paint.ui.painting.canvas.CanvasTouchView?>(null) }

    var canvasW by remember { mutableStateOf(1) }
    var canvasH by remember { mutableStateOf(1) }

    var canvasEditMenuOpen by remember { mutableStateOf(false) }
    var canvasEditMenuCustomizeOpen by remember { mutableStateOf(false) }
    var showExitSaveDialog by remember { mutableStateOf(false) }
    var showDiscardConfirmDialog by remember { mutableStateOf(false) }
    var isZenMode by remember { mutableStateOf(false) }

    // Popup panels
    val indicatorState = remember { TransformIndicatorState() }
    val flashIndicator: () -> Unit = { if (vm.transformToastEnabled) indicatorState.flash() }

    // 绘画页各工具栏/浮窗入场门控: 画廊扭曲波扫屏期间先呈现纯净画布, 待波前扫过且沉浸态系统栏稳定后错峰滑入,
    // 消除沉浸态 insets 突变导致的面板瞬跳; 新建画布同样在首帧就绪后轻柔滑入。
    var chromeEntered by remember {
        mutableStateOf(
            vm.paintingChromeRevealed &&
                !vm.isBlockingLoading &&
                !vm.awaitingFirstFrameAfterLoad &&
                Motion.currentSpeed == com.reverie.paint.model.UiAnimationSpeed.OFF,
        )
    }
    LaunchedEffect(vm.paintingChromeRevealed, vm.isBlockingLoading, vm.awaitingFirstFrameAfterLoad) {
        if (!vm.paintingChromeRevealed) {
            chromeEntered = false
        } else if (!chromeEntered && !vm.isBlockingLoading && !vm.awaitingFirstFrameAfterLoad) {
            chromeEntered = true
        }
    }
    val topBarEntrance = rememberChromeEntranceProgress(
        revealed = chromeEntered,
        delayMs = 0,
    )
    val toolRailEntrance = rememberChromeEntranceProgress(
        revealed = chromeEntered,
        delayMs = 45,
    )
    val sliderRailEntrance = rememberChromeEntranceProgress(
        revealed = chromeEntered,
        delayMs = 85,
    )

    // 仅在需要引导时等待错峰入场结束，避免逐帧重组绘画页或在离开后弹出。
    var onboardingReady by remember { mutableStateOf(false) }
    if (vm.onboardingActive && !onboardingReady && chromeEntered && vm.currentPage == Page.PAINTING) {
        val systemBars = WindowInsets.systemBars
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        LaunchedEffect(vm, systemBars, density, direction) {
            snapshotFlow {
                topBarEntrance.value == 1f && toolRailEntrance.value == 1f && sliderRailEntrance.value == 1f
            }.first { it }
            // 即使关闭应用动画，沉浸模式仍可能稍后才生效。分屏下系统栏可以一直保留。
            val multiWindow = android.os.Build.VERSION.SDK_INT >= 24 && vm.windowActivity?.isInMultiWindowMode == true
            if (!multiWindow) {
                withTimeoutOrNull(2_000L) {
                    snapshotFlow {
                        systemBars.getTop(density) == 0 && systemBars.getBottom(density) == 0 &&
                            systemBars.getLeft(density, direction) == 0 && systemBars.getRight(density, direction) == 0
                    }.first { it }
                }
            }
            awaitOnboardingToolRail(vm.panelOcclusion)
            onboardingReady = true
        }
    }

    // Auto-hide action toast 1.0s after trigger
    LaunchedEffect(vm.actionToastRevision) {
        if (vm.actionToastRevision > 0L && vm.actionToastMessage != null) {
            kotlinx.coroutines.delay(1000)
            vm.clearActionToast()
        }
    }

    // 画布初次就绪时抓取第 0 帧作为延时摄影初始底图
    LaunchedEffect(vm.timelapseRecordingEnabled, vm.currentProjectFile) {
        if (vm.timelapseRecordingEnabled && vm.currentProjectFile != null && vm.getTimelapseFrameCount() == 0) {
            kotlinx.coroutines.delay(350L) // 稍作等待确保图层与底色合成就绪
            vm.triggerTimelapseCapture(isChanged = true, force = true)
        }
    }

    // 单次消费工程恢复的二值方向（0°/90°），只改旋转角，不改缩放/平移/历史；触摸视图已建立走 applyViewTransform，
    // 否则只改本页 rotation，由 CanvasView 的 update 块同步。打开工程恢复方向属于静默初始化，不弹出缩放/旋转提示。
    LaunchedEffect(vm.pendingCanvasOrientation) {
        val restored = vm.pendingCanvasOrientation ?: return@LaunchedEffect
        val view = vm.activeTouchView
        if (view != null) {
            view.applyViewTransform(view.canvasZoom, restored.rotationDegrees, view.canvasPanX, view.canvasPanY)
        } else {
            rotation = restored.rotationDegrees
        }
        vm.pendingCanvasOrientation = null
    }

    LaunchedEffect(vm.collab.pendingFocusDocPoint) {
        val targetPt = vm.collab.pendingFocusDocPoint ?: return@LaunchedEffect
        val tiles = vm.displayTiles.drawable()
        val displayBmp = if (tiles != null) null else vm.displayBitmap?.takeIf { !it.isRecycled }
        val docW = vm.docWidth.coerceAtLeast(1)
        val docH = vm.docHeight.coerceAtLeast(1)
        val bmpW = tiles?.grid?.width ?: displayBmp?.width ?: docW
        val bmpH = tiles?.grid?.height ?: displayBmp?.height ?: docH
        val (targetPanX, targetPanY) = com.reverie.paint.model.CollabTopologyPolicy.computeCenterPanForDocPoint(
            docX = targetPt.first,
            docY = targetPt.second,
            docW = docW,
            docH = docH,
            bmpW = bmpW,
            bmpH = bmpH,
            zoom = zoom,
            fitScale = fitScale,
            rotationDeg = rotation,
            flipX = vm.viewFlipX,
            flipY = vm.viewFlipY,
        )
        val view = canvasTouchView ?: vm.activeTouchView
        if (view != null) {
            view.applyViewTransform(zoom, rotation, targetPanX, targetPanY)
        } else {
            panX = targetPanX
            panY = targetPanY
        }
        vm.collab.pendingFocusDocPoint = null
    }

    LaunchedEffect(vm.collab.pendingPingAtViewportCenter) {
        if (!vm.collab.pendingPingAtViewportCenter) return@LaunchedEffect
        val tiles = vm.displayTiles.drawable()
        val displayBmp = if (tiles != null) null else vm.displayBitmap?.takeIf { !it.isRecycled }
        val docW = vm.docWidth.coerceAtLeast(1)
        val docH = vm.docHeight.coerceAtLeast(1)
        val bmpW = tiles?.grid?.width ?: displayBmp?.width ?: docW
        val bmpH = tiles?.grid?.height ?: displayBmp?.height ?: docH
        val centerDoc = widgetToImage(
            p = androidx.compose.ui.geometry.Offset(canvasW / 2f, canvasH / 2f),
            canvasW = canvasW.coerceAtLeast(1),
            canvasH = canvasH.coerceAtLeast(1),
            panX = panX,
            panY = panY,
            zoom = zoom,
            fitScale = fitScale,
            rotation = rotation,
            bmpW = bmpW,
            bmpH = bmpH,
            docW = docW,
            docH = docH,
            flipX = vm.viewFlipX,
            flipY = vm.viewFlipY,
        )
        vm.sendCollabCanvasPing(centerDoc.x, centerDoc.y)
        vm.collab.pendingPingAtViewportCenter = false
    }

    val studioMode = vm.workspaceMode == WorkspaceMode.STUDIO && !vm.onboardingActive
    val studioHost = remember { StudioHost() }
    LaunchedEffect(vm, studioMode, vm.anim.enabled) {
        if (studioMode) vm.applyDocumentWorkspace()
    }
    androidx.compose.runtime.DisposableEffect(vm, studioMode) {
        vm.studioQuickActive = studioMode
        onDispose {
            if (studioMode) vm.workspaceWindows = vm.workspaceWindows.dismissTemporaryColor()
            vm.studioQuickActive = false
        }
    }
    var brushPanelOpen by remember { mutableStateOf(false) }
    var layerRoute by remember { mutableStateOf<LayerPanelRoute>(LayerPanelRoute.Closed) }
    val layerPanelOpen = layerRoute.showsPopup(studioMode)
    val detailId = (layerRoute as? LayerPanelRoute.Detail)?.pendingId
    val filters = layerRoute as? LayerPanelRoute.Filters
    // 同画布会话保留图层列表滚动位置 (切换图层设置/混合模式/滤镜子页及开关面板后不回顶)
    val layerListState = rememberLazyListState()
    // 图层面板未钉住且在滤镜调节页 (无遮罩, 画布可落笔) 时由 LayerPanel 回报。
    var layerPanelPassThrough by remember { mutableStateOf(false) }
    val studioLayers = studioMode && vm.studioLayout.visible(DockItem.LAYERS) && !isZenMode
    LaunchedEffect(layerPanelOpen, studioLayers) {
        vm.layerPanelOpen = layerPanelOpen || studioLayers
        if (vm.layerPanelOpen) vm.refreshLayerThumbs(force = true)
    }
    // 快捷图层小窗 (常驻浮窗) 打开时也要立即取一遍缩略图, 否则小窗会停在空白格子上
    LaunchedEffect(vm.quickLayerWindowOpen) {
        if (vm.quickLayerWindowOpen) {
            vm.refreshLayerThumbs(force = true)
        }
    }
    var settingsPanelOpen by remember { mutableStateOf(false) }
    var colorPanelOpen by remember { mutableStateOf(false) }
    var drawingGuidePanelOpen by remember { mutableStateOf(false) }
    LaunchedEffect(drawingGuidePanelOpen) {
        vm.drawingGuidePanelOpen = drawingGuidePanelOpen
    }
    // Routes from quick windows, plugins and commands focus existing tabs. Deep links to
    // layer details/filters retain their temporary modal host and its back-stack behavior.
    if (studioMode) {
        LaunchedEffect(brushPanelOpen, layerRoute, colorPanelOpen) {
            if (brushPanelOpen) {
                vm.setStudioWorkspace(vm.studioLayout.focus(DockItem.BRUSH))
                brushPanelOpen = false
            }
            if (colorPanelOpen) {
                vm.setStudioWorkspace(vm.studioLayout.focus(DockItem.COLOR))
                colorPanelOpen = false
            }
            if (layerRoute == LayerPanelRoute.Layers) {
                vm.setStudioWorkspace(vm.studioLayout.focus(DockItem.LAYERS))
                layerRoute = LayerPanelRoute.Closed
            }
        }
    }
    val recentFilter = remember(vm.documentTasks) { RecentFilter() }
    var reuseFilter by remember(vm.documentTasks) { mutableStateOf(false) }
    var activeFilterSession by remember(vm.documentTasks) { mutableStateOf<FilterSession?>(null) }
    val filterController = remember(activeFilterSession) {
        activeFilterSession?.let { session ->
            FilterSessionController(
                session = session,
                vm = vm,
                recent = recentFilter,
                reuse = reuseFilter,
                onDismiss = {
                    reuseFilter = false
                    activeFilterSession = null
                },
            ).also { it.init() }
        }
    }

    androidx.compose.runtime.DisposableEffect(vm, filterController) {
        vm.shortcutInput.compare = filterController?.let { it::updateHoldingCompare }
        onDispose { vm.shortcutInput.compare = null }
    }

    // 视图翻转的平移补偿: 翻转以**当前视图中心**为轴 (CSP 行为), 所以翻转前后
    // 视图中心看到的还是同一处内容, 不用手动把画布拖回去找。公式是纯函数
    // viewFlipMirroredPan (有单测锁住), 这里只负责把结果写回视口状态。
    val flipPanScratch = remember { FloatArray(2) }
    fun mirrorPanForViewFlipX() {
        com.reverie.paint.model.viewFlipMirroredPan(
            panX, panY, rotation, flipX = true, flipY = false, flipPanScratch
        )
        panX = flipPanScratch[0]
        panY = flipPanScratch[1]
    }
    fun mirrorPanForViewFlipY() {
        com.reverie.paint.model.viewFlipMirroredPan(
            panX, panY, rotation, flipX = false, flipY = true, flipPanScratch
        )
        panX = flipPanScratch[0]
        panY = flipPanScratch[1]
    }

    // 快捷键触发的视口/面板命令 (VM 不持有视口状态, 只发一次性命令 token)
    LaunchedEffect(vm.uiCommandTick) {
        val cmd = vm.pendingUiCommand ?: return@LaunchedEffect
        if (studioMode) {
            val panel = when (cmd) {
                "toggle_brush_panel" -> DockItem.BRUSH
                "toggle_layer_panel" -> DockItem.LAYERS
                "toggle_color_panel" -> DockItem.COLOR
                else -> null
            }
            if (panel != null) {
                val layout = vm.studioLayout
                if (panel == DockItem.LAYERS && layerPanelOpen) {
                    layerRoute = LayerPanelRoute.Closed
                } else {
                    vm.setStudioWorkspace(if (layout.visible(panel)) layout.hide(panel) else layout.focus(panel))
                }
                vm.consumeUiCommand()
                return@LaunchedEffect
            }
        }
        val viewportStep = com.reverie.paint.model.CanvasViewportStep.fromCommand(cmd)
        if (viewportStep != null) {
            val view = canvasTouchView
            when {
                vm.isViewTransformLocked ->
                    vm.showActionToast(R.string.toast_view_locked, R.drawable.ic_lock)
                // 绘画/多指手势进行中不插入视口变换, 与手势共用同一份视口状态
                view == null || view.isInteracting || view.isTransformActive -> Unit
                else -> viewportStep.apply(
                    view.canvasZoom, view.canvasRotation,
                    view.canvasPanX, view.canvasPanY, locked = false,
                    minimumZoom = CanvasFit.minimumZoom(vm.isInfiniteCanvas, view.canvasFitScale),
                )?.let { next ->
                    // 通过现有入口取消复位/吸附动画，避免下一帧又被旧动画覆盖。
                    // 它会经 onTransform 回写 zoom/rotation/panX/panY, 无需在此重复赋值。
                    view.applyViewTransform(next.zoom, next.rotation, next.panX, next.panY)
                    flashIndicator()
                }
            }
            vm.consumeUiCommand()
            return@LaunchedEffect
        }
        when (cmd) {
            "shortcut_zoom_changed" -> flashIndicator()
            "rotate_cw" -> {
                setCenteredTransform(newRotation = (rotation + 90f) % 360f)
                flashIndicator()
            }
            "rotate_ccw_90" -> {
                setCenteredTransform(newRotation = (rotation - 90f + 360f) % 360f)
                flashIndicator()
            }
            "rotate_reset" -> {
                setCenteredTransform(newRotation = 0f)
                flashIndicator()
            }
            // 100% 缩放：只改倍率，保留当前旋转与中心
            "zoom_100" -> {
                val target = if (vm.isInfiniteCanvas) InfiniteCanvasViewport.pixelZoom(fitScale) else 1f
                setCenteredTransform(newZoom = target)
                flashIndicator()
            }
            // ---- 面板开关 (快捷键目录 PANELS) ----
            "toggle_brush_panel" -> {
                if (brushPanelOpen) {
                    brushPanelOpen = false
                } else {
                    if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) layerRoute = LayerPanelRoute.Closed
                    if (!vm.isColorPanelPinned) colorPanelOpen = false
                    settingsPanelOpen = false
                    brushPanelOpen = true
                }
            }
            "toggle_layer_panel" -> {
                if (layerPanelOpen) {
                    layerRoute = LayerPanelRoute.Closed
                } else {
                    if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) brushPanelOpen = false
                    if (!vm.isColorPanelPinned) colorPanelOpen = false
                    settingsPanelOpen = false
                    layerRoute = LayerPanelRoute.Layers
                }
            }
            "toggle_color_panel" -> {
                if (colorPanelOpen) {
                    colorPanelOpen = false
                } else {
                    if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) brushPanelOpen = false
                    if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) layerRoute = LayerPanelRoute.Closed
                    settingsPanelOpen = false
                    colorPanelOpen = true
                }
            }
            "toggle_settings_panel" -> {
                if (settingsPanelOpen) {
                    settingsPanelOpen = false
                } else {
                    if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) brushPanelOpen = false
                    if (!vm.isColorPanelPinned) colorPanelOpen = false
                    if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) layerRoute = LayerPanelRoute.Closed
                    settingsPanelOpen = true
                }
            }
            "open_guide" -> drawingGuidePanelOpen = true
            "layer_pick" -> canvasTouchView?.pickShortcutLayer()
            "filter_reset" -> filterController?.reset()
                ?: vm.showActionToast(R.string.shortcut_no_filter, R.drawable.ic_image_adjust)
            "toggle_drawing_guide" -> drawingGuidePanelOpen = !drawingGuidePanelOpen
            "reset_view" -> {
                vm.activeTouchView?.animateFitCanvas() ?: run {
                    zoom = 1f
                    rotation = 0f
                    panX = 0f
                    panY = 0f
                }
                flashIndicator()
            }
            // 视图翻转: 翻转前把平移量也镜像过去, 这样翻转前后视图中心是同一处
            com.reverie.paint.core.UI_CMD_VIEW_FLIP_X -> mirrorPanForViewFlipX()
            com.reverie.paint.core.UI_CMD_VIEW_FLIP_Y -> mirrorPanForViewFlipY()
            "open_edit_menu" -> {
                vm.refreshCanvasEditCapabilities()
                canvasEditMenuOpen = true
            }
            "close_edit_menu" -> {
                canvasEditMenuOpen = false
            }
            "toggle_edit_menu" -> {
                if (canvasEditMenuOpen) {
                    canvasEditMenuOpen = false
                } else {
                    val touchView = vm.activeTouchView
                    vm.quickMenuAnchor = touchView?.lastKnownCursorScreenPos
                        ?: touchView?.takeIf { it.width > 0 && it.height > 0 }
                            ?.let { androidx.compose.ui.geometry.Offset(it.width / 2f, it.height / 2f) }
                        ?: androidx.compose.ui.geometry.Offset(
                            context.resources.displayMetrics.widthPixels / 2f,
                            context.resources.displayMetrics.heightPixels / 2f,
                        )
                    vm.refreshCanvasEditCapabilities()
                    canvasEditMenuOpen = true
                }
            }
            "toggle_fullscreen" -> {
                isZenMode = !isZenMode
                vm.showActionToast(
                    if (isZenMode) context.getString(R.string.gesture_action_fullscreen) else ""
                )
            }
            "open_color" -> colorPanelOpen = true
            else -> {
                val reuse = cmd == "filter_recent_edit" || cmd == "filter_recent_apply"
                val category = cmd.startsWith("open_filter:")
                if (reuse || category || cmd.startsWith(UI_CMD_FILTER_ITEM_PREFIX)) {
                    val targets = vm.editTargetLayers().distinct().filter { idx ->
                        val layer = vm.layers.getOrNull(idx) ?: return@filter false
                        !layer.locked && !layer.isGroup && !layer.isBackground && layer.id !in vm.activeTextLayers &&
                            layer.id !in vm.active3DLayers && vm.canEditLayerInCollab(layer)
                    }
                    val filterId = if (reuse) recentFilter.id else cmd.removePrefix(UI_CMD_FILTER_ITEM_PREFIX).toIntOrNull()
                    val name = filterId?.let { filterItemNameRes(it) }
                    if (filterController != null || vm.isFilterAdjustActive || vm.isHistoryBlockedByTransform ||
                        targets.isEmpty() || vm.isBlockingLoading
                    ) {
                        vm.showActionToast(R.string.shortcut_unavailable, R.drawable.ic_image_adjust)
                    } else if (reuse && filterId == null) {
                        vm.showActionToast(R.string.shortcut_no_recent, R.drawable.ic_image_adjust)
                    } else if (filterId != null && name != null) {
                        val session = FilterSession(targets, filterId, context.getString(name))
                        if (cmd == "filter_recent_apply") {
                            val controller = FilterSessionController(session, vm, {}, recentFilter, reuse = true)
                            controller.init()
                            controller.commit()
                        } else {
                            settingsPanelOpen = false
                            layerRoute = LayerPanelRoute.Closed
                            vm.isLayerPanelPinned = false
                            vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            reuseFilter = reuse
                            activeFilterSession = session
                        }
                    } else if (category) {
                        settingsPanelOpen = false
                        layerRoute = LayerPanelRoute.Filters(targets, cmd.removePrefix("open_filter:"))
                        if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                            vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                        }
                    }
                }
            }
        }
        vm.consumeUiCommand()
    }

    // 当前工具: 直接从 ViewModel 派生, 保证重启恢复与引擎内自动切换
    // (如选橡皮擦分组预设反向触发 applyTool) 时 UI 高亮始终一致
    val tool = Tool.fromId(vm.currentToolId)
    var moreToolsOpen by remember { mutableStateOf(false) }
    var selectionPanelOpen by remember { mutableStateOf(false) }
    var selectionPropsOpen by remember { mutableStateOf(false) }
    var selectionPanelOffsetX by remember { mutableFloatStateOf(0f) }
    var selectionPanelOffsetY by remember { mutableFloatStateOf(0f) }
    val selectionTools =
        listOf(
            Tool.SELECT_RECT,
            Tool.SELECT_ELLIPSE,
            Tool.SELECT_POLYGON,
            Tool.LASSO,
            Tool.MAGICWAND,
            Tool.SELECT_SIMILAR,
        )

    val tfState = remember { TransformState() }
    var gradientType by remember { mutableStateOf(0) }
    // 上限随画布自适应 (与画笔大小同一口径): 换到大画布时放宽, 换到小画布时只钳有效值而不覆盖持久化偏好
    val liquifyMaxSize = vm.effectiveBrushMaxSize.toFloat().coerceAtLeast(16f)
    val effectiveLiquifyBrushSize = vm.liquifyBrushSize.coerceIn(8f, liquifyMaxSize)
    LaunchedEffect(effectiveLiquifyBrushSize) {
        vm.setLiquifyBrushSize(effectiveLiquifyBrushSize.toDouble())
    }
    // Point-click shape tools share the canvas vertex list
    var polyPoints by remember { mutableStateOf<List<Offset>>(emptyList()) }

    val commitTransform: () -> Unit = {
        if (tfState.active) {
            // Done keeps guide edits even when unchanged pixels only need preview cancellation.
            vm.transformSession.commitSymmetryAxis()
            val isCopyOnly = vm.transformSession.copyOnly
            val effectiveMode = if (isCopyOnly) TransformMode.STANDARD else tfState.mode
            when (effectiveMode) {
                TransformMode.PERSPECTIVE -> {
                    val corners = tfState.quadCorners
                    if (corners.size == 4) {
                        vm.applyPerspectiveTransform(
                            corners[0].x.toDouble(),
                            corners[0].y.toDouble(),
                            corners[1].x.toDouble(),
                            corners[1].y.toDouble(),
                            corners[2].x.toDouble(),
                            corners[2].y.toDouble(),
                            corners[3].x.toDouble(),
                            corners[3].y.toDouble(),
                            tfState.bounds.left.toDouble(),
                            tfState.bounds.top.toDouble(),
                            tfState.bounds.width.toDouble(),
                            tfState.bounds.height.toDouble(),
                        )
                    }
                }
                TransformMode.DISTORT -> {
                    vm.applyWarpMeshTransform(
                        tfState.origMeshPoints,
                        tfState.meshPoints,
                        tfState.bounds.left.toDouble(),
                        tfState.bounds.top.toDouble(),
                        tfState.bounds.width.toDouble(),
                        tfState.bounds.height.toDouble(),
                    )
                }
                TransformMode.PUPPET -> {
                    vm.applyPuppetWarpTransform(tfState.puppetPins)
                }
                else -> {
                    val rad = Math.toRadians(tfState.rotation.toDouble())
                    val c = tfState.bounds.center
                    if (tfState.rotation != 0f || tfState.scaleX != 1f || tfState.scaleY != 1f || tfState.tx != 0f ||
                        tfState.ty != 0f || isCopyOnly
                    ) {
                        vm.applyTransform(
                            tfState.scaleX.toDouble(),
                            tfState.scaleY.toDouble(),
                            0.0,
                            0.0,
                            rad,
                            tfState.tx.toDouble(),
                            tfState.ty.toDouble(),
                            c.x.toDouble(),
                            c.y.toDouble(),
                        )
                    } else {
                        vm.cancelTransformPreview()
                        if (vm.hasSelection) {
                            vm.stashAndClearSelection()
                        }
                    }
                }
            }
            tfState.active = false
            vm.transformSession.importPending = false
            vm.applyTool(Tool.BRUSH.id)
        }
    }

    val cancelTransform: () -> Unit = {
        if (tfState.active) {
            vm.drawingGuide = vm.transformSession.cancelSymmetryAxis(vm.drawingGuide)
            vm.cancelTransformPreview()
            tfState.active = false
            if (vm.transformSession.importPending) {
                vm.transformSession.importPending = false
                vm.removeLayer()
            }
            vm.applyTool(Tool.BRUSH.id)
        }
    }

    androidx.compose.runtime.DisposableEffect(vm, tfState) {
        vm.transformSession.bindHooks(cancelTransform, onDocumentReset = { tfState.active = false }) {
            val undone = tfState.active && tfState.popGestureUndo()
            if (undone && tfState.mode == TransformMode.PUPPET) {
                vm.solvePuppetWarp(tfState)
            }
            undone
        }
        onDispose {
            vm.transformSession.unbindHooks(cancelTransform)
        }
    }

    LaunchedEffect(tfState.active, tfState.mode, vm.transformSession.previewBitmap) {
        if (tfState.active &&
            tfState.mode == TransformMode.PUPPET &&
            vm.transformSession.previewBitmap != null &&
            tfState.puppetMesh == null &&
            !tfState.puppetBuilding
        ) {
            vm.buildPuppetWarpMesh(tfState)
        }
    }

    LaunchedEffect(polyPoints.isNotEmpty(), vm.lassoMultiPoints.isNotEmpty()) {
        if (polyPoints.isNotEmpty()) {
            vm.customUndoHook = {
                if (polyPoints.isNotEmpty()) {
                    polyPoints = polyPoints.dropLast(1)
                    vm.showActionToast(undoVertexText, R.drawable.ic_undo)
                    true
                } else {
                    false
                }
            }
        } else if (vm.lassoMultiPoints.isNotEmpty()) {
            vm.customUndoHook = {
                if (vm.lassoMultiPoints.isNotEmpty()) {
                    val undone = vm.undoLassoPoint()
                    if (undone) {
                        vm.showActionToast(context.getString(R.string.toast_undo_lasso_point), R.drawable.ic_undo)
                    }
                    undone
                } else {
                    false
                }
            }
        } else {
            vm.customUndoHook = null
        }
    }
    var isColorDropping by remember { mutableStateOf(false) }
    var colorDropPos by remember { mutableStateOf(Offset.Zero) }
    var colorDropHex by remember { mutableStateOf(vm.brushColor) }

    val diffusionWaves = remember { mutableStateListOf<FillDiffusionWave>() }
    val coroutineScope = rememberCoroutineScope()

    val triggerFillDiffusion: (Offset, Color) -> Unit = { screenOrigin, waveColor ->
        val waveId = System.currentTimeMillis()
        val anim = Animatable(0f)
        val wave = FillDiffusionWave(waveId, screenOrigin, waveColor, anim)
        diffusionWaves.add(wave)
        coroutineScope.launch {
            anim.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 480,
                    easing = FastOutSlowInEasing,
                ),
            )
            diffusionWaves.remove(wave)
        }
    }

    val currentDensity = androidx.compose.ui.platform.LocalDensity.current
    val scaledDensity = remember(currentDensity, vm.paintingUiScale) {
        androidx.compose.ui.unit.Density(
            density = currentDensity.density * vm.paintingUiScale,
            fontScale = currentDensity.fontScale * vm.paintingUiScale
        )
    }

    val studio = if (studioMode && !isZenMode && filterController == null && !vm.isCanvasAdjustActive) {
        studioFrame(vm, studioHost, scaledDensity)
    } else null
    val canvasBounds = Modifier.studioCanvas(studio)
    val hideStudioCanvas = studio?.canvasVisible == false
    LaunchedEffect(hideStudioCanvas) {
        if (hideStudioCanvas) {
            canvasTouchView?.abortAndClearRealInk()
            canvasTouchView?.frontBufferOverlay?.clearPreview()
        }
    }
    val handleColorDrop: (Offset) -> Unit = drop@{ rootPos ->
        if (studio != null && !studio.acceptsDrop(rootPos)) {
            isColorDropping = false
            return@drop
        }
        val dropScreenPos = studio?.toCanvas(rootPos) ?: rootPos
        val activeLayer = vm.layers.firstOrNull { it.index == vm.currentLayerIndex }
        when {
            activeLayer?.isGroup == true ->
                vm.showActionToast(context.getString(R.string.canvas_toast_group_not_drawable), R.drawable.ic_folder)

            activeLayer?.nodeType == 3 ->
                vm.showActionToast(context.getString(R.string.canvas_toast_filter_not_drawable), R.drawable.ic_image_adjust)

            activeLayer?.locked == true ->
                vm.showActionToast(context.getString(R.string.canvas_toast_layer_locked), R.drawable.ic_lock)

            vm.isLayerEffectivelyHidden(vm.currentLayerIndex) ->
                vm.showActionToast(context.getString(R.string.canvas_toast_layer_hidden), R.drawable.ic_eye_off)

            else -> {
                val bmpW = vm.displayBitmap?.width ?: vm.docWidth
                val bmpH = vm.displayBitmap?.height ?: vm.docHeight
                val docPos = widgetToImage(
                    dropScreenPos,
                    canvasW,
                    canvasH,
                    panX,
                    panY,
                    zoom,
                    fitScale,
                    rotation,
                    bmpW,
                    bmpH,
                    vm.docWidth,
                    vm.docHeight,
                    vm.viewFlipX,
                    vm.viewFlipY,
                )
                val canFill = if (vm.isInfiniteCanvas) {
                    val limit = InfiniteTileWindow.LIMIT.toFloat()
                    docPos.x >= -limit && docPos.x < limit && docPos.y >= -limit && docPos.y < limit
                } else {
                    docPos.x in 0f..vm.docWidth.toFloat() && docPos.y in 0f..vm.docHeight.toFloat()
                }
                if (canFill) {
                    vm.floodFill(docPos.x, docPos.y)
                    triggerFillDiffusion(dropScreenPos, parseColor(colorDropHex))
                } else {
                    vm.showActionToast(context.getString(R.string.toast_fill_inside_canvas), R.drawable.ic_fill)
                }
            }
        }
        isColorDropping = false
    }
    // Clear transient tool state when switching tools, and activate tool states
    androidx.compose.runtime.LaunchedEffect(tool) {
        if (tool == Tool.TRANSFORM) {
            val targets = vm.editTargetLayers()
            val activeLayer = vm.layers.firstOrNull { it.index == vm.currentLayerIndex }
            if (activeLayer?.isGroup == true && targets.isEmpty()) {
                vm.showActionToast(context.getString(R.string.canvas_toast_group_empty), R.drawable.ic_folder)
                return@LaunchedEffect
            }
            if (!vm.transformSession.selectionPending) {
                vm.transformSession.copyOnly = false
            }
            val b = vm.transformSession.clipboardBounds ?: vm.contentBounds()
            if (b != null && b[2] > 0 && b[3] > 0) {
                tfState.reset(
                    androidx.compose.ui.geometry.Rect(
                        b[0].toFloat(),
                        b[1].toFloat(),
                        (b[0] + b[2]).toFloat(),
                        (b[1] + b[3]).toFloat(),
                    ),
                )
            } else {
                tfState.reset(
                    androidx.compose.ui.geometry.Rect(
                        0f,
                        0f,
                        vm.docWidth.toFloat(),
                        vm.docHeight.toFloat(),
                    ),
                )
            }
            vm.startTransformPreview()
        } else {
            if (tfState.active) {
                vm.transformSession.commitSymmetryAxis()
                val isCopyOnly = vm.transformSession.copyOnly
                val effectiveMode = if (isCopyOnly) TransformMode.STANDARD else tfState.mode
                // Real-time auto-commit on tool switch
                when (effectiveMode) {
                    TransformMode.PERSPECTIVE -> {
                        val corners = tfState.quadCorners
                        if (corners.size == 4) {
                            vm.applyPerspectiveTransform(
                                corners[0].x.toDouble(),
                                corners[0].y.toDouble(),
                                corners[1].x.toDouble(),
                                corners[1].y.toDouble(),
                                corners[2].x.toDouble(),
                                corners[2].y.toDouble(),
                                corners[3].x.toDouble(),
                                corners[3].y.toDouble(),
                                tfState.bounds.left.toDouble(),
                                tfState.bounds.top.toDouble(),
                                tfState.bounds.width.toDouble(),
                                tfState.bounds.height.toDouble(),
                            )
                        }
                    }

                    TransformMode.DISTORT -> {
                        vm.applyWarpMeshTransform(
                            tfState.origMeshPoints,
                            tfState.meshPoints,
                            tfState.bounds.left.toDouble(),
                            tfState.bounds.top.toDouble(),
                            tfState.bounds.width.toDouble(),
                            tfState.bounds.height.toDouble(),
                        )
                    }

                    TransformMode.PUPPET -> {
                        vm.applyPuppetWarpTransform(tfState.puppetPins)
                    }

                    else -> {
                        val rad = Math.toRadians(tfState.rotation.toDouble())
                        val c = tfState.bounds.center
                        if (tfState.rotation != 0f || tfState.scaleX != 1f || tfState.scaleY != 1f || tfState.tx != 0f ||
                            tfState.ty != 0f || isCopyOnly
                        ) {
                            vm.applyTransform(
                                tfState.scaleX.toDouble(),
                                tfState.scaleY.toDouble(),
                                0.0,
                                0.0,
                                rad,
                                tfState.tx.toDouble(),
                                tfState.ty.toDouble(),
                                c.x.toDouble(),
                                c.y.toDouble(),
                            )
                        } else {
                            vm.cancelTransformPreview()
                            if (vm.hasSelection && tool.group != ToolGroup.SELECTION) {
                                vm.stashAndClearSelection()
                            }
                        }
                    }
                }
            }
            tfState.active = false
            vm.transformSession.importPending = false
        }
        if (tool == Tool.CROP) {
            if (!vm.isCanvasAdjustActive) {
                vm.enterCanvasAdjustMode(CanvasAdjustMode.CROP_EXPAND)
            }
        } else {
            if (vm.isCanvasAdjustActive && vm.canvasAdjustState.mode == CanvasAdjustMode.CROP_EXPAND) {
                vm.exitCanvasAdjustMode()
            }
        }
        if (tool != Tool.SELECT_POLYGON) {
            polyPoints = emptyList()
        }
        if (tool != Tool.SHAPES && vm.shapeState.active) {
            vm.commitActiveShape()
        }
        if (tool != Tool.GRADIENT && vm.gradientState.active) {
            vm.commitActiveGradient()
        }
        if (tool != Tool.TEXT && vm.isTypographyEditing) {
            if (vm.typographyConfig.text.isNotBlank()) {
                vm.commitTypographyToCanvas()
            } else {
                vm.cancelTypographyEditing()
            }
        }
        if (tool != Tool.LASSO && vm.lassoMultiPoints.isNotEmpty()) {
            vm.cancelLassoMulti()
        }
    }

    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            vm.flushPendingTimelapseCapture()
            if (tfState.active || vm.transformSession.previewBitmap != null) {
                vm.drawingGuide = vm.transformSession.cancelSymmetryAxis(vm.drawingGuide)
                vm.cancelTransformPreview()
                tfState.active = false
                vm.transformSession.importPending = false
            }
        }
    }

    val hazeState = remember { HazeState() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Morandi.canvasBg)
            .then(if (studioMode) Modifier.measureStudio(studioHost) else Modifier)
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent {
                if (vm.isQuickShapeEditing) {
                    true
                } else if (vm.isTextInputActive || vm.isShortcutRecordingActive) {
                    false
                } else {
                    vm.handleKeyEvent(it)
                }
            }
    ) {
        // ---- Canvas workspace
        Box(
            modifier =
                canvasBounds
                    // Keep the canvas touch target above tool/layer controls while the brush
                    // transaction is open. The edit bar remains above it at zIndex 2000.
                    .zIndex(if (vm.isQuickShapeEditing) 1900f else studio?.canvasLevel ?: 0f)
                    .background(Color.Transparent)
                    .then(
                        if (vm.blurBackground) Modifier.haze(hazeState) else Modifier,
                    ),
        ) {
            CanvasView(
                vm = vm,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .onSizeChanged {
                            canvasW = it.width
                            canvasH = it.height
                        },
                zoom = zoomState,
                rotation = rotationState,
                panX = panXState,
                panY = panYState,
                flipX = vm.viewFlipX,
                flipY = vm.viewFlipY,
                fitScale = fitScale,
                onFitScale = {
                    if (vm.isInfiniteCanvas && (it != fitScale || zoom < CanvasFit.minimumZoom(true, it))) {
                        setCenteredTransform(newFit = it)
                    }
                    fitScale = it
                },
                onTransform = { z, r, px, py ->
                    zoom = z
                    rotation = r
                    panX = px
                    panY = py
                    if (chromeEntered && vm.transformToastEnabled) {
                        indicatorState.onPinch()
                    }
                },
                onTouchViewReady = { canvasTouchView = it },
                onTextRequested = { _, _ ->
                    vm.typographyInputFocusTrigger++
                },
                tool = tool,
                tfState = tfState,
                polyPoints = polyPoints,
                onPolyPoint = { polyPoints = polyPoints + it },
                onPolyPopPoint = {
                    if (polyPoints.isNotEmpty()) {
                        polyPoints = polyPoints.dropLast(1)
                    }
                },
                fillTolerance = vm.fillTolerance,
                gradientType = gradientType,
                liquifyStrength = vm.liquifyStrength,
                liquifyHardness = vm.liquifyHardness,
                liquifyMode = vm.liquifyMode,
                liquifyBrushSize = effectiveLiquifyBrushSize,
                overlayPanelsOpen = hideStudioCanvas || studioHost.dragging ||
                    com.reverie.paint.model.RealInkHoldPolicy.overlayPanelsBlockHold(
                    brushPanelBlocking = com.reverie.paint.model.RealInkHoldPolicy.brushPanelBlocksHold(
                        open = brushPanelOpen, pinned = vm.panelPinningEnabled && vm.isBrushPanelPinned,
                    ),
                    layerPanelBlocking = com.reverie.paint.model.RealInkHoldPolicy.layerPanelBlocksHold(
                        open = layerPanelOpen,
                        pinned = vm.panelPinningEnabled && vm.isLayerPanelPinned,
                        filterAdjustPassThrough = layerPanelPassThrough,
                    ),
                    colorPanelBlocking = com.reverie.paint.model.RealInkHoldPolicy.colorPanelBlocksHold(
                        open = colorPanelOpen, pinned = vm.isColorPanelPinned,
                    ),
                    settingsPanelOpen = settingsPanelOpen,
                    moreToolsOpen = moreToolsOpen,
                    drawingGuidePanelOpen = drawingGuidePanelOpen,
                    modalDialogOpen = showExitSaveDialog || showDiscardConfirmDialog ||
                        vm.showLowStorageDialog || vm.showLowMemoryDialog ||
                        vm.showToolbarSqueezedDialog ||
                        canvasEditMenuCustomizeOpen ||
                        vm.pluginManagerOpen || vm.pluginConsoleOpen ||
                        vm.activeLayerDrag != null,
                ),
                drawingGuidePanelOpen = drawingGuidePanelOpen,
                filterSessionActive = (filterController != null),
                onFilterSlideDelta = filterController?.let { c -> { delta -> c.onSlideDelta(delta) } },
                onFilterHoldingCompare = filterController?.let { c -> { holding -> c.updateHoldingCompare(holding) } },
                onRotationSnap = {
                    // 进入 90° 倍数吸附区: 亮出角度 HUD (触觉反馈在 CanvasTouchView 内触发)
                    flashIndicator()
                },
            )

            // 插件画布叠加层 (只画矢量指令与像素块, 不写引擎像素/不碰前缓冲; 位于画布之上、其它浮窗之下)
            PluginCanvasOverlay(
                vm = vm,
                zoom = zoomState,
                rotation = rotationState,
                panX = panXState,
                panY = panYState,
                fitScale = fitScale,
                flipX = vm.viewFlipX,
                flipY = vm.viewFlipY,
            )

            // Diffusion Animation Canvas Overlay
            if (diffusionWaves.isNotEmpty()) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    for (wave in diffusionWaves) {
                        val t = wave.anim.value
                        val maxR = maxOf(size.width, size.height) * 0.45f
                        val curR = maxR * t
                        val alpha = (1f - t).coerceIn(0f, 1f)

                        // 1. Soft radial glowing fill expanding and dissolving
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    wave.color.copy(alpha = alpha * 0.45f),
                                    wave.color.copy(alpha = alpha * 0.15f),
                                    wave.color.copy(alpha = 0f),
                                ),
                                center = wave.origin,
                                radius = maxOf(1f, curR),
                            ),
                            radius = curR,
                            center = wave.origin,
                        )

                        // 2. Main expanding outer wave ring
                        drawCircle(
                            color = wave.color.copy(alpha = alpha * 0.85f),
                            radius = curR,
                            center = wave.origin,
                            style = Stroke(
                                width = (5.dp.toPx() * (1f - t * 0.6f)).coerceAtLeast(1.5f),
                            ),
                        )

                        // 3. Secondary concentric ripple
                        if (t > 0.12f) {
                            val t2 = ((t - 0.12f) / 0.88f).coerceIn(0f, 1f)
                            val r2 = curR * 0.68f
                            val alpha2 = (1f - t2).coerceIn(0f, 1f)
                            drawCircle(
                                color = wave.color.copy(alpha = alpha2 * 0.55f),
                                radius = r2,
                                center = wave.origin,
                                style = Stroke(
                                    width = 2.5.dp.toPx(),
                                ),
                            )
                        }

                        // 4. Center splash flash
                        if (t < 0.35f) {
                            val splashAlpha = ((0.35f - t) / 0.35f).coerceIn(0f, 1f)
                            val splashR = 18.dp.toPx() * (1f + t * 2f)
                            drawCircle(
                                color = Color.White.copy(alpha = splashAlpha * 0.7f),
                                radius = splashR,
                                center = wave.origin,
                            )
                        }
                    }
                }
            }

            // Canvas Adjust Overlay (Interactive handles + 9-grid guidelines + dimension badge)
            if (vm.isCanvasAdjustActive) {
                CanvasAdjustOverlay(
                    vm = vm,
                    zoom = zoomState,
                    rotation = rotationState,
                    panX = panXState,
                    panY = panYState,
                    fitScale = fitScale,
                    onViewTransform = { z, r, px, py ->
                        canvasTouchView?.applyViewTransform(z, r, px, py)
                            ?: vm.activeTouchView?.applyViewTransform(z, r, px, py)
                        if (chromeEntered && vm.transformToastEnabled) {
                            indicatorState.onPinch()
                        }
                    },
                )
            }

        }

        val requestExit: () -> Unit = {
            if (vm.collab.isActive) {
                vm.requestEndCollabAndPromptSave(closeRoomForAll = false)
            } else if (vm.hasUnsavedChanges()) {
                showExitSaveDialog = true
            } else {
                vm.discardAndExit()
            }
        }

        PaintingGlobalDialogs(
            vm = vm,
            showExitSaveDialog = showExitSaveDialog,
            showDiscardConfirmDialog = showDiscardConfirmDialog,
            onCloseExitSaveDialog = { showExitSaveDialog = false },
            onDiscardFromExitSave = {
                showExitSaveDialog = false
                showDiscardConfirmDialog = true
            },
            onCloseDiscardConfirmDialog = { showDiscardConfirmDialog = false },
        )

        com.reverie.paint.ui.components.DragHoverOverlay(
            visible = vm.isDraggingExternal,
            hint = stringResource(R.string.drag_drop_import_hint),
        )

        // BackHandler for Android system back button/gesture: close active panels first, then request exit
        androidx.activity.compose.BackHandler {
            when {
                vm.isQuickShapeEditing -> vm.cancelQuickShape()
                vm.isCanvasAdjustActive -> vm.exitCanvasAdjustMode()
                filterController != null -> filterController.cancel()
                vm.pendingExternalImageUri != null -> vm.pendingExternalImageUri = null
                vm.pendingExternalBrushUris != null -> vm.pendingExternalBrushUris = null
                vm.showLowStorageDialog -> vm.showLowStorageDialog = false
                vm.showLowMemoryDialog -> vm.showLowMemoryDialog = false
                vm.showToolbarSqueezedDialog -> vm.showToolbarSqueezedDialog = false
                vm.collab.showEndSaveDialog -> vm.collab.showEndSaveDialog = false
                vm.collab.showRoomSheet -> vm.collab.showRoomSheet = false
                vm.collab.showLobbyDialog -> vm.collab.showLobbyDialog = false
                showDiscardConfirmDialog -> showDiscardConfirmDialog = false
                showExitSaveDialog -> showExitSaveDialog = false
                brushPanelOpen && !(vm.panelPinningEnabled && vm.isBrushPanelPinned) -> {
                    brushPanelOpen = false
                    vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                }
                layerPanelOpen && !(vm.panelPinningEnabled && vm.isLayerPanelPinned) -> {
                    layerRoute = LayerPanelRoute.Closed
                    vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                }
                colorPanelOpen && !vm.isColorPanelPinned -> colorPanelOpen = false
                brushPanelOpen -> {
                    brushPanelOpen = false
                    vm.isBrushPanelPinned = false
                    vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                }
                layerPanelOpen -> {
                    layerRoute = LayerPanelRoute.Closed
                    vm.isLayerPanelPinned = false
                    vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                }
                colorPanelOpen -> colorPanelOpen = false
                settingsPanelOpen -> settingsPanelOpen = false
                drawingGuidePanelOpen -> drawingGuidePanelOpen = false
                moreToolsOpen -> moreToolsOpen = false
                selectionPanelOpen -> selectionPanelOpen = false
                selectionPropsOpen -> selectionPropsOpen = false
                tfState.active -> cancelTransform()
                vm.currentToolId != "brush" -> vm.applyTool("brush")
                // 画布已处于干净状态: 由"返回键行为"设置决定兜底动作
                // (历史行为为忽略返回, 防误触退出画布)
                vm.backKeyAction == BackKeyAction.OPEN_SETTINGS -> settingsPanelOpen = true
                vm.backKeyAction == BackKeyAction.EXIT -> requestExit()
                else -> {
                    // 无行为: 忽略系统返回手势/返回键，防止误触退出画布；
                    // 用户必须点击顶栏的关闭 (X) 按钮退出
                }
            }
        }

        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalDensity provides scaledDensity
        ) {
            if (!isZenMode && filterController == null && !vm.isCanvasAdjustActive) {
                val selectRailTool: (Tool) -> Unit = {
                    when (it) {
                        Tool.MIXING_PALETTE -> {
                            vm.mixingPaletteOpen = !vm.mixingPaletteOpen
                            moreToolsOpen = false
                        }
                        Tool.REFERENCE -> {
                            vm.referenceWindowOpen = !vm.referenceWindowOpen
                            vm.persistReferenceState()
                            moreToolsOpen = false
                        }
                        Tool.SHORTCUT -> {
                            vm.quickActionWindowOpen = !vm.quickActionWindowOpen
                            vm.persistQuickActionsState()
                            moreToolsOpen = false
                        }
                        Tool.QUICK_BRUSH -> {
                            vm.quickBrushWindowOpen = !vm.quickBrushWindowOpen
                            vm.persistQuickBrushState()
                            moreToolsOpen = false
                        }
                        Tool.QUICK_COLOR -> {
                            vm.quickColorWindowOpen = !vm.quickColorWindowOpen
                            vm.persistQuickColorState()
                            moreToolsOpen = false
                        }
                        Tool.QUICK_OKLCH -> {
                            vm.quickOklchWindowOpen = !vm.quickOklchWindowOpen
                            vm.persistQuickOklchState()
                            moreToolsOpen = false
                        }
                        Tool.QUICK_LAYER -> {
                            vm.quickLayerWindowOpen = !vm.quickLayerWindowOpen
                            vm.persistQuickLayerState()
                            moreToolsOpen = false
                        }
                        Tool.DRAWING_GUIDE, Tool.SYMMETRY, Tool.PERSPECTIVE -> {
                            drawingGuidePanelOpen = !drawingGuidePanelOpen
                            moreToolsOpen = false
                        }
                        else -> {
                            vm.applyTool(it.id)
                            if (it in selectionTools && vm.currentToolId == it.id) {
                                selectionPanelOpen = true
                            }
                            moreToolsOpen = false
                        }
                    }
                }
                if (studioMode) {
                    if (studio != null) {
                        StudioWorkspace(vm, studio, studioHost) { item, vertical, lanes ->
                            StudioContent(
                                vm, item, vertical, lanes, tool, selectRailTool, moreToolsOpen,
                                toggleMore = { moreToolsOpen = !moreToolsOpen },
                                canvasScale = { (zoomState.floatValue * fitScale).coerceAtLeast(.001f) },
                                settings = { settingsPanelOpen = true },
                                exit = requestExit,
                                layerList = layerListState,
                                haze = hazeState,
                                layerDetails = { id ->
                                    layerRoute = LayerPanelRoute.Detail(id)
                                    moreToolsOpen = false
                                    settingsPanelOpen = false
                                },
                                startFilter = { activeFilterSession = it },
                                startColor = {
                                    colorDropHex = vm.brushColor
                                    colorDropPos = it
                                    isColorDropping = true
                                },
                                moveColor = { colorDropPos = it },
                                endColor = handleColorDrop,
                                cancelColor = { isColorDropping = false },
                            )
                        }
                    }
                } else if (vm.floatingUiConfig.enabled) {
                    val config = vm.floatingUiConfig
                    val margin = config.marginDp.dp
                    val topPos = config.topBarPosition
                    val toolPos = config.toolRailPosition
                    val sliderPos = config.sliderRailPosition

                    val floatingScale = config.scale * 1.13f
                    val floatingDensity = androidx.compose.ui.unit.Density(
                        density = currentDensity.density * floatingScale,
                        fontScale = currentDensity.fontScale * floatingScale,
                    )

                    // Helper to detect if a panel occupies a corner
                    // Corners: TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT
                    // A panel occupies a corner if:
                    // TOP+START -> TOP_LEFT; TOP+END -> TOP_RIGHT
                    // BOTTOM+START -> BOTTOM_LEFT; BOTTOM+END -> BOTTOM_RIGHT
                    // LEFT+START -> TOP_LEFT; LEFT+END -> BOTTOM_LEFT
                    // RIGHT+START -> TOP_RIGHT; RIGHT+END -> BOTTOM_RIGHT
                    fun getPanelCorner(pos: com.reverie.paint.model.PanelPosition): String? {
                        return when (pos.edge) {
                            com.reverie.paint.model.PanelEdge.TOP -> when (pos.alignment) {
                                com.reverie.paint.model.PanelAlignment.START -> "TOP_LEFT"
                                com.reverie.paint.model.PanelAlignment.END -> "TOP_RIGHT"
                                com.reverie.paint.model.PanelAlignment.CENTER -> null
                            }
                            com.reverie.paint.model.PanelEdge.BOTTOM -> when (pos.alignment) {
                                com.reverie.paint.model.PanelAlignment.START -> "BOTTOM_LEFT"
                                com.reverie.paint.model.PanelAlignment.END -> "BOTTOM_RIGHT"
                                com.reverie.paint.model.PanelAlignment.CENTER -> null
                            }
                            com.reverie.paint.model.PanelEdge.LEFT -> when (pos.alignment) {
                                com.reverie.paint.model.PanelAlignment.START -> "TOP_LEFT"
                                com.reverie.paint.model.PanelAlignment.END -> "BOTTOM_LEFT"
                                com.reverie.paint.model.PanelAlignment.CENTER -> null
                            }
                            com.reverie.paint.model.PanelEdge.RIGHT -> when (pos.alignment) {
                                com.reverie.paint.model.PanelAlignment.START -> "TOP_RIGHT"
                                com.reverie.paint.model.PanelAlignment.END -> "BOTTOM_RIGHT"
                                com.reverie.paint.model.PanelAlignment.CENTER -> null
                            }
                        }
                    }

                    val allPanels = listOf(
                        "TOPBAR" to topPos,
                        "TOOLRAIL" to toolPos,
                        "SLIDERRAIL" to sliderPos,
                    )

                    // Group panels by PanelPosition to prevent overlapping if assigned to identical slot
                    val positionGroups = allPanels.groupBy({ it.second }, { it.first })

                    fun resolveFloatingModifier(
                        panelId: String,
                        pos: com.reverie.paint.model.PanelPosition,
                    ): Modifier {
                        val edge = pos.edge
                        val align = pos.alignment
                        val sharingPanels = (positionGroups[pos] ?: listOf(panelId)).sortedBy { id ->
                            val idx = config.panelOrder.indexOf(id)
                            if (idx < 0) 99 else idx
                        }
                        val layerIdx = sharingPanels.indexOf(panelId).coerceAtLeast(0)
                        val parallelInwardOffset = if (edge.isHorizontal) (layerIdx * 46).dp else (layerIdx * 48).dp

                        // Perpendicular corner avoidance:
                        // Vertical panels stay against the edge.
                        // Horizontal panels (like top/bottom bars) yield and shift horizontally inwards (away from the corner along the screen edge)
                        // by 36dp (vertical panel width) + 8dp spacing = 44dp, so they don't get pushed into the canvas or overlap vertically!
                        val myCorner = getPanelCorner(pos)
                        val hasPerpendicularNeighborInCorner = if (myCorner != null && edge.isHorizontal) {
                            allPanels.any { (otherId, otherPos) ->
                                otherId != panelId && otherPos.edge.isVertical && getPanelCorner(otherPos) == myCorner
                            }
                        } else false

                        val cornerInwardShift = if (hasPerpendicularNeighborInCorner) 44.dp else 0.dp

                        val baseAlignment = when (edge) {
                            com.reverie.paint.model.PanelEdge.TOP -> {
                                when (align) {
                                    com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart
                                    com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.TopCenter
                                    com.reverie.paint.model.PanelAlignment.END -> Alignment.TopEnd
                                }
                            }
                            com.reverie.paint.model.PanelEdge.BOTTOM -> {
                                when (align) {
                                    com.reverie.paint.model.PanelAlignment.START -> Alignment.BottomStart
                                    com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.BottomCenter
                                    com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd
                                }
                            }
                            com.reverie.paint.model.PanelEdge.LEFT -> {
                                when (align) {
                                    com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart
                                    com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterStart
                                    com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomStart
                                }
                            }
                            com.reverie.paint.model.PanelEdge.RIGHT -> {
                                when (align) {
                                    com.reverie.paint.model.PanelAlignment.START -> Alignment.TopEnd
                                    com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterEnd
                                    com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd
                                }
                            }
                        }

                        val paddingModifier = when (edge) {
                            com.reverie.paint.model.PanelEdge.TOP -> {
                                when (align) {
                                    com.reverie.paint.model.PanelAlignment.START -> Modifier.padding(start = margin + cornerInwardShift, top = margin + parallelInwardOffset)
                                    com.reverie.paint.model.PanelAlignment.CENTER -> Modifier.padding(top = margin + parallelInwardOffset)
                                    com.reverie.paint.model.PanelAlignment.END -> Modifier.padding(end = margin + cornerInwardShift, top = margin + parallelInwardOffset)
                                }
                            }
                            com.reverie.paint.model.PanelEdge.BOTTOM -> {
                                when (align) {
                                    com.reverie.paint.model.PanelAlignment.START -> Modifier.padding(start = margin + cornerInwardShift, bottom = margin + parallelInwardOffset)
                                    com.reverie.paint.model.PanelAlignment.CENTER -> Modifier.padding(bottom = margin + parallelInwardOffset)
                                    com.reverie.paint.model.PanelAlignment.END -> Modifier.padding(end = margin + cornerInwardShift, bottom = margin + parallelInwardOffset)
                                }
                            }
                            com.reverie.paint.model.PanelEdge.LEFT -> {
                                when (align) {
                                    com.reverie.paint.model.PanelAlignment.START -> Modifier.padding(start = margin + parallelInwardOffset, top = margin)
                                    com.reverie.paint.model.PanelAlignment.CENTER -> Modifier.padding(start = margin + parallelInwardOffset)
                                    com.reverie.paint.model.PanelAlignment.END -> Modifier.padding(start = margin + parallelInwardOffset, bottom = margin)
                                }
                            }
                            com.reverie.paint.model.PanelEdge.RIGHT -> {
                                when (align) {
                                    com.reverie.paint.model.PanelAlignment.START -> Modifier.padding(end = margin + parallelInwardOffset, top = margin)
                                    com.reverie.paint.model.PanelAlignment.CENTER -> Modifier.padding(end = margin + parallelInwardOffset)
                                    com.reverie.paint.model.PanelAlignment.END -> Modifier.padding(end = margin + parallelInwardOffset, bottom = margin)
                                }
                            }
                        }

                        val insetsModifier = when (edge) {
                            com.reverie.paint.model.PanelEdge.TOP -> Modifier.statusBarsPadding()
                            com.reverie.paint.model.PanelEdge.BOTTOM -> Modifier.navigationBarsPadding()
                            else -> Modifier
                        }

                        return Modifier.align(baseAlignment).then(insetsModifier).then(paddingModifier)
                    }

                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.ui.platform.LocalDensity provides floatingDensity
                    ) {
                        androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        // The other rails size independently of the custom actions. Measure their capsules
                        // inside the docking padding so a long shortcut list cannot cover a neighboring rail.
                        var toolLength by remember { mutableIntStateOf(0) }
                        var sliderLength by remember { mutableIntStateOf(0) }
                        val verticalBar = topPos.edge.isVertical
                        val barLimit = if (config.topBarActionIds.isEmpty()) {
                            Modifier
                        } else {
                            val limit = TopBarActions.maxLengthDp(
                                config,
                                if (verticalBar) maxHeight.value else maxWidth.value,
                                with(floatingDensity) { toolLength.toDp().value },
                                with(floatingDensity) { sliderLength.toDp().value },
                            ).dp
                            // Keep the five fixed controls and at least one custom button on crowded layouts.
                            val cells = 6 + (if (vm.anim.enabled) 1 else 0) + (if (vm.collab.isActive) 1 else 0)
                            val length = maxOf(limit, (cells * 34 + 6).dp)
                            if (verticalBar) Modifier.heightIn(max = length) else Modifier.widthIn(max = length)
                        }

                        // 1. Floating TopBar
                        TopBar(
                            modifier = resolveFloatingModifier("TOPBAR", topPos)
                                .then(barLimit)
                                .zIndex(50f)
                                .paintingChromeEntrance(topBarEntrance, topPos.edge),
                        vm = vm,
                        opacity = vm.uiOpacity,
                        hazeState = hazeState,
                        isFloating = true,
                        isVertical = topPos.edge.isVertical,
                        onBack = requestExit,
                        onRotateCw = {
                            setCenteredTransform(newRotation = (rotation + 90f) % 360f)
                            flashIndicator()
                        },
                        onRotateCcw = {
                            setCenteredTransform(newRotation = (rotation - 90f + 360f) % 360f)
                            flashIndicator()
                        },
                        onZoomIn = {
                            stepZoom(increase = true)
                            flashIndicator()
                        },
                        onZoomOut = {
                            stepZoom(increase = false)
                            flashIndicator()
                        },
                        onLayers = {
                            layerRoute = LayerPanelRoute.Layers
                            if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                                vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                                brushPanelOpen = false
                                vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!vm.isColorPanelPinned) colorPanelOpen = false
                            settingsPanelOpen = false
                            moreToolsOpen = false
                        },
                        onSettings = {
                            settingsPanelOpen = true
                            if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                                layerRoute = LayerPanelRoute.Closed
                                vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                                brushPanelOpen = false
                                vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!vm.isColorPanelPinned) colorPanelOpen = false
                            moreToolsOpen = false
                            drawingGuidePanelOpen = false
                        },
                    )

                    val toolLayer = (positionGroups[toolPos] ?: listOf("TOOLRAIL")).sortedBy { id ->
                        val idx = config.panelOrder.indexOf(id)
                        if (idx < 0) 99 else idx
                    }.indexOf("TOOLRAIL").coerceAtLeast(0)

                    val sliderLayer = (positionGroups[sliderPos] ?: listOf("SLIDERRAIL")).sortedBy { id ->
                        val idx = config.panelOrder.indexOf(id)
                        if (idx < 0) 99 else idx
                    }.indexOf("SLIDERRAIL").coerceAtLeast(0)

                    val topLayer = (positionGroups[topPos] ?: listOf("TOPBAR")).sortedBy { id ->
                        val idx = config.panelOrder.indexOf(id)
                        if (idx < 0) 99 else idx
                    }.indexOf("TOPBAR").coerceAtLeast(0)

                    val sharesEdgeWithSlider = toolPos.edge == sliderPos.edge && toolLayer == sliderLayer
                    val sharesEdgeWithTopBar = toolPos.edge == topPos.edge && toolLayer == topLayer

                    val adaptiveToolRailMaxDimension: androidx.compose.ui.unit.Dp = if (toolPos.edge.isVertical) {
                        val totalH = maxHeight
                        val sliderHeightDp = if (sharesEdgeWithSlider) {
                            with(floatingDensity) {
                                if (vm.railSliderPanelHeightPx > 0f) vm.railSliderPanelHeightPx.toDp() else 280.dp
                            }
                        } else 0.dp
                        val topBarHeightDp = if (sharesEdgeWithTopBar) {
                            if (topPos.edge.isVertical) 200.dp else 44.dp
                        } else 0.dp

                        val gap = 12.dp
                        var occupied = margin * 2
                        if (sharesEdgeWithSlider) occupied += sliderHeightDp + gap
                        if (sharesEdgeWithTopBar) occupied += topBarHeightDp + gap

                        if (toolPos.alignment == com.reverie.paint.model.PanelAlignment.CENTER && (sharesEdgeWithSlider || sharesEdgeWithTopBar)) {
                            val oneSideOccupied = maxOf(
                                if (sharesEdgeWithSlider) sliderHeightDp + gap else 0.dp,
                                if (sharesEdgeWithTopBar) topBarHeightDp + gap else 0.dp,
                            )
                            ((totalH / 2f - margin - oneSideOccupied) * 2f).coerceAtLeast(0.dp)
                        } else {
                            totalH - occupied
                        }
                    } else {
                        val totalW = maxWidth
                        val sliderWidthDp = if (sharesEdgeWithSlider) {
                            with(floatingDensity) {
                                if (vm.railSliderPanelWidthPx > 0f) vm.railSliderPanelWidthPx.toDp() else 280.dp
                            }
                        } else 0.dp
                        val topBarWidthDp = if (sharesEdgeWithTopBar) {
                            if (topPos.edge.isHorizontal) 260.dp else 44.dp
                        } else 0.dp

                        val gap = 12.dp
                        var occupied = margin * 2
                        if (sharesEdgeWithSlider) occupied += sliderWidthDp + gap
                        if (sharesEdgeWithTopBar) occupied += topBarWidthDp + gap

                        if (toolPos.alignment == com.reverie.paint.model.PanelAlignment.CENTER && (sharesEdgeWithSlider || sharesEdgeWithTopBar)) {
                            val oneSideOccupied = maxOf(
                                if (sharesEdgeWithSlider) sliderWidthDp + gap else 0.dp,
                                if (sharesEdgeWithTopBar) topBarWidthDp + gap else 0.dp,
                            )
                            ((totalW / 2f - margin - oneSideOccupied) * 2f).coerceAtLeast(0.dp)
                        } else {
                            totalW - occupied
                        }
                    }

                    val isSqueezed = (sharesEdgeWithSlider || sharesEdgeWithTopBar) && adaptiveToolRailMaxDimension < 72.dp
                    androidx.compose.runtime.LaunchedEffect(isSqueezed, vm.toolbarSqueezedWarningDismissed, vm.pinnedTools.size) {
                        if (isSqueezed && !vm.toolbarSqueezedWarningDismissed && vm.pinnedTools.isNotEmpty()) {
                            kotlinx.coroutines.delay(300)
                            if (adaptiveToolRailMaxDimension < 72.dp && !vm.toolbarSqueezedWarningDismissed) {
                                vm.showToolbarSqueezedDialog = true
                            }
                        }
                    }

                    // 2. Floating ToolRail
                    FloatingToolRailCapsule(
                        modifier = resolveFloatingModifier("TOOLRAIL", toolPos)
                            .onSizeChanged { toolLength = if (verticalBar) it.height else it.width }
                            .zIndex(50f)
                            .paintingChromeEntrance(toolRailEntrance, toolPos.edge),
                        vm = vm,
                        hazeState = hazeState,
                        opacity = vm.uiOpacity.toDouble(),
                        maxDimension = adaptiveToolRailMaxDimension.coerceAtLeast(72.dp),
                        tool = tool,
                        onTool = selectRailTool,
                        moreToolsOpen = moreToolsOpen,
                        onToggleMoreTools = {
                            if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                                brushPanelOpen = false
                                vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!vm.isColorPanelPinned) colorPanelOpen = false
                            if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                                layerRoute = LayerPanelRoute.Closed
                                vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            settingsPanelOpen = false
                            moreToolsOpen = !moreToolsOpen
                        },
                        onOpenBrush = {
                            brushPanelOpen = true
                            if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                                vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!vm.isColorPanelPinned) colorPanelOpen = false
                            if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                                layerRoute = LayerPanelRoute.Closed
                                vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            settingsPanelOpen = false
                            moreToolsOpen = false
                        },
                        isHorizontal = toolPos.edge.isHorizontal,
                    )

                    // 3. Floating SliderRail
                    FloatingSliderRailCapsule(
                        modifier = resolveFloatingModifier("SLIDERRAIL", sliderPos)
                            .onSizeChanged { sliderLength = if (verticalBar) it.height else it.width }
                            .zIndex(50f)
                            .paintingChromeEntrance(sliderRailEntrance, sliderPos.edge),
                        vm = vm,
                        hazeState = hazeState,
                        opacity = vm.uiOpacity.toDouble(),
                        brushSize = vm.brushSize,
                        canvasScale = { (zoomState.floatValue * fitScale).coerceAtLeast(0.001f) },
                        onBrushSize = { size, commit -> vm.updateBrushSize(size, commit) },
                        brushOpacity = vm.brushOpacity,
                        onOpacity = { op, commit ->
                            vm.updateBrushOpacity(op, commit)
                            if (commit) {
                                vm.releaseCanvasCirclePreview()
                            } else {
                                vm.triggerCanvasCirclePreview(PaintViewModel.CanvasCirclePreviewKind.BRUSH_OPACITY, pinned = true)
                            }
                        },
                        brushColor = vm.brushColor,
                        onOpenColor = {
                            colorPanelOpen = true
                            if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                                brushPanelOpen = false
                                vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                                layerRoute = LayerPanelRoute.Closed
                                vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            settingsPanelOpen = false
                            moreToolsOpen = false
                        },
                        onColorDropStart = { pos ->
                            colorDropHex = vm.brushColor
                            colorDropPos = pos
                            isColorDropping = true
                        },
                        onColorDropMove = { pos ->
                            colorDropPos = pos
                        },
                        onColorDropEnd = { pos ->
                            handleColorDrop(pos)
                        },
                        onColorDropCancel = {
                            isColorDropping = false
                        },
                        isHorizontal = sliderPos.edge.isHorizontal,
                    )
                }
            }
        } else {
                // ---- Default Attached Top bar ----
                    TopBar(
                        modifier = Modifier
                            .align(if (vm.leftHandMode) Alignment.TopStart else Alignment.TopEnd)
                            .statusBarsPadding()
                            .zIndex(50f)
                            .paintingChromeEntrance(
                                progress = topBarEntrance,
                                edge = com.reverie.paint.model.PanelEdge.TOP,
                            ),
                        vm = vm,
                        opacity = vm.uiOpacity,
                        hazeState = hazeState,
                        onBack = requestExit,
                        onRotateCw = {
                            setCenteredTransform(newRotation = (rotation + 90f) % 360f)
                            flashIndicator()
                        },
                        onRotateCcw = {
                            setCenteredTransform(newRotation = (rotation - 90f + 360f) % 360f)
                            flashIndicator()
                        },
                        onZoomIn = {
                            stepZoom(increase = true)
                            flashIndicator()
                        },
                        onZoomOut = {
                            stepZoom(increase = false)
                            flashIndicator()
                        },
                        onLayers = {
                            layerRoute = LayerPanelRoute.Layers
                            if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                                vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                                brushPanelOpen = false
                                vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!vm.isColorPanelPinned) colorPanelOpen = false
                            settingsPanelOpen = false
                            moreToolsOpen = false
                        },
                        onSettings = {
                            settingsPanelOpen = true
                            if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                                layerRoute = LayerPanelRoute.Closed
                                vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                                brushPanelOpen = false
                                vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!vm.isColorPanelPinned) colorPanelOpen = false
                            moreToolsOpen = false
                            drawingGuidePanelOpen = false
                        },
                    )

                    // ---- Default Attached Left tool rail ----
                    ToolRail(
                        modifier =
                            Modifier
                                .align(if (vm.leftHandMode) Alignment.TopEnd else Alignment.TopStart)
                                .statusBarsPadding()
                                .padding(top = 48.dp) // Gap from top bar
                                .navigationBarsPadding()
                                .fillMaxHeight()
                                .zIndex(50f)
                                .paintingChromeEntrance(
                                    progress = toolRailEntrance,
                                    edge = if (vm.leftHandMode) {
                                        com.reverie.paint.model.PanelEdge.RIGHT
                                    } else {
                                        com.reverie.paint.model.PanelEdge.LEFT
                                    },
                                ),
                        vm = vm,
                        hazeState = hazeState,
                        opacity = vm.uiOpacity.toDouble(),
                        tool = tool,
                        onTool = selectRailTool,
                        moreToolsOpen = moreToolsOpen,
                        onToggleMoreTools = {
                            if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                                brushPanelOpen = false
                                vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!vm.isColorPanelPinned) colorPanelOpen = false
                            if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                                layerRoute = LayerPanelRoute.Closed
                                vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            settingsPanelOpen = false
                            moreToolsOpen = !moreToolsOpen
                        },
                        brushSize = vm.brushSize,
                        canvasScale = { (zoomState.floatValue * fitScale).coerceAtLeast(0.001f) },
                        onBrushSize = { size, commit -> vm.updateBrushSize(size, commit) },
                        popupOpacity = vm.popupPanelOpacity,
                        brushOpacity = vm.brushOpacity,
                        onOpacity = { op, commit ->
                            vm.updateBrushOpacity(op, commit)
                            if (commit) {
                                vm.releaseCanvasCirclePreview()
                            } else {
                                vm.triggerCanvasCirclePreview(PaintViewModel.CanvasCirclePreviewKind.BRUSH_OPACITY, pinned = true)
                            }
                        },
                        brushColor = vm.brushColor,
                        onOpenBrush = {
                            brushPanelOpen = true
                            if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                                vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!vm.isColorPanelPinned) colorPanelOpen = false
                            if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                                layerRoute = LayerPanelRoute.Closed
                                vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            settingsPanelOpen = false
                            moreToolsOpen = false
                        },
                        onOpenColor = {
                            colorPanelOpen = true
                            if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                                brushPanelOpen = false
                                vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                                layerRoute = LayerPanelRoute.Closed
                                vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                            }
                            settingsPanelOpen = false
                            moreToolsOpen = false
                        },
                        onColorDropStart = { pos ->
                            colorDropHex = vm.brushColor
                            colorDropPos = pos
                            isColorDropping = true
                        },
                        onColorDropMove = { pos ->
                            colorDropPos = pos
                        },
                        onColorDropEnd = { pos ->
                            handleColorDrop(pos)
                        },
                        onColorDropCancel = {
                            isColorDropping = false
                        },
                    )
                }
            }

        // ---- Dynamic bottom padding for bottom-docked tool panels (avoid overlapping with floating panels docked at BOTTOM & animation timeline) ----
        val baseBottomDockPadding = remember(vm.floatingUiConfig) {
            if (vm.floatingUiConfig.enabled) {
                val bottomPanels = listOf(
                    vm.floatingUiConfig.topBarPosition,
                    vm.floatingUiConfig.toolRailPosition,
                    vm.floatingUiConfig.sliderRailPosition,
                ).filter { it.edge == com.reverie.paint.model.PanelEdge.BOTTOM }
                if (bottomPanels.isNotEmpty()) {
                    val margin = vm.floatingUiConfig.marginDp.dp
                    // 基础悬浮栏高度 36dp + 悬浮边距 + 多栏堆叠位移 (每栏 48dp) + 8dp 呼吸间隙
                    val stackOffset = ((bottomPanels.size - 1) * 48).dp
                    margin + 36.dp + stackOffset + 12.dp
                } else {
                    24.dp
                }
            } else {
                24.dp
            }
        }
        val legacyTimeline = !studioMode && vm.anim.enabled
        var animTimelineHeightPx by remember { mutableIntStateOf(0) }
        var animCollapsedPillHeightPx by remember { mutableIntStateOf(0) }
        val timelineAvoidanceDp = with(androidx.compose.ui.platform.LocalDensity.current) {
            when {
                !legacyTimeline || !chromeEntered -> 0.dp
                vm.anim.panelOpen -> animTimelineHeightPx.toDp() + 10.dp
                else -> animCollapsedPillHeightPx.toDp() + 8.dp
            }
        }
        val maxBottomAvoidance = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.45f).dp
        val targetBottomDockPadding = if (legacyTimeline && chromeEntered) {
            val anchorBase = if (vm.floatingUiConfig.enabled) {
                val hasBottomBar = listOf(
                    vm.floatingUiConfig.topBarPosition,
                    vm.floatingUiConfig.toolRailPosition,
                    vm.floatingUiConfig.sliderRailPosition,
                ).any { it.edge == com.reverie.paint.model.PanelEdge.BOTTOM }
                if (hasBottomBar) baseBottomDockPadding else vm.floatingUiConfig.marginDp.dp
            } else {
                0.dp
            }
            (anchorBase + timelineAvoidanceDp).coerceAtMost(maxBottomAvoidance)
        } else {
            baseBottomDockPadding
        }
        val bottomDockPadding by androidx.compose.animation.core.animateDpAsState(
            targetValue = targetBottomDockPadding,
            animationSpec = Motion.enterSpring(),
            label = "bottomDockPadding",
        )

        // ---- Dynamic top padding for top-docked tool panels & pills (avoid overlapping with floating panels docked at TOP + CENTER) ----
        val topDockPadding = remember(vm.floatingUiConfig) {
            if (vm.floatingUiConfig.enabled) {
                val topCenterPanels = listOf(
                    vm.floatingUiConfig.topBarPosition,
                    vm.floatingUiConfig.toolRailPosition,
                    vm.floatingUiConfig.sliderRailPosition,
                ).filter { it.edge == com.reverie.paint.model.PanelEdge.TOP && it.alignment == com.reverie.paint.model.PanelAlignment.CENTER }
                if (topCenterPanels.isNotEmpty()) {
                    val margin = vm.floatingUiConfig.marginDp.dp
                    val floatingScale = vm.floatingUiConfig.scale * 1.13f
                    // 悬浮栏缩放后实际高度约 36dp * floatingScale + 堆叠位移 (每栏 48dp * floatingScale) + 20dp 呼吸间隙
                    val panelHeight = 36.dp * floatingScale
                    val stackOffset = ((topCenterPanels.size - 1) * 48).dp * floatingScale
                    margin + panelHeight + stackOffset + 20.dp
                } else {
                    56.dp
                }
            } else {
                56.dp
            }
        }

        // ---- Filter Fullscreen HUD (Top Pill & Bottom Dock) ----
        if (filterController != null) {
            val filterHaze = if (vm.blurBackground) hazeState else null
            FilterTopPillHUD(
                controller = filterController,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 18.dp)
                    .zIndex(30f),
                hazeState = filterHaze,
                opacity = vm.popupPanelOpacity,
            )

            FilterBottomDock(
                controller = filterController,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomDockPadding)
                    .zIndex(30f),
                hazeState = filterHaze,
                opacity = vm.popupPanelOpacity,
            )
        }

        // ---- Plugin shader filter session panel (Phase 2) ----
        androidx.compose.animation.AnimatedVisibility(
            visible = vm.pluginFilterSession != null && chromeEntered,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomDockPadding)
                    .zIndex(31f),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            com.reverie.paint.ui.painting.plugin.PluginFilterPanel(vm = vm, hazeState = hazeState)
        }

        // ---- Plugin tool options panel (Tool.PLUGIN, 宏工具不落笔) ----
        androidx.compose.animation.AnimatedVisibility(
            visible = tool == Tool.PLUGIN && vm.activePluginTool() != null && chromeEntered,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomDockPadding)
                    .zIndex(31f),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            com.reverie.paint.ui.painting.plugin.PluginToolPanel(vm = vm, hazeState = hazeState)
        }

        // ---- Transform tool options panel ----
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && tool == Tool.TRANSFORM && tfState.active && chromeEntered,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomDockPadding),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            TransformPanel(
                vm = vm,
                tfState = tfState,
                hazeState = hazeState,
                onReset = {
                    vm.cancelTransformPreview(resetCopyOnly = false)
                    val b = vm.contentBounds()
                    if (b != null && b[2] > 0 && b[3] > 0) {
                        tfState.reset(
                            androidx.compose.ui.geometry.Rect(
                                b[0].toFloat(),
                                b[1].toFloat(),
                                (b[0] + b[2]).toFloat(),
                                (b[1] + b[3]).toFloat(),
                            ),
                        )
                    }
                    vm.startTransformPreview()
                },
                onCommit = commitTransform,
                onCancel = cancelTransform,
            )
        }

        if (filterController == null && chromeEntered && (tool == Tool.BRUSH || tool == Tool.ERASER) &&
            vm.currentLayerIsVector
        ) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = bottomDockPadding)) {
                com.reverie.paint.ui.painting.panels.VectorInkPanel(
                    vm, erasing = tool == Tool.ERASER || vm.isEraserMode, hazeState = hazeState,
                )
            }
        }

        // ---- Shape tools options panel ----
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && tool == Tool.SHAPES && chromeEntered,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomDockPadding),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            ShapeToolPanel(
                vm = vm,
                hazeState = hazeState,
            )
        }

        // ---- Typography / Text tool options panel ----
        val imeDensity = LocalDensity.current
        val imeBottomDp = with(imeDensity) { WindowInsets.ime.getBottom(this).toDp() }
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && tool == Tool.TEXT && vm.isTypographyEditing && chromeEntered,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = max(bottomDockPadding, imeBottomDp + 8.dp)),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            com.reverie.paint.ui.painting.panels.TypographyPanel(
                vm = vm,
                hazeState = hazeState,
            )
        }

        // ---- Canvas Adjust options panel (裁切与扩展 / 图像缩放) ----
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && vm.isCanvasAdjustActive && chromeEntered,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomDockPadding),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            CanvasAdjustPanel(
                vm = vm,
                hazeState = hazeState,
            )
        }

        // ---- Gradient / Fill / Liquify tool options ----
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && tool == Tool.GRADIENT && chromeEntered,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomDockPadding),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            GradientPanel(
                vm = vm,
                type = vm.gradientType,
                onType = { vm.updateGradientType(it) },
                repeat = vm.gradientRepeat,
                onRepeat = { vm.updateGradientRepeat(it) },
                reverse = vm.gradientReverse,
                onReverse = { vm.updateGradientReverse(it) },
                hazeState = hazeState,
            )
        }
        // Solo-mode floating panel (bottom center, same style as fill/gradient
        // tool panels): 常规 keeps the layer's own effects, 取消所有效果
        // switches to pure color (100% opacity + Normal + no inherit alpha).
        // Closing solo restores every layer's original state exactly.
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && vm.soloActive && chromeEntered,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomDockPadding),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.scaleIn(
                        Motion.enterSpring(),
                        initialScale = 0.95f,
                    ) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.scaleOut(
                        Motion.exitTween(180),
                        targetScale = 0.95f,
                    ) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            ToolFloatPanel(modifier = Modifier, vm = vm, hazeState = hazeState, slot = UiPanelSlot.SOLO_MODE_BAR) {
                androidx.compose.foundation.layout.Row(
                    horizontalArrangement =
                        androidx.compose.foundation.layout.Arrangement
                            .spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToolFloatChip(
                        label = stringResource(R.string.category_general),
                        selected = !vm.soloRawMode,
                        onClick = {
                            if (vm.soloRawMode) vm.toggleSoloRawMode()
                        },
                    )
                    ToolFloatChip(
                        label = stringResource(R.string.action_cancel_all_effects),
                        selected = vm.soloRawMode,
                        onClick = {
                            if (!vm.soloRawMode) vm.toggleSoloRawMode()
                        },
                    )
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && tool == Tool.FILL && chromeEntered,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomDockPadding),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            FillPanel(
                vm = vm,
                tolerance = vm.fillTolerance,
                onTolerance = { vm.updateFillTolerance(it) },
                sampleLayers = vm.fillSampleLayers,
                onSampleLayers = { vm.updateFillSampleLayers(it) },
                hazeState = hazeState,
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && tool == Tool.ENCLOSE_FILL && chromeEntered,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomDockPadding),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            EncloseFillPanel(
                vm = vm,
                closeGap = vm.encloseFillCloseGap,
                onCloseGap = { vm.updateEncloseFillCloseGap(it) },
                hazeState = hazeState,
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && tool == Tool.LIQUIFY && chromeEntered,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomDockPadding),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            LiquifyPanel(
                vm = vm,
                strength = vm.liquifyStrength,
                onStrength = { vm.updateLiquifyStrength(it) },
                hardness = vm.liquifyHardness,
                onHardness = { vm.updateLiquifyHardness(it) },
                mode = vm.liquifyMode,
                onMode = { vm.updateLiquifyMode(it) },
                brushSize = effectiveLiquifyBrushSize,
                // 上限跟画笔大小一致: 随画布自适应 (大画布可以给到 canvas/2)
                maxBrushSize = liquifyMaxSize,
                hazeState = hazeState,
                onBrushSize = { vm.updateLiquifyBrushSize(it, pinnedPreview = true) },
                onBrushSizeRelease = { vm.releaseCanvasCirclePreview() },
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && tool == Tool.MEASURE && chromeEntered,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomDockPadding),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            MeasurePanel(
                vm = vm,
                strokeWidth = vm.measureStrokeWidth,
                onStrokeWidth = { vm.measureStrokeWidth = it },
                onClear = {
                    vm.activeTouchView?.clearMeasure()
                },
                hazeState = hazeState,
            )
        }

        // ---- Panel (comic) tool options panel ----
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && tool == Tool.PANEL && chromeEntered,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomDockPadding),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it / 2 },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(180),
                        targetOffsetY = { it / 2 },
                    ),
        ) {
            PanelToolPanel(
                vm = vm,
                hazeState = hazeState,
            )
        }

        CanvasEditMenu(
            vm = vm,
            onDismiss = { canvasEditMenuOpen = false },
            onCustomize = {
                canvasEditMenuOpen = false
                canvasEditMenuCustomizeOpen = true
            },
            visible = canvasEditMenuOpen,
        )
        androidx.compose.animation.AnimatedVisibility(
            visible = canvasEditMenuCustomizeOpen,
            enter = fadeIn(Motion.enterSpring()),
            exit = fadeOut(Motion.exitTween(150)),
        ) {
            CanvasEditMenuCustomizeDialog(vm, onDismiss = { canvasEditMenuCustomizeOpen = false })
        }

        com.reverie.paint.ui.painting.layers.LayerHitPopup(
            vm = vm,
            hitIndices = vm.layerSelectHitIndices,
            anchor = vm.layerSelectAnchor,
            onDismiss = { vm.layerSelectPopupVisible = false },
            onSelectLayer = { index ->
                vm.selectLayer(index)
                vm.layerSelectPopupVisible = false
            },
            visible = vm.layerSelectPopupVisible && vm.layerSelectHitIndices.isNotEmpty(),
        )

        // ---- Floating selection panel (Krita tool-options style) ----
        // Context-sensitive: shown while a selection tool is active, sliding
        // in from the canvas edge; draggable so it never blocks the work
        androidx.compose.animation.AnimatedVisibility(
            visible = filterController == null && tool in selectionTools && chromeEntered,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .offset { IntOffset(selectionPanelOffsetX.roundToInt(), selectionPanelOffsetY.roundToInt()) }
                    .padding(bottom = bottomDockPadding),
            enter =
                androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                    androidx.compose.animation.slideInVertically(
                        Motion.enterSpring(),
                        initialOffsetY = { it },
                    ),
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(200)) +
                    androidx.compose.animation.slideOutVertically(
                        Motion.exitTween(200),
                        targetOffsetY = { it },
                    ),
        ) {
            SelectionFloatPanel(
                vm = vm,
                tool = tool,
                propsOpen = selectionPropsOpen,
                hazeState = hazeState,
                polyPoints = polyPoints,
                onPolyFinish = {
                    if (polyPoints.isNotEmpty()) {
                        val pts = polyPoints.map { it.x.toInt() to it.y.toInt() }
                        vm.selectPolygon(pts)
                        polyPoints = emptyList()
                    }
                },
                onPolyUndo = {
                    if (polyPoints.isNotEmpty()) {
                        polyPoints = polyPoints.dropLast(1)
                        vm.showActionToast(context.getString(R.string.toast_undo_vertex), R.drawable.ic_undo)
                    }
                },
                onPolyCancel = { polyPoints = emptyList() },
                onToggleProps = { selectionPropsOpen = !selectionPropsOpen },
                onDrag = { dx, dy ->
                    selectionPanelOffsetX += dx
                    selectionPanelOffsetY += dy
                },
            )
        }

        // ---- Undo History Scrub Bar (撤回条浮动滑杆: 显隐/空闲自动隐藏由组件自理) ----
        if (vm.undoBarEnabled) {
            UndoScrubBar(
                vm = vm,
                hazeState = hazeState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomDockPadding + 64.dp)
                    // 高于 ToolRail/TopBar (50f) 与时间轴 (20f), 低于选区浮窗 (65f) 与弹窗 (100f)
                    .zIndex(55f),
            )
        }

        // ---- Saved Selections Popup (选区历史悬浮面板) ----
        androidx.compose.animation.AnimatedVisibility(
            visible = vm.savedSelectionsPopupOpen,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset { IntOffset(selectionPanelOffsetX.roundToInt(), selectionPanelOffsetY.roundToInt()) }
                .padding(end = 24.dp, bottom = 80.dp)
                .zIndex(65f),
            enter = androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                androidx.compose.animation.slideInVertically(Motion.enterSpring()) { it / 3 },
            exit = androidx.compose.animation.fadeOut(Motion.exitTween(150)) +
                androidx.compose.animation.slideOutVertically(Motion.exitTween(150)) { it / 3 },
        ) {
            SavedSelectionsPopup(
                vm = vm,
                onDismiss = { vm.savedSelectionsPopupOpen = false },
            )
        }

        // ---- Global Active Selection Pill (when outside selection tools) ----
        androidx.compose.animation.AnimatedVisibility(
            visible = vm.hasSelection && tool !in selectionTools,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topDockPadding),
            enter = androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                androidx.compose.animation.slideInVertically(Motion.enterSpring()) { -it / 2 },
            exit = androidx.compose.animation.fadeOut(Motion.exitTween(150)) +
                androidx.compose.animation.slideOutVertically(Motion.exitTween(150)) { -it / 2 },
        ) {
            Box(
                modifier = Modifier
                    .reportUiSlot(vm, UiPanelSlot.ACTIVE_SELECTION_PILL)
                    .clip(CircleShape)
                    .background(Morandi.panelHi)
                    .glassBorder(CircleShape)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Morandi.accent)
                    )
                    Text(
                        stringResource(R.string.selection_active_hint),
                        color = Morandi.text,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Box(
                        modifier = Modifier
                            .clip(Theme.cornerShape(6.dp))
                            .background(Morandi.panel)
                            .clickable { vm.clearSelectionAction() }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            stringResource(R.string.selection_cancel),
                            color = Morandi.subText,
                            fontSize = 10.sp,
                        )
                    }
                }
            }
        }

        // ---- Floating Color Picker layer-source bar (PaintWorld style) ----
        PickerLayerSourceBar(
            tool = tool,
            vm = vm,
            hazeState = hazeState,
            chromeRevealed = chromeEntered,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomDockPadding),
        )
        // ---- 动画时间轴面板 (仅动画画布): 悬浮模式居中自适应避让，非悬浮模式紧贴左侧滑块工具条 ----
        val isTimelineFloating = vm.floatingUiConfig.enabled
        val animTimelineModifier = if (isTimelineFloating) {
            val baseMargin = vm.floatingUiConfig.marginDp.dp
            val scale = vm.floatingUiConfig.scale * 1.13f
            val railWidth = 36.dp * scale

            val hasLeftPanel = listOf(
                vm.floatingUiConfig.topBarPosition,
                vm.floatingUiConfig.toolRailPosition,
                vm.floatingUiConfig.sliderRailPosition,
            ).any { it.edge == com.reverie.paint.model.PanelEdge.LEFT }

            val hasRightPanel = listOf(
                vm.floatingUiConfig.topBarPosition,
                vm.floatingUiConfig.toolRailPosition,
                vm.floatingUiConfig.sliderRailPosition,
            ).any { it.edge == com.reverie.paint.model.PanelEdge.RIGHT }

            val bottomPanels = listOf(
                vm.floatingUiConfig.topBarPosition,
                vm.floatingUiConfig.toolRailPosition,
                vm.floatingUiConfig.sliderRailPosition,
            ).filter { it.edge == com.reverie.paint.model.PanelEdge.BOTTOM }

            val startPadding = if (hasLeftPanel) (baseMargin + railWidth + 8.dp) else baseMargin
            val endPadding = if (hasRightPanel) (baseMargin + railWidth + 8.dp) else baseMargin
            val bottomPadding = if (bottomPanels.isNotEmpty()) baseBottomDockPadding else baseMargin

            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = startPadding, end = endPadding, bottom = bottomPadding)
                .fillMaxWidth()
                .zIndex(20f)
        } else {
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 36.dp) // 避开左侧滑块工具条 (36dp 宽)
                .fillMaxWidth()
                .zIndex(20f)
        }

        if (vm.anim.enabled && vm.timelineVisible && vm.anim.motionEditor && !vm.anim.isPlaying && chromeEntered) {
            com.reverie.paint.ui.painting.animation.LayerMotionEditor(
                vm, zoomState, rotationState, panXState, panYState, fitScale,
                top = (topDockPadding - 8.dp).coerceAtLeast(16.dp),
                modifier = canvasBounds.zIndex(19f),
            )
        }
        AnimatedVisibility(
            visible = legacyTimeline && vm.anim.panelOpen && chromeEntered,
            enter = fadeIn(Motion.enterSpring()) + slideInVertically(Motion.enterSpring()) { it },
            exit = fadeOut(Motion.exitTween(200)) + slideOutVertically(Motion.exitTween(200)) { it },
            modifier = animTimelineModifier,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { animTimelineHeightPx = it.height },
            ) {
                AnimationTimelinePanel(vm = vm, hazeState = hazeState)
            }
        }

        // 时间轴被完全关闭时保留一个可见入口: 之前只能靠顶栏同一个小图标重新打开,
        // 关闭后底部什么都不剩, 很容易以为时间轴坏了
        AnimatedVisibility(
            visible = legacyTimeline && !vm.anim.panelOpen,
            enter = fadeIn(Motion.enterSpring()),
            exit = fadeOut(Motion.exitTween(150)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 14.dp)
                .zIndex(19f),
        ) {
            Box(
                modifier = Modifier
                    .onSizeChanged { animCollapsedPillHeightPx = it.height }
                    .clip(Theme.cornerShape(14.dp))
                    .background(Morandi.panel.copy(alpha = 0.92f))
                    .clickable { vm.anim.panelOpen = true }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.anim_expand_timeline),
                    color = Morandi.text,
                    fontSize = 12.sp,
                )
            }
        }
        com.reverie.paint.ui.painting.animation.TimelineDeleteDialog(vm)
        com.reverie.paint.ui.painting.animation.TimelineCycleDialog(vm)
        // ---- Action Toast (Undo/Redo, top-center, animated pill) ----
        androidx.compose.animation.AnimatedVisibility(
            visible = (vm.undoToastEnabled || (vm.actionToastIcon != R.drawable.ic_undo && vm.actionToastIcon != R.drawable.ic_redo)) && vm.actionToastMessage != null && chromeEntered,
            enter =
                androidx.compose.animation.fadeIn(
                    Motion.springSpec(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow),
                ) +
                    androidx.compose.animation.slideInVertically(
                        Motion.springSpec(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow),
                    ) {
                        -it
                    },
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(200)) +
                    androidx.compose.animation.slideOutVertically(Motion.exitTween(200)) { -it },
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topDockPadding)
                    .zIndex(25f),
        ) {
            val msg = vm.actionToastMessage ?: ""
            val iconRes = vm.actionToastIcon
            Box(
                modifier =
                    Modifier
                        .reportUiSlot(vm, UiPanelSlot.TOP_HUD_TOAST)
                        .clip(Theme.cornerShape(10.dp))
                        .background(Morandi.panelHi.copy(alpha = 0.94f))
                        .glassBorder(Theme.cornerShape(10.dp))
                        .animateContentSize(
                            animationSpec = Motion.springSpec(
                                dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                                stiffness = androidx.compose.animation.core.Spring.StiffnessHigh,
                            ),
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = Pair(msg, iconRes),
                    transitionSpec = {
                        if (initialState.second == targetState.second) {
                            androidx.compose.animation.EnterTransition.None.togetherWith(
                                androidx.compose.animation.ExitTransition.None
                            )
                        } else {
                            (fadeIn(Motion.enterSpring()) + scaleIn(initialScale = 0.92f, animationSpec = Motion.enterSpring()))
                                .togetherWith(
                                    fadeOut(Motion.exitTween(110)) + scaleOut(targetScale = 1.06f, animationSpec = Motion.exitTween(110))
                                )
                        }
                    },
                    label = "actionToastContent",
                ) { (currentMsg, currentIcon) ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (currentIcon != null) {
                            Icon(
                                painter = painterResource(currentIcon),
                                contentDescription = currentMsg,
                                tint = Morandi.text,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        Text(
                            currentMsg,
                            color = Morandi.text,
                            fontSize = 11.5.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        )
                    }
                }
            }
        }

        // ---- Transform indicator (top-center, animated pill) ----
        TransformIndicatorHud(
            vm = vm,
            indicatorState = indicatorState,
            isFilterAdjustActive = vm.isFilterAdjustActive,
            hasActionToast = vm.actionToastMessage != null,
            suppressed = !chromeEntered || !vm.transformToastEnabled,
            zoomState = zoomState,
            rotationState = rotationState,
            fitScale = fitScale,
            isViewTransformLocked = vm.isViewTransformLocked,
            onToggleLock = {
                vm.toggleViewTransformLocked()
                flashIndicator()
            },
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = (topDockPadding - 8.dp).coerceAtLeast(16.dp))
                    .zIndex(20f),
        )

        // ---- Canvas Circle Preview (Brush Size / Opacity / Liquify Size) ----
        com.reverie.paint.ui.painting.canvas.CanvasCirclePreviewOverlay(
            vm = vm,
            canvasScale = { (zoomState.floatValue * fitScale).coerceAtLeast(0.001f) },
            suppressed = !chromeEntered || hideStudioCanvas,
            modifier = Modifier.align(Alignment.Center)
                .offset {
                    studio?.let {
                        IntOffset(
                            it.canvasOrigin.x + canvasW / 2 - studioHost.size.width / 2,
                            it.canvasOrigin.y + canvasH / 2 - studioHost.size.height / 2,
                        )
                    } ?: IntOffset.Zero
                }
                .zIndex(24f),
        )

        // ---- Live Tolerance HUD (tap-and-drag tolerance adjustment for Fill / Magic Wand / Similar) ----
        androidx.compose.animation.AnimatedVisibility(
            visible = vm.liveToleranceHudVisible && chromeEntered,
            enter =
                androidx.compose.animation.fadeIn(
                    Motion.springSpec(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow),
                ) +
                    androidx.compose.animation.slideInVertically(
                        Motion.springSpec(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow),
                    ) { -it },
            exit =
                androidx.compose.animation.fadeOut(Motion.exitTween(160)) +
                    androidx.compose.animation.slideOutVertically(Motion.exitTween(160)) { -it },
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topDockPadding)
                    .zIndex(26f),
        ) {
            val isFillHud = vm.liveToleranceTool == Tool.FILL
            val hudIcon = if (isFillHud) R.drawable.ic_fill else R.drawable.ic_magicwand
            val hudLabel = stringResource(if (isFillHud) R.string.fill_tolerance else R.string.selection_tolerance)
            val fraction = (vm.liveToleranceValue.coerceIn(1, 100) / 100f)
            Row(
                modifier =
                    Modifier
                        .clip(Theme.cornerShape(10.dp))
                        .background(Morandi.panelHi.copy(alpha = 0.94f))
                        .glassBorder(Theme.cornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(hudIcon),
                    contentDescription = hudLabel,
                    tint = Morandi.text,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = hudLabel,
                    color = Morandi.text,
                    fontSize = 11.5.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                )
                Box(
                    modifier =
                        Modifier
                            .width(120.dp)
                            .height(5.dp)
                            .clip(Theme.cornerShape(2.5.dp))
                            .background(Morandi.text.copy(alpha = 0.14f)),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fraction)
                                .clip(Theme.cornerShape(2.5.dp))
                                .background(Morandi.accent),
                    )
                }
                Text(
                    text = "${vm.liveToleranceValue}%",
                    color = Morandi.accent,
                    fontSize = 12.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    modifier = Modifier.width(36.dp),
                )
            }
        }

        // ---- Shift & Trace 对位悬浮胶囊 (透光台临时偏移动画对齐) ----
        ShiftTraceCapsule(
            vm = vm,
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topDockPadding)
                    .zIndex(23f),
        )

        // ---- 茶绘非阻塞顶栏浮条 (审批横幅/快照进度/断线重连/快捷聊天) ----
        com.reverie.paint.ui.painting.collab.CollabCanvasHud(
            vm = vm,
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topDockPadding)
                    .zIndex(24f),
        )

        // ---- USB 数位板未授权轻提示横幅 (仅检测到未知授权 USB 数位板时出现, 可一键授权或忽略) ----
        TabletUsbPermissionBanner(
            vm = vm,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topDockPadding)
                .zIndex(25f),
        )

        // ---- Popup panels (topmost, must stay above timeline panel zIndex 20f) ----
        AnimatedVisibility(
            visible = brushPanelOpen && !studioMode,
            enter = fadeIn(Motion.enterSpring()) + slideInHorizontally(Motion.enterSpring()) { if (vm.leftHandMode) 40 else -40 },
            exit = fadeOut(Motion.exitTween(200)) + slideOutHorizontally(Motion.exitTween(200)) { if (vm.leftHandMode) 40 else -40 },
            modifier = Modifier.fillMaxSize().zIndex(100f),
        ) {
            BrushPanel(
                vm = vm,
                onClose = {
                    brushPanelOpen = false
                    vm.isBrushPanelPinned = false
                    vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                },
                opacity = vm.popupPanelOpacity,
                hazeState = hazeState,
            )
        }

        AnimatedVisibility(
            visible = layerPanelOpen,
            enter = fadeIn(Motion.enterSpring()) + slideInHorizontally(Motion.enterSpring()) { if (vm.leftHandMode) -40 else 40 },
            exit = fadeOut(Motion.exitTween(200)) + slideOutHorizontally(Motion.exitTween(200)) { if (vm.leftHandMode) -40 else 40 },
            modifier = Modifier.fillMaxSize().zIndex(100f),
        ) {
            LayerPanel(
                vm = vm,
                onClose = {
                    layerRoute = LayerPanelRoute.Closed
                    vm.isLayerPanelPinned = false
                    vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                },
                opacity = vm.popupPanelOpacity,
                hazeState = hazeState,
                initialTargetFilters = filters?.indices,
                initialDetailLayerId = detailId,
                onInitialDetailConsumed = { if (detailId != null) layerRoute = layerRoute.consumeDetail(detailId) },
                onCanvasPassThroughChanged = { layerPanelPassThrough = it },
                initialFilterCategoryId = filters?.category,
                listState = layerListState,
                onStartFilterSession = { session ->
                    layerRoute = LayerPanelRoute.Closed
                    vm.isLayerPanelPinned = false
                    vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                    activeFilterSession = session
                },
            )
        }
        AnimatedVisibility(
            visible = settingsPanelOpen,
            enter = fadeIn(Motion.enterSpring()) + slideInHorizontally(Motion.enterSpring()) { if (vm.leftHandMode) -40 else 40 },
            exit = fadeOut(Motion.exitTween(200)) + slideOutHorizontally(Motion.exitTween(200)) { if (vm.leftHandMode) -40 else 40 },
            modifier = Modifier.fillMaxSize().zIndex(100f),
        ) {
            SettingsPanel(
                vm = vm,
                onClose = { settingsPanelOpen = false },
                opacity = vm.popupPanelOpacity,
                hazeState = hazeState,
                onOpenFilters = { targetIndices ->
                    settingsPanelOpen = false
                    layerRoute = LayerPanelRoute.Filters(targetIndices)
                    if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                        vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                    }
                },
            )
        }

        AnimatedVisibility(
            visible = colorPanelOpen && !studioMode,
            enter = fadeIn(Motion.enterSpring()) + slideInHorizontally(Motion.enterSpring()) { if (vm.leftHandMode) 40 else -40 },
            exit = fadeOut(Motion.exitTween(200)) + slideOutHorizontally(Motion.exitTween(200)) { if (vm.leftHandMode) 40 else -40 },
            modifier = Modifier.fillMaxSize().zIndex(100f),
        ) {
            ColorPanel(
                vm = vm,
                onClose = {
                    colorPanelOpen = false
                    vm.isColorPanelPinned = false
                    vm.colorPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                },
                opacity = vm.popupPanelOpacity,
                hazeState = hazeState,
                onColorDropStart = { pos ->
                    colorDropHex = vm.brushColor
                    colorDropPos = pos
                    isColorDropping = true
                },
                onColorDropMove = { pos ->
                    colorDropPos = pos
                },
                onColorDropEnd = { pos ->
                    handleColorDrop(pos)
                },
                onColorDropCancel = {
                    isColorDropping = false
                },
            )
        }
        AnimatedVisibility(
            visible = moreToolsOpen,
            enter =
                fadeIn(Motion.enterSpring()) +
                    slideInHorizontally(Motion.enterSpring()) { if (vm.leftHandMode) 40 else -40 },
            exit = fadeOut(Motion.exitTween(180)) + slideOutHorizontally(Motion.exitTween(180)) { if (vm.leftHandMode) 40 else -40 },
            modifier = Modifier.fillMaxSize().zIndex(100f),
        ) {
            AllToolsPanel(
                vm = vm,
                tool = tool,
                onOpenFilters = { targetIndices ->
                    moreToolsOpen = false
                    layerRoute = LayerPanelRoute.Filters(targetIndices)
                    if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                        vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                    }
                },
                onTool = {
                    when (it) {
                        Tool.MIXING_PALETTE -> {
                            vm.mixingPaletteOpen = !vm.mixingPaletteOpen
                            moreToolsOpen = false
                        }
                        Tool.REFERENCE -> {
                            vm.referenceWindowOpen = !vm.referenceWindowOpen
                            vm.persistReferenceState()
                            moreToolsOpen = false
                        }
                        Tool.SHORTCUT -> {
                            vm.quickActionWindowOpen = !vm.quickActionWindowOpen
                            vm.persistQuickActionsState()
                            moreToolsOpen = false
                        }
                        Tool.QUICK_BRUSH -> {
                            vm.quickBrushWindowOpen = !vm.quickBrushWindowOpen
                            vm.persistQuickBrushState()
                            moreToolsOpen = false
                        }
                        Tool.QUICK_COLOR -> {
                            vm.quickColorWindowOpen = !vm.quickColorWindowOpen
                            vm.persistQuickColorState()
                            moreToolsOpen = false
                        }
                        Tool.QUICK_OKLCH -> {
                            vm.quickOklchWindowOpen = !vm.quickOklchWindowOpen
                            vm.persistQuickOklchState()
                            moreToolsOpen = false
                        }
                        Tool.QUICK_LAYER -> {
                            vm.quickLayerWindowOpen = !vm.quickLayerWindowOpen
                            vm.persistQuickLayerState()
                            moreToolsOpen = false
                        }
                        Tool.DRAWING_GUIDE, Tool.SYMMETRY, Tool.PERSPECTIVE -> {
                            drawingGuidePanelOpen = !drawingGuidePanelOpen
                            moreToolsOpen = false
                        }
                        else -> {
                            vm.applyTool(it.id)
                            if (it in selectionTools && vm.currentToolId == it.id) {
                                selectionPanelOpen = true
                            }
                            moreToolsOpen = false
                        }
                    }
                },
                onOpenBrush = {
                    brushPanelOpen = true
                    if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                        vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                    }
                    moreToolsOpen = false
                },
                onClose = { moreToolsOpen = false },
                opacity = vm.popupPanelOpacity,
                hazeState = hazeState,
            )
        }

        PaintingQuickWindows(
            vm = vm,
            studio = studioMode,
            hazeState = hazeState,
            chromeRevealed = chromeEntered,
            onOpenFullLayerPanel = { layerRoute = LayerPanelRoute.Layers },
            onOpenLayerDetails = { layerId ->
                layerRoute = LayerPanelRoute.Detail(layerId)
                if (!(vm.panelPinningEnabled && vm.isLayerPanelPinned)) {
                    vm.layerPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                }
                if (!(vm.panelPinningEnabled && vm.isBrushPanelPinned)) {
                    brushPanelOpen = false
                    vm.brushPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                }
                if (!vm.isColorPanelPinned) colorPanelOpen = false
                settingsPanelOpen = false
                moreToolsOpen = false
            },
        )

        // Brush Studio full-screen dedicated page
        androidx.compose.animation.AnimatedVisibility(
            visible = vm.brushStudioOpen,
            enter =
                fadeIn(Motion.enterSpring()) +
                    slideInHorizontally(Motion.enterSpring()) { it / 4 },
            exit =
                fadeOut(Motion.exitTween(180)) +
                    slideOutHorizontally(Motion.exitTween(220)) { it / 4 },
            modifier = Modifier.zIndex(600f),
        ) {
            BrushStudioPage(
                vm = vm,
                presetIndex = vm.brushPresetIndex,
                onBack = { vm.brushStudioOpen = false },
                hazeState = hazeState,
            )
        }

        // More Settings full-screen overlay (stays inside painting page, back returns to canvas)
        androidx.compose.animation.AnimatedVisibility(
            visible = vm.moreSettingsOpen,
            enter =
                fadeIn(Motion.enterSpring()) +
                    slideInHorizontally(Motion.enterSpring()) { it / 5 },
            exit =
                fadeOut(Motion.exitTween(180)) +
                    slideOutHorizontally(Motion.exitTween(240)) { it / 4 },
            modifier = Modifier.zIndex(500f),
        ) {
            val colors = Theme.current
            val homeBgFile = remember(vm.homeCustomBgVersion) { vm.getHomeCustomBgFile() }
            val homeBgBitmap = remember(vm.homeCustomBgVersion, vm.homeCustomBgEnabled, homeBgFile?.lastModified()) {
                if (vm.homeCustomBgEnabled) {
                    homeBgFile?.let { runCatching { BitmapFactory.decodeFile(it.absolutePath)?.asImageBitmap() }.getOrNull() }
                } else null
            }
            val showShader = homeBgBitmap == null && vm.homeShaderEnabled
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(colors.bg),
            ) {
                if (showShader) {
                    com.reverie.paint.ui.home.HomeShaderBackdrop(vm, inSettings = true)
                }
                if (homeBgBitmap != null && vm.homeCustomBgEnabled) {
                    val scale = if (vm.homeCustomBgScaleMode == "FIT") ContentScale.Fit else ContentScale.Crop
                    val blurModifier = if (vm.homeCustomBgBlurDp > 0f) Modifier.blur(vm.homeCustomBgBlurDp.dp) else Modifier
                    Image(
                        bitmap = homeBgBitmap,
                        contentDescription = null,
                        contentScale = scale,
                        alpha = vm.homeCustomBgOpacity,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(blurModifier),
                    )
                    if (vm.homeCustomBgMaskAlpha > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = vm.homeCustomBgMaskAlpha)),
                        )
                    }
                }
                Column(modifier = Modifier.fillMaxSize()) {
                    // Top bar with back button (no bottom navigation bar here)
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PaintingIconButton(
                            R.drawable.ic_arrow_left,
                            stringResource(R.string.nav_back_to_canvas),
                            { vm.closeMoreSettings() },
                            tint = colors.text,
                        )
                        Text(
                            stringResource(R.string.settings_more_title),
                            color = colors.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        com.reverie.paint.ui.home.SettingsPageContent(
                            vm = vm,
                            onExit = { vm.closeMoreSettings() },
                        )
                    }
                }
            }
        }



        // Drawing Guides & Assist panel
        val (guideAlign, guidePaddingModifier) = if (vm.floatingUiConfig.enabled) {
            val hostPos = vm.floatingUiConfig.toolRailPosition
            val mDp = vm.floatingUiConfig.popupInwardMarginDp(hostPos).dp
            when (hostPos.edge) {
                com.reverie.paint.model.PanelEdge.LEFT -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart to Modifier.padding(start = mDp, top = 24.dp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterStart to Modifier.padding(start = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomStart to Modifier.padding(start = mDp, bottom = 24.dp)
                    }
                }
                com.reverie.paint.model.PanelEdge.RIGHT -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopEnd to Modifier.padding(end = mDp, top = 24.dp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterEnd to Modifier.padding(end = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd to Modifier.padding(end = mDp, bottom = 24.dp)
                    }
                }
                com.reverie.paint.model.PanelEdge.TOP -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart to Modifier.padding(start = 24.dp, top = mDp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.TopCenter to Modifier.padding(top = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.TopEnd to Modifier.padding(end = 24.dp, top = mDp)
                    }
                }
                com.reverie.paint.model.PanelEdge.BOTTOM -> {
                    when (hostPos.alignment) {
                        com.reverie.paint.model.PanelAlignment.START -> Alignment.BottomStart to Modifier.padding(start = 24.dp, bottom = mDp)
                        com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.BottomCenter to Modifier.padding(bottom = mDp)
                        com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd to Modifier.padding(end = 24.dp, bottom = mDp)
                    }
                }
            }
        } else {
            (if (vm.leftHandMode) Alignment.TopStart else Alignment.TopEnd) to Modifier.padding(
                top = 56.dp,
                start = if (vm.leftHandMode) 12.dp else 0.dp,
                end = if (vm.leftHandMode) 0.dp else 12.dp,
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = drawingGuidePanelOpen,
            enter = androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                androidx.compose.animation.scaleIn(Motion.enterSpring(), initialScale = 0.92f),
            exit = androidx.compose.animation.fadeOut(Motion.exitTween(150)) +
                androidx.compose.animation.scaleOut(Motion.exitTween(150), targetScale = 0.92f),
            modifier = Modifier
                .align(guideAlign)
                .then(guidePaddingModifier),
        ) {
            DrawingGuidePanel(
                vm = vm,
                onDismiss = { drawingGuidePanelOpen = false },
                hazeState = hazeState,
            )
        }

        // Blocking Loading & Saving Modal Overlay (prevents any clicks/interactions)
        // 换文档期间 (vm.awaitingFirstFrameAfterLoad) 遮罩必须盖到新文档第一帧上屏: 那段时间
        // 画布上一个文档像素都没有, 提前撤遮罩就是一片空白; 底色也换成不透明的画布底色
        // (半透明黑下面透出来的, 只会是"换文档前的残影")。
        // 画廊扭曲波转场托管蓄力或退出截屏时由顶层舞台接管加载反馈, 立即撤除本弹窗防止残影。
        if (!vm.suppressPaintingLoadingOverlay) {
            androidx.compose.animation.AnimatedVisibility(
                visible = vm.isBlockingLoading || vm.awaitingFirstFrameAfterLoad,
                enter =
                    androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                        androidx.compose.animation.scaleIn(
                            Motion.enterSpring(),
                            initialScale = 0.94f,
                        ),
                exit =
                    androidx.compose.animation.fadeOut(Motion.exitTween(150)) +
                        androidx.compose.animation.scaleOut(
                            Motion.exitTween(150),
                            targetScale = 0.94f,
                        ),
                modifier = Modifier.zIndex(999f),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(
                                if (vm.awaitingFirstFrameAfterLoad) {
                                    Morandi.canvasBg
                                } else {
                                    androidx.compose.ui.graphics.Color.Black
                                        .copy(alpha = 0.45f)
                                },
                            ).clickable(
                                interactionSource =
                                    remember {
                                        androidx.compose.foundation.interaction
                                            .MutableInteractionSource()
                                    },
                                indication = null,
                                onClick = {},
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .clip(Theme.cornerShape(18.dp))
                                .background(Morandi.panelHi)
                                .glassBorder(Theme.cornerShape(18.dp))
                                .padding(horizontal = 28.dp, vertical = 22.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            androidx.compose.material3.CircularProgressIndicator(
                                color = Morandi.accent,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(36.dp),
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = vm.blockingLoadingMessage.ifBlank { stringResource(R.string.loading_please_wait) },
                                color = Morandi.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        // ---- Floating Color Droplet Overlay (ColorDrop) ----
        if (isColorDropping) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(1000f)
            ) {
                val dropColor = parseColor(colorDropHex)
                val density = LocalDensity.current
                val xDp = with(density) { colorDropPos.x.toDp() }
                val yDp = with(density) { colorDropPos.y.toDp() }

                Box(
                    modifier = Modifier
                        .offset(x = xDp - 20.dp, y = yDp - 20.dp)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(dropColor)
                        .border(2.5.dp, Color.White, CircleShape)
                ) {
                    // Inner contrast ring for light / white colors
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .align(Alignment.Center)
                            .border(1.dp, Color.Black.copy(alpha = 0.25f), CircleShape)
                    )
                    // Center crosshair / precision dot
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .align(Alignment.Center)
                            .clip(CircleShape)
                            .background(if (dropColor.luminance() > 0.5f) Color.Black.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.8f))
                    )
                }
            }
        }

        // ---- Floating Layer Drag Overlay (Global Root Window) ----
        LayerDragOverlay(vm = vm)
        androidx.compose.animation.AnimatedVisibility(
            visible = vm.isQuickShapeEditing,
            enter = fadeIn(Motion.enterSpring()),
            exit = fadeOut(Motion.exitTween(150)),
            modifier = canvasBounds.zIndex(2000f),
        ) {
            com.reverie.paint.ui.painting.canvas.QuickShapeEditor(
                vm, zoomState, rotationState, panXState, panYState, fitScale,
                onViewTransform = { z, r, px, py -> canvasTouchView?.applyViewTransform(z, r, px, py) },
                topPadding = (topDockPadding - 8.dp).coerceAtLeast(16.dp),
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 新手功能与工作区自定义聚光灯引导
        androidx.compose.animation.AnimatedVisibility(
            visible = vm.onboardingActive && onboardingReady,
            enter = fadeIn(Motion.enterSpring()),
            exit = fadeOut(Motion.exitTween(180)),
            modifier = Modifier.fillMaxSize().zIndex(750f),
        ) {
            OnboardingSpotlight(
                vm = vm,
                onSetLayerPanelOpen = {
                    layerRoute = if (it) LayerPanelRoute.Layers else LayerPanelRoute.Closed
                },
                onSetMoreToolsOpen = { moreToolsOpen = it },
            )
        }
    }
}
}

@Stable
private class TransformIndicatorState {
    var visible by mutableStateOf(false)
    var tick by mutableIntStateOf(0)
    private val gate = LongArray(1)

    fun flash() {
        visible = true
        tick++
    }

    fun onPinch() {
        if (!visible) {
            visible = true
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (now - gate[0] >= 120) {
            gate[0] = now
            tick++
        }
    }
}

@Composable
private fun TransformIndicatorHud(
    vm: PaintViewModel,
    indicatorState: TransformIndicatorState,
    isFilterAdjustActive: Boolean,
    hasActionToast: Boolean,
    zoomState: State<Float>,
    rotationState: State<Float>,
    fitScale: Float,
    isViewTransformLocked: Boolean,
    onToggleLock: () -> Unit,
    modifier: Modifier = Modifier,
    suppressed: Boolean = false,
) {
    // 变换指示器最后一次触发 1.2s 后自动隐藏; toast 显示或进工程转场期间不保持可见
    LaunchedEffect(indicatorState.tick) {
        if (indicatorState.tick > 0) {
            kotlinx.coroutines.delay(1200)
            indicatorState.visible = false
        }
    }

    LaunchedEffect(hasActionToast, suppressed) {
        if (hasActionToast || suppressed) {
            indicatorState.visible = false
        }
    }

    AnimatedVisibility(
        visible = indicatorState.visible && !isFilterAdjustActive && !hasActionToast && !suppressed,
        enter =
            fadeIn(
                Motion.springSpec(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow),
            ) +
                slideInVertically(
                    Motion.springSpec(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow),
                ) {
                    -it
                },
        exit =
            fadeOut(Motion.exitTween(250)) +
                slideOutVertically(Motion.exitTween(250)) { -it },
        modifier = modifier,
    ) {
        val percent = zoomState.value * fitScale * 100
        val zoomPct = if (vm.isInfiniteCanvas) percent.roundToInt() else percent.toInt()
        val rotation = rotationState.value
        val rotDeg = ((rotation % 360 + 360) % 360).toInt()
        // 当前角度是否已磁性吸附在 90° 倍数附近 (0/90/180/270/360): 用强调色轻微提示
        val rotSnapped =
            kotlin.math.abs(RotationSnap.shortestDelta(RotationSnap.nearestMultiple(rotation), rotation)) < 0.35f
        Box(
            modifier =
                Modifier
                    .reportUiSlot(vm, UiPanelSlot.TOP_HUD_TOAST)
                    .clip(Theme.cornerShape(8.dp))
                    .background(Morandi.panelHi.copy(alpha = 0.94f))
                    .glassBorder(Theme.cornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.canvas_zoom_format, zoomPct),
                    color = Morandi.text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                Box(
                    Modifier
                        .size(2.5.dp)
                        .background(Morandi.hairline, CircleShape),
                )
                Text(
                    stringResource(R.string.canvas_rotation_format, rotDeg),
                    color = if (rotSnapped) Morandi.accent else Morandi.text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                Box(
                    Modifier
                        .size(2.5.dp)
                        .background(Morandi.hairline, CircleShape),
                )
                // 度数是自由角，标识才是会保存的二值方向（任意角显示就近方向）。
                Text(
                    stringResource(
                        if (CanvasOrientation.fromAngleDegrees(rotation) == CanvasOrientation.PORTRAIT) {
                            R.string.canvas_orientation_portrait
                        } else {
                            R.string.canvas_orientation_landscape
                        },
                    ),
                    color = Morandi.subText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                Box(
                    Modifier
                        .size(2.5.dp)
                        .background(Morandi.hairline, CircleShape),
                )
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(Theme.cornerShape(4.dp))
                        .background(if (isViewTransformLocked) Morandi.accent.copy(alpha = 0.2f) else Color.Transparent)
                        .clickable(onClick = onToggleLock),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(
                            if (isViewTransformLocked) R.drawable.ic_lock else R.drawable.ic_lock_open
                        ),
                        contentDescription = stringResource(
                            if (isViewTransformLocked) R.string.canvas_view_unlock else R.string.canvas_view_lock
                        ),
                        tint = if (isViewTransformLocked) Morandi.accent else Morandi.subText,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TabletUsbPermissionBanner(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mgr = remember { vm.getOrCreateTabletManager(context) }
    val snap = remember(
        vm.tabletStatusRevision,
        vm.tabletUsbStreaming,
        vm.tabletAdapterEnabled,
        vm.tabletDriverMode,
    ) {
        mgr.refreshSnapshot()
    }
    val usbDev = snap.usbDevice
    val deviceKey = remember(usbDev, snap.vendorId, snap.productId) {
        usbDev?.deviceName ?: "${snap.vendorId}:${snap.productId}"
    }
    val usbNeeded = vm.tabletDriverMode == "USB_DIRECT" ||
        (vm.tabletDriverMode == "AUTO" && !snap.isMotionEventSource)
    val showBanner = vm.tabletAdapterEnabled &&
        !vm.tabletUsbStreaming &&
        usbNeeded &&
        usbDev != null &&
        !snap.hasUsbPermission &&
        vm.tabletBannerDismissedDeviceKey != deviceKey

    AnimatedVisibility(
        visible = showBanner,
        enter = fadeIn(Motion.enterSpring()) + slideInVertically(Motion.enterSpring()) { -it / 2 },
        exit = fadeOut(Motion.exitTween(180)) + slideOutVertically(Motion.exitTween(180)) { -it / 2 },
        modifier = modifier,
    ) {
        val shape = Theme.cornerShape(12.dp)
        Row(
            modifier = Modifier
                .clip(shape)
                .background(Morandi.panelHi.copy(alpha = 0.95f))
                .glassBorder(shape)
                .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(Morandi.accent, CircleShape),
            )
            Text(
                text = stringResource(R.string.tablet_usb_banner_msg, snap.displayName ?: ""),
                color = Morandi.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            RevoTextButton(onClick = { mgr.requestUsbPermission() }, contentColor = Morandi.accent) {
                Text(stringResource(R.string.tablet_usb_banner_grant), fontSize = 12.sp)
            }
            RevoTextButton(onClick = { vm.dismissTabletUsbBanner(deviceKey) }, contentColor = Morandi.subText) {
                Text(stringResource(R.string.tablet_usb_banner_dismiss), fontSize = 12.sp)
            }
        }
    }
}
