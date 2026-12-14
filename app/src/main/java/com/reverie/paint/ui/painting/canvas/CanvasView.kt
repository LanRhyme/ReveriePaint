/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.*
import com.reverie.paint.core.stylus.FrontBufferProbe
import com.reverie.paint.model.Tool
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.parseColor
import com.reverie.paint.ui.theme.systemDefaultPointerIcon
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Full workspace canvas with one shared forward and inverse transform
 *
 * The pointer handler deliberately does not key on zoom/pan/rotation. Those
 * states change on every gesture event; keying on them cancels pointerInput
 * during the gesture and was the reason pinch/rotate stopped after one frame
 */
@Composable
fun CanvasView(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    // Gesture-driven transform states arrive as State objects and are read
    // inside draw lambdas / the AndroidView update block only, so pinch
    // writes never recompose this composable (draw-phase invalidation).
    zoom: androidx.compose.runtime.State<Float>,
    rotation: androidx.compose.runtime.State<Float>,
    panX: androidx.compose.runtime.State<Float>,
    panY: androidx.compose.runtime.State<Float>,
    /** 视图翻转 (仅镜像显示, 不改动任何图层像素) */
    flipX: Boolean = false,
    flipY: Boolean = false,
    fitScale: Float,
    onFitScale: (Float) -> Unit,
    onTransform: (zoom: Float, rotation: Float, panX: Float, panY: Float) -> Unit,
    onTextRequested: (x: Float, y: Float) -> Unit = { _, _ -> },
    tool: Tool,
    tfState: TransformState,
    polyPoints: List<Offset> = emptyList(),
    onPolyPoint: (Offset) -> Unit = {},
    onPolyPopPoint: () -> Unit = {},
    cropRect: androidx.compose.ui.geometry.Rect? = null,
    onCropRect: (androidx.compose.ui.geometry.Rect?) -> Unit = {},
    fillTolerance: Int = 24,
    gradientType: Int = 0,
    liquifyStrength: Float = 0.9f,
    liquifyHardness: Float = 0.5f,
    liquifyMode: Int = 0,
    liquifyBrushSize: Float = 60f,

    /** PaintingPage mirrors its overlay-panel booleans here so the touch view
     *  can restore the system pointer icon over full-screen panels. */
    overlayPanelsOpen: Boolean = false,
    drawingGuidePanelOpen: Boolean = false,
    filterSessionActive: Boolean = false,
    onFilterSlideDelta: ((Float) -> Unit)? = null,
    onFilterHoldingCompare: ((Boolean) -> Unit)? = null,
    /** 双指旋转进入 90° 倍数吸附区时回调 (视觉反馈: 高亮角度 HUD) */
    onRotationSnap: ((Float) -> Unit)? = null,

    /** 供上层拿到 CanvasTouchView 句柄 (速创形状编辑器需要回写画布变换) */
    onTouchViewReady: (CanvasTouchView) -> Unit = {},
) {
    var viewW by remember { mutableStateOf(1) }
    var viewH by remember { mutableStateOf(1) }
    val viewportReported by remember { mutableStateOf(false) }

    // Live selection preview path (updated while dragging a selection tool)
    val liveSelectionPath = remember { mutableStateOf<androidx.compose.ui.graphics.Path?>(null) }
    val liveShapeStart = remember { mutableStateOf<Offset?>(null) }
    val liveShapeEnd = remember { mutableStateOf<Offset?>(null) }

    // Instant feedback ring at a magic-wand / similar-color tap: the
    // selection computation runs on the render thread (~20-60ms), so a small
    // flash at the tap point tells the user the tap registered immediately
    val wandFlash = remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(wandFlash.value) {
        if (wandFlash.value != null) {
            kotlinx.coroutines.delay(450)
            wandFlash.value = null
        }
    }
    // Measure tool: start/end points (document coords), live distance shown
    val measureStart = remember { mutableStateOf<Offset?>(null) }
    val measureEnd = remember { mutableStateOf<Offset?>(null) }

    val pickerActive = remember { mutableStateOf(false) }
    val pickerScreenPos = remember { mutableStateOf(Offset.Zero) }
    val pickerInitialColor = remember { mutableStateOf(Color.White) }
    val pickerCurrentColor = remember { mutableStateOf(Color.White) }

    // 分格工具手势 ↔ 覆盖层共享预览状态 (触摸层写, 覆盖层与长按菜单读)
    val panelInteraction = remember { PanelInteractionState() }

    // ---- Transform tool state (document coords, lifted for the panel) ----
    // Transformed corner points of the rubber band: 0-3 corners (TL,TR,BR,BL),
    // 4-7 edge midpoints
    fun tfTransform(p: Offset): Offset {
        val c = tfState.bounds.center
        val dx = p.x - c.x
        val dy = p.y - c.y
        val sx = dx * tfState.scaleX
        val sy = dy * tfState.scaleY
        val rad = Math.toRadians(tfState.rotation.toDouble())
        val cos = kotlin.math.cos(rad).toFloat()
        val sin = kotlin.math.sin(rad).toFloat()
        val rx = sx * cos - sy * sin
        val ry = sx * sin + sy * cos
        return Offset(rx + c.x + tfState.tx, ry + c.y + tfState.ty)
    }

    fun tfHandles(): List<Offset> {
        if (tfState.mode == TransformMode.PERSPECTIVE) {
            return tfState.quadCorners
        }
        if (tfState.mode == TransformMode.DISTORT) {
            return tfState.meshPoints
        }
        if (tfState.mode == TransformMode.PUPPET) {
            return tfState.puppetPins.map { Offset(it.curX, it.curY) }
        }
        val r = tfState.bounds
        val corners = listOf(r.topLeft, r.topRight, r.bottomRight, r.bottomLeft)
        val mids =
            listOf(
                Offset((r.left + r.right) / 2f, r.top),
                Offset(r.right, (r.top + r.bottom) / 2f),
                Offset((r.left + r.right) / 2f, r.bottom),
                Offset(r.left, (r.top + r.bottom) / 2f),
            )
        return corners.map { tfTransform(it) } + mids.map { tfTransform(it) }
    }

    // Clear the preview once the committed overlay is ready (no blink), and
    // whenever the active tool is no longer a selection tool
    LaunchedEffect(tool, vm.selectionOverlayBitmap) {
        val selTools =
            setOf(
                Tool.SELECT_RECT,
                Tool.SELECT_ELLIPSE,
                Tool.SELECT_POLYGON,
                Tool.LASSO,
                Tool.MAGICWAND,
                Tool.SELECT_SIMILAR,
                Tool.ENCLOSE_FILL,
            )
        if (tool !in selTools || vm.selectionOverlayBitmap != null) {
            liveSelectionPath.value = null
        }
    }

    LaunchedEffect(vm.docWidth, vm.docHeight, viewW, viewH) {
        val dw = vm.docWidth
        val dh = vm.docHeight
        if (dw > 0 && dh > 0 && viewW > 0 && viewH > 0) {
            onFitScale(min(viewW.toFloat() / dw, viewH.toFloat() / dh) * 0.88f)
        }
    }

    // Document size changes (crop / preset switch) must recompute the
    // viewport render size or the canvas renders at stale dimensions
    LaunchedEffect(vm.docWidth, vm.docHeight) {
        if (viewW > 0 && viewH > 0) {
            vm.setRenderViewport(viewW, viewH)
        }
    }

    LaunchedEffect(zoom.value, rotation.value, panX.value, panY.value, flipX, flipY) {
        val detail = String.format(
            java.util.Locale.US,
            "{\"zoom\":%.4f,\"rotation\":%.2f,\"mirrorX\":%b,\"mirrorY\":%b}",
            zoom.value,
            rotation.value,
            flipX,
            flipY,
        )
        com.reverie.paint.core.plugin.PluginEvents.postThrottled("viewport.changed", detail, 100L)
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val canvasBg = Morandi.canvasBg
    val gridEnabled = vm.canvasGridEnabled
    val gridOpacity = vm.canvasGridOpacity
    val gridSizeDp = vm.canvasGridSizeDp
    val density = androidx.compose.ui.platform.LocalDensity.current.density

    // 视口静止网格: 铺满工作区与透明画布，手势缩放/平移/旋转时保持屏幕空间静止，采用 BitmapShader 硬件加速平铺
    val canvasGridPaint =
        remember(canvasBg, gridEnabled, gridOpacity, gridSizeDp, density) {
            if (!gridEnabled || gridOpacity <= 0f) return@remember null
            val sizePx = (gridSizeDp * density).roundToInt().coerceAtLeast(8)
            val bmp = android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
            val isDark = canvasBg.luminance() < 0.5f
            val alphaInt = (gridOpacity * 255f).roundToInt().coerceIn(0, 255)
            val lineColor =
                if (isDark) {
                    android.graphics.Color.argb(alphaInt, 255, 255, 255)
                } else {
                    android.graphics.Color.argb(alphaInt, 0, 0, 0)
                }
            val pixels = IntArray(sizePx * sizePx)
            for (i in 0 until sizePx) {
                pixels[i] = lineColor
                pixels[i * sizePx] = lineColor
            }
            bmp.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            val shader =
                android.graphics.BitmapShader(
                    bmp,
                    android.graphics.Shader.TileMode.REPEAT,
                    android.graphics.Shader.TileMode.REPEAT,
                )
            android.graphics.Paint().apply { this.shader = shader }
        }

    val canvasBackgroundPaint =
        remember(canvasBg) {
            android.graphics.Paint().apply {
                color = canvasBg.toArgb()
                style = android.graphics.Paint.Style.FILL
            }
        }
    // 仅绘制类工具在画布上隐藏系统指针（且用户未选择“系统指针”光标样式时）；其他工具及画布外的面板保持默认指针
    val hideSystemCursorForTool =
        (tool == Tool.BRUSH || tool == Tool.ERASER || tool == Tool.SMUDGE || tool == Tool.LIQUIFY) &&
            vm.cursorStyleMode != 4
    val view = androidx.compose.ui.platform.LocalView.current
    val systemNullPointer =
        remember(context) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                android.view.PointerIcon.getSystemIcon(context, android.view.PointerIcon.TYPE_NULL)
            } else {
                null
            }
        }
    val systemDefaultPointer =
        remember(context) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                android.view.PointerIcon.getSystemIcon(context, android.view.PointerIcon.TYPE_DEFAULT)
            } else {
                null
            }
        }
    val customPointerIcon =
        remember(context, hideSystemCursorForTool) {
            if (hideSystemCursorForTool && systemNullPointer != null) {
                PointerIcon(systemNullPointer)
            } else {
                systemDefaultPointerIcon(context)
            }
        }

    androidx.compose.runtime.DisposableEffect(hideSystemCursorForTool) {
        onDispose {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N && systemDefaultPointer != null) {
                view.pointerIcon = systemDefaultPointer
            }
        }
    }

    Box(
        modifier =
            modifier
                .onSizeChanged {
                    viewW = it.width
                    viewH = it.height
                    // 首次布局时 fitScale 还是初值, 真正的值要等上面的 LaunchedEffect 下一帧才算出来:
                    // 中间这一帧 canvasPose 用错的缩放, 瓦片/前缓冲和主画布对不上。先按新视口算好。
                    val dw = vm.docWidth
                    val dh = vm.docHeight
                    if (dw > 0 && dh > 0 && it.width > 0 && it.height > 0) {
                        onFitScale(min(it.width.toFloat() / dw, it.height.toFloat() / dh) * 0.88f)
                    }
                    vm.setRenderViewport(it.width, it.height)
                }
                .drawBehind {
                    drawRect(canvasBg)
                    canvasGridPaint?.let { p ->
                        drawContext.canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, p)
                    }
                },
    ) {
        // 原生硬件级触控与画布直出层 (完全隔离 onHover 与 onTouch，驱动 144Hz 画布位图渲染与手势)
        var touchViewRef by remember { mutableStateOf<CanvasTouchView?>(null) }
        val layerRev = vm.layerRevision
        val displayRev = vm.displayRevision
        androidx.compose.ui.viewinterop.AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                CanvasTouchView(ctx).also { touchViewRef = it; onTouchViewReady(it) }
            },
            update = { touchView ->
                touchViewRef = touchView
                onTouchViewReady(touchView)
                @Suppress("UNUSED_VARIABLE")
                val _lr = layerRev
                @Suppress("UNUSED_VARIABLE")
                val _dr = displayRev
                CanvasTouchView.activeTouchView = touchView
                touchView.vm = vm
                if (touchView.cursorBarrelRoll != vm.appliedBarrelRoll) {
                    touchView.cursorBarrelRoll = vm.appliedBarrelRoll
                    touchView.invalidateCursorForTipRotation()
                }
                touchView.tool = tool
                touchView.tfState = tfState
                touchView.checkerboardPaint = canvasBackgroundPaint
                touchView.viewW = viewW
                touchView.viewH = viewH
                touchView.setSpacePanning(vm?.isSpacePanning == true)
                touchView.setRotateHolding(vm?.isRotateHolding == true)
                // 视图翻转不参与手势 (缩放/旋转/平移由手势自己写), 所以放在
                // isInteracting 判断之外, 免得拖着手时点了翻转却不生效
                if (touchView.canvasFlipX != flipX || touchView.canvasFlipY != flipY) {
                    touchView.canvasFlipX = flipX
                    touchView.canvasFlipY = flipY
                    touchView.invalidate()
                }
                if (!touchView.isInteracting && !touchView.isTransformActive) {
                    touchView.canvasZoom = zoom.value
                    touchView.canvasRotation = rotation.value
                    touchView.canvasPanX = panX.value
                    touchView.canvasPanY = panY.value
                    touchView.canvasFitScale = fitScale
                    touchView.invalidate()
                }
                touchView.onTransform = onTransform
                touchView.onTextRequested = onTextRequested
                touchView.onPolyPoint = onPolyPoint
                touchView.onPolyPopPoint = onPolyPopPoint
                touchView.onCropRect = onCropRect
                touchView.liveShapeStart = liveShapeStart
                touchView.liveShapeEnd = liveShapeEnd
                touchView.measureStart = measureStart
                touchView.measureEnd = measureEnd
                touchView.wandFlash = wandFlash
                touchView.pickerActive = pickerActive
                touchView.pickerScreenPos = pickerScreenPos
                touchView.pickerInitialColor = pickerInitialColor
                touchView.pickerCurrentColor = pickerCurrentColor
                touchView.liveSelectionPath = liveSelectionPath
                touchView.fillTolerance = fillTolerance
                touchView.gradientType = gradientType
                touchView.liquifyStrength = liquifyStrength
                touchView.liquifyHardness = liquifyHardness
                touchView.liquifyBrushSize = liquifyBrushSize
                touchView.filterSessionActive = filterSessionActive
                touchView.onFilterSlideDelta = onFilterSlideDelta
                touchView.onFilterHoldingCompare = onFilterHoldingCompare
                touchView.onRotationSnap = onRotationSnap
                val _allowEdgeBack = vm.allowEdgeBackGesture
                val _backKeyAction = vm.backKeyAction
                if (touchView.overlayPanelsOpen != overlayPanelsOpen) {
                    touchView.overlayPanelsOpen = overlayPanelsOpen
                    touchView.updateSystemGestureExclusion()
                    touchView.invalidate()
                }
                if (touchView.drawingGuidePanelOpen != drawingGuidePanelOpen) {
                    touchView.drawingGuidePanelOpen = drawingGuidePanelOpen
                    touchView.invalidate()
                }
                touchView.liquifyMode = liquifyMode
                touchView.panelInteraction = panelInteraction
            },
        )

        // 透光台对位覆盖层 (Shift & Trace 独立位移参考帧叠影)
        if (vm.anim.shiftTraceActive) {
            com.reverie.paint.ui.painting.animation.ShiftTraceOverlay(
                vm = vm,
                zoom = zoom,
                rotation = rotation,
                panX = panX,
                panY = panY,
                flipX = flipX,
                flipY = flipY,
                fitScale = fitScale,
            )
        }

        // Phase 5 · C2: 液化 GLES 覆盖层(**默认关**)。位置刻意夹在"画布位图(AndroidView)"与
        // "顶层辅助覆盖层(CanvasOverlay)"之间 —— 这个夹层位置是 C1 的结论(TextureView, 不是
        // SurfaceView), C2 起它在这里按 AGSL 同一套数学出图。见 docs/LIQUIFY-PHASE5-GLES-PLAN.md。
        //
        // 挂载条件除了 property/构建档位, 还认设置页里的"预览方式 = GLES"(没有数据线时唯一的
        // 入口): 所以这里读 Compose 状态 vm.liquifyHostDraw, 页内切换也能重建/摘除覆盖层。
        // 仅在当前工具为液化时挂载, 避免非液化工具下全屏 TextureView 抢占与干扰触控。
        if (tool == Tool.LIQUIFY && LiquifyGlesOverlay.enabledFor(vm.liquifyHostDraw, vm.liquifyField)) {
            androidx.compose.ui.viewinterop.AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    LiquifyGlesOverlay(ctx).apply {
                        targetTouchView = touchViewRef
                    }
                },
                update = { overlay ->
                    overlay.targetTouchView = touchViewRef
                },
            )
        }

        // 存在 3D 参考图层时不开前缓冲 overlay: 它是盖在主视图之上的独立 SurfaceView,
        // 落笔期间的覆盖块会把主视图里叠加绘制的 3D 内容盖掉 (表现为"脏块擦掉 3D, 抬笔又恢复")。
        // 3D 图层存在时退回普通渲染, 只牺牲一点墨迹延迟。
        if (vm.frontBufferPredictionEnabled && vm.active3DLayers.isEmpty() && FrontBufferProbe.isSupported()) {
            androidx.compose.ui.viewinterop.AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    FrontBufferPreviewOverlay(ctx).also { overlay ->
                        overlay.targetTouchView = touchViewRef
                        touchViewRef?.frontBufferOverlay = overlay
                    }
                },
                update = { overlay ->
                    overlay.targetTouchView = touchViewRef
                    touchViewRef?.frontBufferOverlay = overlay
                },
                onRelease = { overlay ->
                    overlay.targetTouchView = null
                    touchViewRef?.frontBufferOverlay = null
                    overlay.release()
                }
            )
        }

        // 顶层辅助覆盖层 (选区蚂蚁线/选区蒙版/变换控制点/裁剪线/辅助线)
        CanvasOverlay(
            vm = vm,
            zoom = zoom,
            rotation = rotation,
            panX = panX,
            panY = panY,
            flipX = flipX,
            flipY = flipY,
            fitScale = fitScale,
            tool = tool,
            tfState = tfState,
            polyPoints = polyPoints,
            cropRect = cropRect,
            liveShapeStart = liveShapeStart,
            liveShapeEnd = liveShapeEnd,
            measureStart = measureStart,
            measureEnd = measureEnd,
            pickerActive = pickerActive,
            pickerScreenPos = pickerScreenPos,
            pickerInitialColor = pickerInitialColor,
            pickerCurrentColor = pickerCurrentColor,
            wandFlash = wandFlash,
            liveSelectionPath = liveSelectionPath,
            panelInteraction = panelInteraction,
        )

        com.reverie.paint.ui.painting.collab.RemoteCursorOverlay(
            vm = vm,
            zoom = zoom,
            rotation = rotation,
            panX = panX,
            panY = panY,
            fitScale = fitScale,
            flipX = flipX,
            flipY = flipY,
        )

        // 分格长按菜单 (锚在按下点; 触摸层写 menuScreenPos, 内部管理出入场动效)
        PanelLongPressMenu(vm = vm, interaction = panelInteraction)

        val cfg = androidx.compose.ui.platform.LocalConfiguration.current
        val isPhoneLayout = cfg.screenWidthDp < 600 || cfg.screenWidthDp < cfg.screenHeightDp
        AnimatedVisibility(
            visible = vm.isCurrentLayer3D,
            enter = fadeIn(Motion.enterSpring()) + slideInVertically(Motion.enterSpring()) { it / 2 },
            exit = fadeOut(Motion.exitTween(150)) + slideOutVertically(Motion.exitTween(150)) { it / 2 },
            modifier = Modifier
                .align(androidx.compose.ui.Alignment.BottomCenter)
                .padding(bottom = 24.dp),
        ) {
            com.reverie.paint.ui.painting.panels.Floating3DToolbar(vm = vm)
        }
        AnimatedVisibility(
            visible = vm.isCurrentLayer3D && vm.show3DPosePanel,
            enter = fadeIn(Motion.enterSpring()) + scaleIn(Motion.enterSpring(), initialScale = 0.94f),
            exit = fadeOut(Motion.exitTween(150)) + scaleOut(Motion.exitTween(150), targetScale = 0.94f),
            modifier = if (isPhoneLayout) {
                Modifier
                    .align(androidx.compose.ui.Alignment.BottomCenter)
                    .padding(bottom = 76.dp, start = 12.dp, end = 12.dp)
            } else {
                Modifier
                    .align(androidx.compose.ui.Alignment.TopEnd)
                    .padding(top = 68.dp, end = 16.dp, bottom = 80.dp)
            },
        ) {
            com.reverie.paint.ui.painting.panels.PoseAdjustmentPanel(
                vm = vm,
                onDismiss = { vm.show3DPosePanel = false },
            )
        }
    }
}

internal fun angleDegrees(
    a: Offset,
    b: Offset,
): Float = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())).toFloat()

internal fun normalizeAngle(value: Float): Float {
    var result = value % 360f
    if (result > 180f) result -= 360f
    if (result < -180f) result += 360f
    return result
}

/** Convert workspace coordinates into document coordinates using the inverse view transform. */
fun widgetToImage(
    p: Offset,
    canvasW: Int,
    canvasH: Int,
    panX: Float,
    panY: Float,
    zoom: Float,
    fitScale: Float,
    rotation: Float,
    bmpW: Int,
    bmpH: Int,
    docW: Int,
    docH: Int,
    flipX: Boolean = false,
    flipY: Boolean = false,
): Offset {
    val scale = (zoom * fitScale).coerceAtLeast(0.001f)
    val dx = p.x - (canvasW / 2f + panX)
    val dy = p.y - (canvasH / 2f + panY)
    val radians = Math.toRadians((-rotation).toDouble())
    val cosR = cos(radians).toFloat()
    val sinR = sin(radians).toFloat()
    val unrotatedX = dx * cosR - dy * sinR
    val unrotatedY = dx * sinR + dy * cosR
    // Bitmap (viewport) coordinates: the canvas bitmap is bmpW x bmpH and is
    // drawn centred at the widget origin, so the inverse of the draw
    // transform lands on bitmap pixels. 视图翻转时绘制端多乘了一次 -1, 这里同步取反
    val signX = if (flipX) -1f else 1f
    val signY = if (flipY) -1f else 1f
    val bx = (unrotatedX / scale) * signX + bmpW / 2f
    val by = (unrotatedY / scale) * signY + bmpH / 2f
    // Bitmap -> document space: the C++ core works in full document
    // coordinates (1080x1920 etc.), while the render viewport is downscaled
    return Offset(bx * (docW.toFloat() / bmpW), by * (docH.toFloat() / bmpH))
}

/** Convert document coordinates into workspace/screen coordinates using the forward view transform. */
fun imageToWidget(
    p: Offset,
    canvasW: Int,
    canvasH: Int,
    panX: Float,
    panY: Float,
    zoom: Float,
    fitScale: Float,
    rotation: Float,
    bmpW: Int,
    bmpH: Int,
    docW: Int,
    docH: Int,
    flipX: Boolean = false,
    flipY: Boolean = false,
): Offset {
    val scale = (zoom * fitScale).coerceAtLeast(0.001f)
    val signX = if (flipX) -1f else 1f
    val signY = if (flipY) -1f else 1f
    val bx = (p.x * (bmpW.toFloat() / maxOf(1, docW)) - bmpW / 2f) * signX
    val by = (p.y * (bmpH.toFloat() / maxOf(1, docH)) - bmpH / 2f) * signY
    val radians = Math.toRadians(rotation.toDouble())
    val cosR = cos(radians).toFloat()
    val sinR = sin(radians).toFloat()
    val rotX = (bx * scale) * cosR - (by * scale) * sinR
    val rotY = (bx * scale) * sinR + (by * scale) * cosR
    return Offset(rotX + canvasW / 2f + panX, rotY + canvasH / 2f + panY)
}

