/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import com.reverie.paint.R
import com.reverie.paint.core.importLegacyProjectReferences
import com.reverie.paint.core.ensureReferenceImagesLoaded
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.scheduleReleaseUnusedTileSnapshots
import com.reverie.paint.core.switchToBrushAfterLongPressPick
import com.reverie.paint.core.updateBrushColor
import com.reverie.paint.model.DragGripSpec
import com.reverie.paint.model.EyedropperLoupeStyle
import com.reverie.paint.model.FloatingCollapseAnchorMode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.computeEyedropperOffsetXDp
import com.reverie.paint.model.computeEyedropperOffsetYDp
import com.reverie.paint.model.isFloatingWindowUnpositioned
import com.reverie.paint.model.resolveCollapseTransitionOrigin
import com.reverie.paint.model.shouldUseDarkEyedropperCrosshair
import com.reverie.paint.ui.components.ReDropdownMenuItem
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.parseColor
import com.reverie.paint.ui.theme.systemHoverIcon
import dev.chrisbanes.haze.HazeState
import com.reverie.paint.ui.theme.Motion
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.reverie.paint.ui.painting.canvas.angleDegrees
import com.reverie.paint.ui.painting.canvas.normalizeAngle
import com.reverie.paint.core.clampQuickWindowsToSafeArea
import com.reverie.paint.core.scheduleRender
import com.reverie.paint.core.showActionToast
import com.reverie.paint.core.applyReferenceAlbumSelection
import com.reverie.paint.core.clearReferenceImage
import com.reverie.paint.core.importReferenceImagesFromUris
import com.reverie.paint.core.persistReferenceState
import com.reverie.paint.core.reapplyReferenceAnchor
import com.reverie.paint.core.resetReferenceTransform
import com.reverie.paint.core.updateReferenceAllowRotation

private data class PlacedReferenceImage(
    val bitmap: Bitmap,
    val bounds: Rect
)

@Composable
fun ReferenceWindow(
    vm: PaintViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    opacity: Float = 0.96f,
) {
    val density = LocalDensity.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }

    var showSettingsPopup by remember { mutableStateOf(false) }
    var showAlbumPicker by remember { mutableStateOf(false) }

    // Multi-image selection launcher
    val importImagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            vm.importReferenceImagesFromUris(uris)
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(vm.referenceWindowOpen, vm.referenceActiveTab) {
        if (vm.referenceWindowOpen) {
            vm.ensureReferenceImagesLoaded()
            if (vm.referenceActiveTab == 1) {
                vm.scheduleRender(immediate = true)
            }
        }
    }
    val isCollapsed = vm.referenceWindowCollapsed
    val corners = Theme.corners
    val windowShape = remember(isCollapsed, corners) {
        if (isCollapsed) CircleShape else corners.shape(16.dp)
    }
    var windowSize by remember { mutableStateOf(IntSize.Zero) }
    var windowCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var isDragging by remember { mutableStateOf(false) }
    var collapseTransition by remember { mutableStateOf<FloatingPillCollapseTransition?>(null) }
    val transitionScratch = remember { WindowOrigin() }

    DisposableEffect(Unit) {
        onDispose { vm.referenceGrip.clear() }
    }

    LaunchedEffect(isCollapsed, windowSize) {
        if (collapseTransition != null && windowSize != IntSize.Zero) {
            if (Motion.currentSpeed != UiAnimationSpeed.OFF) {
                kotlinx.coroutines.delay(220)
            }
            collapseTransition = null
            vm.persistReferenceState(updateAnchor = true)
        }
    }

    fun toggleCollapsed(nextCollapsed: Boolean) {
        val fallbackW = with(density) { (if (isCollapsed) 46f else vm.referenceWindowWidth).dp.toPx() }
        val fallbackH = with(density) {
            (if (isCollapsed) 46f else vm.referenceWindowHeight + DragGripSpec.EXTERNAL_PILL_HEIGHT_DP).dp.toPx()
        }
        val curW = if (windowSize.width > 0) windowSize.width.toFloat() else fallbackW
        val curH = if (windowSize.height > 0) windowSize.height.toFloat() else fallbackH
        if (isFloatingWindowUnpositioned(vm.referenceWindowX, vm.referenceWindowY)) {
            vm.referenceWindowX = ((screenWidthPx - curW) / 2f).coerceAtLeast(0f)
            vm.referenceWindowY = ((screenHeightPx - curH) / 2f).coerceAtLeast(0f)
        }
        collapseTransition = FloatingPillCollapseTransition(
            originX = vm.referenceWindowX,
            originY = vm.referenceWindowY,
            oldW = curW,
            oldH = curH,
        )
        vm.referenceWindowCollapsed = nextCollapsed
        vm.persistReferenceState(updateAnchor = false)
    }

    val haptic = LocalHapticFeedback.current
    var isEyedropping by remember { mutableStateOf(false) }
    var eyedropperScreenPos by remember { mutableStateOf(Offset.Zero) }
    var eyedropperInitialColor by remember { mutableStateOf(Color.Black) }
    var eyedropperCurrentColor by remember { mutableStateOf(Color.Black) }

    val (placedImages, totalLayoutSize) = remember(vm.referenceImages) {
        if (vm.referenceImages.isNotEmpty()) {
            computeOptimalLayout(vm.referenceImages)
        } else {
            emptyList<PlacedReferenceImage>() to Size.Zero
        }
    }
    // Deferred decoding can publish images after this gesture coroutine has started.
    val currentPlacedImages by rememberUpdatedState(placedImages)
    val currentLayoutSize by rememberUpdatedState(totalLayoutSize)

    var viewportSize by remember { mutableStateOf(IntSize(1, 1)) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }

    // Floating Window Container
    Column(
        modifier = modifier
            .offset {
                val unpositioned = isFloatingWindowUnpositioned(vm.referenceWindowX, vm.referenceWindowY)
                val defaultW = with(density) { (if (isCollapsed) 46f else vm.referenceWindowWidth).dp.toPx() }
                val defaultH = with(density) {
                    (if (isCollapsed) 46f else vm.referenceWindowHeight + DragGripSpec.EXTERNAL_PILL_HEIGHT_DP).dp.toPx()
                }
                val x = if (!unpositioned) {
                    vm.referenceWindowX.roundToInt()
                } else {
                    ((screenWidthPx - defaultW) / 2f).coerceAtLeast(0f).roundToInt()
                }
                val y = if (!unpositioned) {
                    vm.referenceWindowY.roundToInt()
                } else {
                    ((screenHeightPx - defaultH) / 2f).coerceAtLeast(0f).roundToInt()
                }
                IntOffset(x, y)
            }
            .onSizeChanged { size ->
                windowSize = size
                if (!isDragging) {
                    val transition = collapseTransition
                    if (transition != null) {
                        val hostW = vm.floatingHostWidthPx.takeIf { it > 0f } ?: screenWidthPx
                        val hostH = vm.floatingHostHeightPx.takeIf { it > 0f } ?: screenHeightPx
                        resolveCollapseTransitionOrigin(
                            originX = transition.originX,
                            originY = transition.originY,
                            oldW = transition.oldW,
                            oldH = transition.oldH,
                            newW = size.width.toFloat(),
                            newH = size.height.toFloat(),
                            parentW = hostW,
                            parentH = hostH,
                            edgeSnapThresholdPx = 0f,
                            mode = FloatingCollapseAnchorMode.TOP_CENTER,
                            out = transitionScratch,
                        )
                        vm.referenceWindowX = transitionScratch.x
                        vm.referenceWindowY = transitionScratch.y
                    } else {
                        vm.reapplyReferenceAnchor(density.density)
                    }
                }
            }
            .onGloballyPositioned { windowCoords = it },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!isCollapsed) {
            ExternalFloatingPillHandle(
                panelWidthDp = vm.referenceWindowWidth,
                onDragStart = {
                    isDragging = true
                    collapseTransition = null
                    if (isFloatingWindowUnpositioned(vm.referenceWindowX, vm.referenceWindowY)) {
                        val panelWPx = with(density) { vm.referenceWindowWidth.dp.toPx() }
                        val panelHPx = with(density) {
                            (vm.referenceWindowHeight + DragGripSpec.EXTERNAL_PILL_HEIGHT_DP).dp.toPx()
                        }
                        vm.referenceWindowX = ((screenWidthPx - panelWPx) / 2f).coerceAtLeast(0f)
                        vm.referenceWindowY = ((screenHeightPx - panelHPx) / 2f).coerceAtLeast(0f)
                    }
                },
                onDrag = { dragAmount ->
                    vm.referenceWindowX += dragAmount.x
                    vm.referenceWindowY += dragAmount.y
                    vm.clampQuickWindowsToSafeArea(
                        vm.floatingHostWidthPx,
                        vm.floatingHostHeightPx,
                        density.density,
                        persist = false,
                    )
                },
                onDragEnd = {
                    isDragging = false
                    vm.persistReferenceState(updateAnchor = true)
                },
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    toggleCollapsed(true)
                },
                modifier = Modifier.onGloballyPositioned { coords ->
                    if (!isCollapsed) {
                        val root = windowCoords ?: return@onGloballyPositioned
                        val pos = root.localPositionOf(coords, Offset.Zero)
                        vm.referenceGrip.update(
                            pos.x, pos.y, coords.size.width.toFloat(), coords.size.height.toFloat(),
                        )
                    }
                },
            )
        }

        Box(
            modifier = Modifier
                .reportUiSlot(vm, UiPanelSlot.REFERENCE_WINDOW)
                .systemHoverIcon(context)
                .clip(windowShape)
                .evadablePanelSurface(
                    vm = vm,
                    slot = UiPanelSlot.REFERENCE_WINDOW,
                    shape = windowShape,
                    baseOpacity = opacity,
                    hazeState = hazeState,
                )
                .evadablePanelContent(vm, UiPanelSlot.REFERENCE_WINDOW),
        ) {
            AnimatedContent(
                targetState = isCollapsed,
                transitionSpec = {
                    if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        (fadeIn(Motion.enterSpring()) + scaleIn(
                            Motion.enterSpring(),
                            initialScale = 0.86f,
                            transformOrigin = TransformOrigin(0.5f, 0f),
                        ))
                            .togetherWith(
                                fadeOut(Motion.exitTween(120)) + scaleOut(
                                    Motion.exitTween(120),
                                    targetScale = 0.86f,
                                    transformOrigin = TransformOrigin(0.5f, 0f),
                                ),
                            )
                            .using(SizeTransform(clip = false))
                    }
                },
                label = "referencePanelCollapse",
            ) { collapsedState ->
                if (collapsedState) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .onGloballyPositioned { coords ->
                                if (isCollapsed) {
                                    val root = windowCoords ?: return@onGloballyPositioned
                                    val pos = root.localPositionOf(coords, Offset.Zero)
                                    vm.referenceGrip.update(
                                        pos.x, pos.y, coords.size.width.toFloat(), coords.size.height.toFloat(),
                                    )
                                }
                            }
                            .floatingGripGestures(
                                gestureKey = "ref_ball",
                                onDragStart = {
                                    isDragging = true
                                    collapseTransition = null
                                    if (isFloatingWindowUnpositioned(vm.referenceWindowX, vm.referenceWindowY)) {
                                        val ballPx = with(density) { 46.dp.toPx() }
                                        vm.referenceWindowX = ((screenWidthPx - ballPx) / 2f).coerceAtLeast(0f)
                                        vm.referenceWindowY = ((screenHeightPx - ballPx) / 2f).coerceAtLeast(0f)
                                    }
                                },
                                onDrag = { dragAmount ->
                                    vm.referenceWindowX += dragAmount.x
                                    vm.referenceWindowY += dragAmount.y
                                    vm.clampQuickWindowsToSafeArea(
                                        vm.floatingHostWidthPx,
                                        vm.floatingHostHeightPx,
                                        density.density,
                                        persist = false,
                                    )
                                },
                                onDragEnd = {
                                    isDragging = false
                                    vm.persistReferenceState(updateAnchor = true)
                                },
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    toggleCollapsed(false)
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        val thumbBitmap = if (vm.referenceActiveTab == 0) vm.referenceImages.firstOrNull() else null
                        if (thumbBitmap != null && !thumbBitmap.isRecycled) {
                            Image(
                                bitmap = thumbBitmap.asImageBitmap(),
                                contentDescription = stringResource(R.string.reference_title),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape),
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_image),
                                contentDescription = stringResource(R.string.reference_title),
                                tint = Morandi.accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(vm.referenceWindowWidth.dp, vm.referenceWindowHeight.dp),
                    ) {
        // 1. Full-bleed Viewport Content (Underneath navigation bars)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF101114))
                .onSizeChanged { viewportSize = it }
                .pointerInput(vm.referenceAllowRotation, vm.longPressEyedropperEnabled, vm.eyedropperSensitivity) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val canvasTab = vm.referenceActiveTab == 1
                        var localZoom = if (canvasTab) vm.referenceCanvasZoom else vm.referenceZoom
                        var localRotation = if (canvasTab) vm.referenceCanvasRotation else vm.referenceRotation
                        var localPanX = if (canvasTab) vm.referenceCanvasPanX else vm.referencePanX
                        var localPanY = if (canvasTab) vm.referenceCanvasPanY else vm.referencePanY

                        var transformStarted = false
                        var prevCentroid = Offset.Zero
                        var prevDistance = 1f
                        var prevAngle = 0f
                        var previousSinglePoint = down.position
                        val downTime = System.currentTimeMillis()
                        var maxMovement = 0f

                        val isStylus = down.type == androidx.compose.ui.input.pointer.PointerType.Stylus
                        val canEyedrop = vm.longPressEyedropperEnabled &&
                            (!vm.penOnlyMode || !isStylus || vm.penModeStylusEyedropperEnabled) && (
                            if (vm.referenceActiveTab == 0) vm.referenceImages.isNotEmpty()
                            else (vm.displayBitmap != null)
                        )
                        val delayMs = (520L - (vm.eyedropperSensitivity - 1) * 70L).coerceIn(200L, 600L)
                        val touchSlop = viewConfiguration.touchSlop

                        var earlyAction: String? = null
                        if (canEyedrop) {
                            earlyAction = withTimeoutOrNull<String>(delayMs) {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) {
                                        return@withTimeoutOrNull "UP"
                                    }
                                    if (pressed.size >= 2) {
                                        return@withTimeoutOrNull "MULTI"
                                    }
                                    val change = pressed.first()
                                    val dist = (change.position - down.position).getDistance()
                                    if (dist > touchSlop) {
                                        return@withTimeoutOrNull "MOVE"
                                    }
                                }
                                @Suppress("UNREACHABLE_CODE")
                                ""
                            }
                        }

                        if (earlyAction == "UP") {
                            val duration = System.currentTimeMillis() - downTime
                            if (duration < 300L) {
                                val now = System.currentTimeMillis()
                                if (now - lastTapTimeMs < 300L) {
                                    vm.resetReferenceTransform()
                                    lastTapTimeMs = 0L
                                } else {
                                    lastTapTimeMs = now
                                    vm.referenceBarsCollapsed = !vm.referenceBarsCollapsed
                                    vm.persistReferenceState()
                                }
                            }
                            return@awaitEachGesture
                        }

                        if (canEyedrop && earlyAction == null) {
                            try {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                isEyedropping = true
                                val initColor = parseColor(vm.brushColor)
                                eyedropperInitialColor = initColor
                                val offset = Offset(
                                    computeEyedropperOffsetXDp(vm.eyedropperOffsetDirection, isReference = true) * density.density,
                                    computeEyedropperOffsetYDp(vm.eyedropperOffsetDirection, vm.eyedropperLoupeStyle, isReference = true) * density.density,
                                )
                                // 吸色使用当前标签页的独立视图变换 (issue #208)
                                val sampleZoom = if (vm.referenceActiveTab == 1) vm.referenceCanvasZoom else vm.referenceZoom
                                val sampleRotation = if (vm.referenceActiveTab == 1) vm.referenceCanvasRotation else vm.referenceRotation
                                val samplePanX = if (vm.referenceActiveTab == 1) vm.referenceCanvasPanX else vm.referencePanX
                                val samplePanY = if (vm.referenceActiveTab == 1) vm.referenceCanvasPanY else vm.referencePanY
                                var curPos = down.position
                                var samplePos = curPos + offset
                                eyedropperScreenPos = samplePos

                                val initialSampled = sampleReferenceColor(
                                    touchPos = samplePos,
                                    viewportW = viewportSize.width.toFloat(),
                                    viewportH = viewportSize.height.toFloat(),
                                    zoom = sampleZoom,
                                    rotation = sampleRotation,
                                    panX = samplePanX,
                                    panY = samplePanY,
                                    isFlipped = vm.referenceIsFlipped,
                                    isGrayscale = vm.referenceIsGrayscale,
                                    activeTab = vm.referenceActiveTab,
                                    placedImages = currentPlacedImages,
                                    totalSize = currentLayoutSize,
                                    canvasBitmap = vm.displayBitmap
                                )
                                var sampledAny = initialSampled != null
                                if (initialSampled != null) {
                                    eyedropperCurrentColor = initialSampled
                                    vm.brushColor = colorToHex(initialSampled)
                                } else {
                                    eyedropperCurrentColor = initColor
                                }

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) {
                                        val hex = colorToHex(eyedropperCurrentColor)
                                        vm.updateBrushColor(hex)
                                        if (sampledAny) {
                                            vm.switchToBrushAfterLongPressPick()
                                        }
                                        vm.showActionToast(R.string.canvas_toast_color_picked, R.drawable.ic_picker)
                                        break
                                    }
                                    val point = pressed.first()
                                    point.consume()
                                    curPos = point.position
                                    samplePos = curPos + offset
                                    eyedropperScreenPos = samplePos
                                    val sampled = sampleReferenceColor(
                                        touchPos = samplePos,
                                        viewportW = viewportSize.width.toFloat(),
                                        viewportH = viewportSize.height.toFloat(),
                                        zoom = sampleZoom,
                                        rotation = sampleRotation,
                                        panX = samplePanX,
                                        panY = samplePanY,
                                        isFlipped = vm.referenceIsFlipped,
                                        isGrayscale = vm.referenceIsGrayscale,
                                        activeTab = vm.referenceActiveTab,
                                        placedImages = currentPlacedImages,
                                        totalSize = currentLayoutSize,
                                        canvasBitmap = vm.displayBitmap
                                    )
                                    if (sampled != null) {
                                        sampledAny = true
                                        eyedropperCurrentColor = sampled
                                        vm.brushColor = colorToHex(sampled)
                                    }
                                }
                            } finally {
                                isEyedropping = false
                            }
                            return@awaitEachGesture
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) {
                                val duration = System.currentTimeMillis() - downTime
                                if (!transformStarted && maxMovement < 12f && duration < 300L) {
                                    val now = System.currentTimeMillis()
                                    if (now - lastTapTimeMs < 300L) {
                                        vm.resetReferenceTransform()
                                        lastTapTimeMs = 0L
                                    } else {
                                        lastTapTimeMs = now
                                        vm.referenceBarsCollapsed = !vm.referenceBarsCollapsed
                                        vm.persistReferenceState()
                                    }
                                } else if (transformStarted || maxMovement > 2f) {
                                    vm.persistReferenceState()
                                }
                                break
                            }

                            if (pressed.size >= 2) {
                                val p1 = pressed[0].position
                                val p2 = pressed[1].position
                                val centroid = (p1 + p2) / 2f
                                val distance = kotlin.math.hypot(p2.x - p1.x, p2.y - p1.y).coerceAtLeast(1f)
                                val angle = angleDegrees(p1, p2)

                                if (!transformStarted) {
                                    transformStarted = true
                                    prevCentroid = centroid
                                    prevDistance = distance
                                    prevAngle = angle
                                } else {
                                    val k = (distance / prevDistance).coerceIn(0.2f, 5f)
                                    val dRot = if (vm.referenceAllowRotation) normalizeAngle(angle - prevAngle).coerceIn(-25f, 25f) else 0f

                                    val viewW = viewportSize.width.toFloat().coerceAtLeast(1f)
                                    val viewH = viewportSize.height.toFloat().coerceAtLeast(1f)

                                    val radians = Math.toRadians(dRot.toDouble())
                                    val cosR = kotlin.math.cos(radians).toFloat()
                                    val sinR = kotlin.math.sin(radians).toFloat()

                                    val targetZoom = (localZoom * k).coerceIn(0.02f, 128f)
                                    val actualK = if (localZoom > 0.0001f) targetZoom / localZoom else 1f

                                    val vx = prevCentroid.x - (viewW / 2f + localPanX)
                                    val vy = prevCentroid.y - (viewH / 2f + localPanY)

                                    val vRotX = actualK * (vx * cosR - vy * sinR)
                                    val vRotY = actualK * (vx * sinR + vy * cosR)

                                    localZoom = targetZoom
                                    if (vm.referenceAllowRotation && abs(dRot) > 0.01f) {
                                        localRotation = (localRotation + dRot) % 360f
                                    }
                                    localPanX = centroid.x - vRotX - viewW / 2f
                                    localPanY = centroid.y - vRotY - viewH / 2f

                                    if (canvasTab) {
                                        vm.referenceCanvasZoom = localZoom
                                        vm.referenceCanvasRotation = localRotation
                                        vm.referenceCanvasPanX = localPanX
                                        vm.referenceCanvasPanY = localPanY
                                    } else {
                                        vm.referenceZoom = localZoom
                                        vm.referenceRotation = localRotation
                                        vm.referencePanX = localPanX
                                        vm.referencePanY = localPanY
                                    }

                                    prevCentroid = centroid
                                    prevDistance = distance
                                    prevAngle = angle
                                }
                                pressed.forEach { it.consume() }
                                continue
                            }

                            if (transformStarted) {
                                event.changes.forEach { it.consume() }
                                continue
                            }

                            // Single finger drag
                            val point = pressed.first()
                            val delta = point.position - previousSinglePoint
                            previousSinglePoint = point.position
                            maxMovement += kotlin.math.hypot(delta.x, delta.y)

                            localPanX += delta.x
                            localPanY += delta.y
                            if (canvasTab) {
                                vm.referenceCanvasPanX = localPanX
                                vm.referenceCanvasPanY = localPanY
                            } else {
                                vm.referencePanX = localPanX
                                vm.referencePanY = localPanY
                            }
                            point.consume()
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            if (vm.referenceActiveTab == 0) {
                // Image Tab
                val images = vm.referenceImages
                if (vm.referenceBitmapLoading) {
                    Text(stringResource(R.string.common_loading), color = Morandi.subText, fontSize = 13.sp)
                } else if (images.isNotEmpty()) {
                    ReferenceImagesView(
                        images = images,
                        placedImages = placedImages,
                        totalSize = totalLayoutSize,
                        zoom = vm.referenceZoom,
                        rotation = vm.referenceRotation,
                        panX = vm.referencePanX,
                        panY = vm.referencePanY,
                        isGrayscale = vm.referenceIsGrayscale,
                        isFlipped = vm.referenceIsFlipped
                    )
                } else {
                    // Empty Placeholder with "添加图片" button
                    Box(
                        modifier = Modifier
                            .clip(Theme.cornerShape(8.dp))
                            .background(Morandi.panelHi)
                            .clickable { showAlbumPicker = true }
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.reference_add_image),
                            color = Morandi.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            } else {
                // Canvas Tab (Main canvas projection bitmap)
                val currentBmp = vm.displayBitmap
                var lastGoodCanvasBitmap by remember { mutableStateOf<Bitmap?>(null) }
                if (currentBmp != null && !currentBmp.isRecycled) {
                    lastGoodCanvasBitmap = currentBmp
                }
                val canvasBmp = (currentBmp?.takeIf { !it.isRecycled }) ?: lastGoodCanvasBitmap
                val rev = vm.referenceCanvasRevision
                if (canvasBmp != null && !canvasBmp.isRecycled) {
                    ReferenceSingleBitmapView(
                        bitmap = canvasBmp,
                        revision = rev,
                        zoom = vm.referenceCanvasZoom,
                        rotation = vm.referenceCanvasRotation,
                        panX = vm.referenceCanvasPanX,
                        panY = vm.referenceCanvasPanY,
                        isGrayscale = vm.referenceIsGrayscale,
                        isFlipped = vm.referenceIsFlipped
                    )
                } else {
                    Text(
                        text = stringResource(R.string.reference_canvas_empty),
                        color = Morandi.subText,
                        fontSize = 12.sp
                    )
                }
            }
        }

        // 2. Top Navigation Bar (Overlaid on top)
        androidx.compose.animation.AnimatedVisibility(
            visible = !vm.referenceBarsCollapsed,
            enter = fadeIn(Motion.enterSpring()) + slideInVertically(Motion.enterSpring()) { -it },
            exit = fadeOut(Motion.exitTween(150)) + slideOutVertically(Motion.exitTween(150)) { -it },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            ReferenceTopBar(
                activeTab = vm.referenceActiveTab,
                hasImages = vm.referenceImages.isNotEmpty(),
                isFlipped = vm.referenceIsFlipped,
                onFlipHorizontal = {
                    vm.referenceIsFlipped = !vm.referenceIsFlipped
                    vm.persistReferenceState()
                },
                onOpenAlbum = { showAlbumPicker = true },
                onDragStart = { isDragging = true },
                onDrag = { dx, dy ->
                    if (isFloatingWindowUnpositioned(vm.referenceWindowX, vm.referenceWindowY)) {
                        val panelWPx = with(density) { vm.referenceWindowWidth.dp.toPx() }
                        val panelHPx = with(density) {
                            (vm.referenceWindowHeight + DragGripSpec.EXTERNAL_PILL_HEIGHT_DP).dp.toPx()
                        }
                        vm.referenceWindowX = ((screenWidthPx - panelWPx) / 2f).coerceAtLeast(0f)
                        vm.referenceWindowY = ((screenHeightPx - panelHPx) / 2f).coerceAtLeast(0f)
                    }
                    vm.referenceWindowX += dx
                    vm.referenceWindowY += dy
                    vm.clampQuickWindowsToSafeArea(
                        vm.floatingHostWidthPx,
                        vm.floatingHostHeightPx,
                        density.density,
                        persist = false,
                    )
                },
                onDragEnd = {
                    isDragging = false
                    vm.persistReferenceState(updateAnchor = true)
                },
                onToggleSettings = { showSettingsPopup = !showSettingsPopup },
                onClose = {
                    vm.referenceWindowOpen = false
                    vm.persistReferenceState()
                    vm.scheduleReleaseUnusedTileSnapshots()
                    onClose()
                },
            )
        }

        // 4. Bottom Navigation Bar (Overlaid at bottom)
        androidx.compose.animation.AnimatedVisibility(
            visible = !vm.referenceBarsCollapsed,
            enter = fadeIn(Motion.enterSpring()) + slideInVertically(Motion.enterSpring()) { it },
            exit = fadeOut(Motion.exitTween(150)) + slideOutVertically(Motion.exitTween(150)) { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            ReferenceBottomBar(
                activeTab = vm.referenceActiveTab,
                onTabSelect = { tab ->
                    vm.referenceActiveTab = tab
                    if (tab == 1) {
                        vm.scheduleRender(immediate = true)
                    }
                    vm.persistReferenceState()
                    if (tab == 0 && vm.referenceImages.isEmpty()) {
                        showAlbumPicker = true
                    }
                },
                onResizeDrag = { dx, dy ->
                    val newW = (vm.referenceWindowWidth + dx / density.density).coerceIn(160f, 600f)
                    val newH = (vm.referenceWindowHeight + dy / density.density).coerceIn(160f, 700f)
                    vm.referenceWindowWidth = newW
                    vm.referenceWindowHeight = newH
                },
                onResizeEnd = { vm.persistReferenceState(updateAnchor = true) },
            )
        }

        // 5. Persistent Bottom-Right Resize Handle when bars are collapsed
        if (vm.referenceBarsCollapsed) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(28.dp)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragEnd = { vm.persistReferenceState(updateAnchor = true) },
                            onDragCancel = { vm.persistReferenceState(updateAnchor = true) },
                        ) { change, dragAmount ->
                            change.consume()
                            val newW = (vm.referenceWindowWidth + dragAmount.x / density.density).coerceIn(160f, 600f)
                            val newH = (vm.referenceWindowHeight + dragAmount.y / density.density).coerceIn(160f, 700f)
                            vm.referenceWindowWidth = newW
                            vm.referenceWindowHeight = newH
                        }
                    }
                    .padding(bottom = 3.dp, end = 3.dp),
                contentAlignment = Alignment.BottomEnd
            ) {
                Canvas(modifier = Modifier.size(12.dp)) {
                    val strokeW = 1.6.dp.toPx()
                    val color = Morandi.subText.copy(alpha = 0.6f)
                    drawLine(
                        color = color,
                        start = Offset(size.width, size.height * 0.35f),
                        end = Offset(size.width * 0.35f, size.height),
                        strokeWidth = strokeW
                    )
                    drawLine(
                        color = color,
                        start = Offset(size.width, size.height * 0.72f),
                        end = Offset(size.width * 0.72f, size.height),
                        strokeWidth = strokeW
                    )
                }
            }
        }

        // 6. Settings Popup Dropdown (matching Image 2)
        ReferenceSettingsPopup(
            expanded = showSettingsPopup,
            vm = vm,
            onDismiss = { showSettingsPopup = false },
            onAddImage = {
                showSettingsPopup = false
                vm.referenceActiveTab = 0
                showAlbumPicker = true
            },
            onClearImage = {
                showSettingsPopup = false
                vm.clearReferenceImage()
            }
        )

        // 7. In-App Album Picker (Directly select & deselect reference photos)
        androidx.compose.animation.AnimatedVisibility(
            visible = showAlbumPicker,
            enter = fadeIn(Motion.enterSpring()),
            exit = fadeOut(Motion.exitTween(150)),
        ) {
            ReferenceAlbumPickerSheet(
                vm = vm,
                onDismiss = { showAlbumPicker = false },
                onConfirm = { selectedUris ->
                    showAlbumPicker = false
                    vm.applyReferenceAlbumSelection(selectedUris)
                }
            )
        }

        // 8. Eyedropper Loupe Overlay
        if (isEyedropping) {
            ReferenceColorLoupe(
                samplePos = eyedropperScreenPos,
                viewportSize = viewportSize,
                initialColor = eyedropperInitialColor,
                currentColor = eyedropperCurrentColor,
                loupeStyle = vm.eyedropperLoupeStyle,
            )
        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReferenceTopBar(
    activeTab: Int,
    hasImages: Boolean,
    isFlipped: Boolean,
    onFlipHorizontal: () -> Unit,
    onOpenAlbum: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onToggleSettings: () -> Unit,
    onClose: () -> Unit,
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(DragGripSpec.REFERENCE_TOP_BAR_HEIGHT_DP.dp)
            .background(Morandi.panel.copy(alpha = 0.92f))
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { onDragStart() },
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragEnd,
                ) { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x, dragAmount.y)
                }
            }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left Title
            Text(
                text = stringResource(R.string.reference_title),
                color = Morandi.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )

            // Right Action Icons
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Album Icon Button (Only on Image Tab)
                if (activeTab == 0) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onOpenAlbum),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_image),
                            contentDescription = stringResource(R.string.reference_album_title),
                            tint = if (hasImages) Morandi.accent else Morandi.icon,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // Flip Horizontal Button
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onFlipHorizontal),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_flip_horizontal),
                        contentDescription = stringResource(R.string.reference_flip_h),
                        tint = if (isFlipped) Morandi.accent else Morandi.icon,
                        modifier = Modifier.size(16.dp)
                    )
                }

                // Settings Gear Icon
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggleSettings),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_settings),
                        contentDescription = stringResource(R.string.common_settings),
                        tint = Morandi.icon,
                        modifier = Modifier.size(16.dp)
                    )
                }

                // Close (X) Icon
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_x),
                        contentDescription = stringResource(R.string.common_close),
                        tint = Morandi.icon,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ReferenceBottomBar(
    activeTab: Int,
    onTabSelect: (Int) -> Unit,
    onResizeDrag: (Float, Float) -> Unit,
    onResizeEnd: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .background(Morandi.panel.copy(alpha = 0.92f))
            .padding(start = 8.dp, end = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Tab Buttons: "图片" and "画布"
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Tab: 图片
            Row(
                modifier = Modifier
                    .clip(Theme.cornerShape(6.dp))
                    .clickable { onTabSelect(0) }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_image_adjust),
                    contentDescription = stringResource(R.string.reference_tab_image),
                    tint = if (activeTab == 0) Morandi.accent else Morandi.subText,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = stringResource(R.string.reference_tab_image),
                    color = if (activeTab == 0) Morandi.accent else Morandi.subText,
                    fontSize = 12.sp,
                    fontWeight = if (activeTab == 0) FontWeight.SemiBold else FontWeight.Normal
                )
            }

            // Tab: 画布
            Row(
                modifier = Modifier
                    .clip(Theme.cornerShape(6.dp))
                    .clickable { onTabSelect(1) }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_rect),
                    contentDescription = stringResource(R.string.reference_tab_canvas),
                    tint = if (activeTab == 1) Morandi.accent else Morandi.subText,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = stringResource(R.string.reference_tab_canvas),
                    color = if (activeTab == 1) Morandi.accent else Morandi.subText,
                    fontSize = 12.sp,
                    fontWeight = if (activeTab == 1) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }

        // Bottom-Right Corner Resize Handle
        Box(
            modifier = Modifier
                .size(26.dp)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = onResizeEnd,
                        onDragCancel = onResizeEnd,
                    ) { change, dragAmount ->
                        change.consume()
                        onResizeDrag(dragAmount.x, dragAmount.y)
                    }
                }
                .padding(bottom = 3.dp, end = 3.dp),
            contentAlignment = Alignment.BottomEnd
        ) {
            Canvas(modifier = Modifier.size(12.dp)) {
                val strokeW = 1.6.dp.toPx()
                val color = Morandi.subText.copy(alpha = 0.6f)
                drawLine(
                    color = color,
                    start = Offset(size.width, size.height * 0.35f),
                    end = Offset(size.width * 0.35f, size.height),
                    strokeWidth = strokeW
                )
                drawLine(
                    color = color,
                    start = Offset(size.width, size.height * 0.72f),
                    end = Offset(size.width * 0.72f, size.height),
                    strokeWidth = strokeW
                )
            }
        }
    }
}

/**
 * Arranges N images naturally in rows/columns without stretching,
 * optimizing row partition so the overall layout aspect ratio is as close to 1:1 as possible.
 */
private fun computeOptimalLayout(
    images: List<Bitmap>,
    spacing: Float = 16f
): Pair<List<PlacedReferenceImage>, Size> {
    if (images.isEmpty()) return emptyList<PlacedReferenceImage>() to Size.Zero
    if (images.size == 1) {
        val bmp = images[0]
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        return listOf(PlacedReferenceImage(bmp, Rect(-w / 2f, -h / 2f, w / 2f, h / 2f))) to Size(w, h)
    }

    val n = images.size
    val stdH = 600f
    // Compute natural aspect ratios
    val aspectRatios = images.map {
        val w = it.width.toFloat().coerceAtLeast(1f)
        val h = it.height.toFloat().coerceAtLeast(1f)
        w / h
    }

    var bestRows = 1
    var bestDiff = Float.MAX_VALUE

    // Test row counts from 1 to n to find layout closest to 1:1
    for (r in 1..n) {
        val itemsPerRow = (n + r - 1) / r
        var maxRowW = 0f
        var totalH = 0f
        var curIdx = 0
        for (row in 0 until r) {
            val count = min(itemsPerRow, n - curIdx)
            if (count <= 0) break
            var rowW = 0f
            for (j in 0 until count) {
                rowW += aspectRatios[curIdx + j] * stdH
            }
            rowW += (count - 1) * spacing
            maxRowW = max(maxRowW, rowW)
            totalH += stdH + (if (row > 0) spacing else 0f)
            curIdx += count
        }
        val aspect = if (totalH > 0f) maxRowW / totalH else 1f
        val diff = abs(aspect - 1.0f)
        if (diff < bestDiff) {
            bestDiff = diff
            bestRows = r
        }
    }

    // Build placed items using bestRows
    val itemsPerRow = (n + bestRows - 1) / bestRows
    val rowPlacedLists = mutableListOf<List<PlacedReferenceImage>>()
    var curIdx = 0
    var maxRowWidth = 0f

    for (row in 0 until bestRows) {
        val count = min(itemsPerRow, n - curIdx)
        if (count <= 0) break
        val rowItems = mutableListOf<PlacedReferenceImage>()
        var curX = 0f
        for (j in 0 until count) {
            val bmp = images[curIdx + j]
            val w = aspectRatios[curIdx + j] * stdH
            rowItems.add(
                PlacedReferenceImage(
                    bitmap = bmp,
                    bounds = Rect(curX, 0f, curX + w, stdH)
                )
            )
            curX += w + spacing
        }
        val thisRowW = curX - spacing
        maxRowWidth = max(maxRowWidth, thisRowW)
        rowPlacedLists.add(rowItems)
        curIdx += count
    }

    val totalHeight = rowPlacedLists.size * stdH + (rowPlacedLists.size - 1) * spacing
    val finalPlaced = mutableListOf<PlacedReferenceImage>()

    // Center each row horizontally and stack vertically centered around (0, 0)
    var curY = -totalHeight / 2f
    for (rowItems in rowPlacedLists) {
        val rowW = if (rowItems.isNotEmpty()) rowItems.last().bounds.right else 0f
        val startX = -rowW / 2f
        for (item in rowItems) {
            finalPlaced.add(
                item.copy(
                    bounds = Rect(
                        left = startX + item.bounds.left,
                        top = curY,
                        right = startX + item.bounds.right,
                        bottom = curY + stdH
                    )
                )
            )
        }
        curY += stdH + spacing
    }

    return finalPlaced to Size(maxRowWidth, totalHeight)
}

private const val MAX_HWUI_REFERENCE_BYTES = 48L * 1024L * 1024L
private const val MAX_HWUI_REFERENCE_EDGE = 4096

private fun isBitmapHwuiSafe(bmp: Bitmap): Boolean {
    if (bmp.isRecycled) return false
    val w = bmp.width
    val h = bmp.height
    if (w <= 0 || h <= 0) return false
    if (w > MAX_HWUI_REFERENCE_EDGE || h > MAX_HWUI_REFERENCE_EDGE) return false
    return bmp.allocationByteCount.toLong() <= MAX_HWUI_REFERENCE_BYTES
}

private fun computeSafeTargetDimensions(srcW: Int, srcH: Int): Pair<Int, Int> {
    if (srcW <= 0 || srcH <= 0) return 1 to 1
    var scale = 1.0
    val maxEdge = maxOf(srcW, srcH).toDouble()
    if (maxEdge > MAX_HWUI_REFERENCE_EDGE) {
        scale = minOf(scale, MAX_HWUI_REFERENCE_EDGE / maxEdge)
    }
    val estBytes = srcW.toDouble() * srcH.toDouble() * 4.0
    if (estBytes * scale * scale > MAX_HWUI_REFERENCE_BYTES) {
        scale = minOf(scale, kotlin.math.sqrt(MAX_HWUI_REFERENCE_BYTES / estBytes))
    }
    val dstW = (srcW * scale).toInt().coerceAtLeast(1)
    val dstH = (srcH * scale).toInt().coerceAtLeast(1)
    return dstW to dstH
}

private fun downsampleToBitmap(src: Bitmap, reuse: Bitmap?): Bitmap? {
    if (src.isRecycled) return reuse
    val srcW = src.width
    val srcH = src.height
    if (srcW <= 0 || srcH <= 0) return reuse
    val (dstW, dstH) = computeSafeTargetDimensions(srcW, srcH)
    val dst = if (reuse != null && !reuse.isRecycled && reuse.width == dstW && reuse.height == dstH) {
        reuse
    } else {
        Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
    }
    dst.eraseColor(android.graphics.Color.TRANSPARENT)
    val canvas = android.graphics.Canvas(dst)
    val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    val srcRect = android.graphics.Rect(0, 0, srcW, srcH)
    val dstRect = android.graphics.Rect(0, 0, dstW, dstH)
    canvas.drawBitmap(src, srcRect, dstRect, paint)
    return dst
}

@Composable
private fun ReferenceImagesView(
    images: List<Bitmap>,
    placedImages: List<PlacedReferenceImage>,
    totalSize: Size,
    zoom: Float,
    rotation: Float,
    panX: Float,
    panY: Float,
    isGrayscale: Boolean,
    isFlipped: Boolean,
    modifier: Modifier = Modifier
) {
    val safeImages by produceState<Map<Bitmap, Bitmap>>(
        initialValue = remember(images) {
            images.filter { isBitmapHwuiSafe(it) }.associateWith { it }
        },
        key1 = images
    ) {
        val immediate = images.filter { isBitmapHwuiSafe(it) }.associateWith { it }.toMutableMap()
        val oversized = images.filter { !it.isRecycled && !isBitmapHwuiSafe(it) }
        if (oversized.isEmpty()) {
            value = immediate
            return@produceState
        }
        value = immediate
        val scaled = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            oversized.mapNotNull { src ->
                downsampleToBitmap(src, null)?.let { src to it }
            }
        }
        scaled.forEach { (k, v) -> immediate[k] = v }
        value = immediate
    }

    val imageBitmaps = remember(safeImages) {
        safeImages.mapValues { (_, safeBmp) -> safeBmp.asImageBitmap() }
    }

    val colorFilter = remember(isGrayscale) {
        if (isGrayscale) {
            ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
        } else {
            null
        }
    }

    Canvas(
        modifier = modifier.fillMaxSize()
    ) {
        val totalW = totalSize.width
        val totalH = totalSize.height
        if (totalW <= 0f || totalH <= 0f) return@Canvas

        val fitScale = min(size.width / totalW, size.height / totalH) * 0.92f
        val finalScale = fitScale * zoom
        val centerX = size.width / 2f + panX
        val centerY = size.height / 2f + panY

        withTransform({
            translate(centerX, centerY)
            rotate(rotation, pivot = Offset.Zero)
            scale(
                scaleX = if (isFlipped) -finalScale else finalScale,
                scaleY = finalScale,
                pivot = Offset.Zero
            )
        }) {
            for (placed in placedImages) {
                val safeBmp = safeImages[placed.bitmap] ?: continue
                if (safeBmp.isRecycled) continue
                val imgBitmap = imageBitmaps[placed.bitmap] ?: continue
                val b = placed.bounds
                withTransform({
                    translate(b.left, b.top)
                    scale(
                        scaleX = b.width / safeBmp.width.toFloat(),
                        scaleY = b.height / safeBmp.height.toFloat(),
                        pivot = Offset.Zero
                    )
                }) {
                    drawImage(
                        image = imgBitmap,
                        colorFilter = colorFilter
                    )
                }
            }
        }
    }
}

@Composable
private fun ReferenceSingleBitmapView(
    bitmap: Bitmap,
    revision: Long,
    zoom: Float,
    rotation: Float,
    panX: Float,
    panY: Float,
    isGrayscale: Boolean,
    isFlipped: Boolean,
    modifier: Modifier = Modifier
) {
    val grayPaint = remember {
        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(
                android.graphics.ColorMatrix().apply { setSaturation(0f) }
            )
        }
    }
    val defaultPaint = remember {
        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    }

    // Ping-pong backing buffers used only when source bitmap exceeds HWUI's ~100MB draw limit.
    val safeRing = remember { arrayOfNulls<Bitmap>(2) }
    var ringIdx by remember { mutableIntStateOf(0) }
    var scaledSnapshot by remember { mutableStateOf<Bitmap?>(null) }

    val directSafe = isBitmapHwuiSafe(bitmap)
    if (!directSafe && !bitmap.isRecycled) {
        LaunchedEffect(bitmap, revision) {
            val nextIdx = (ringIdx + 1) and 1
            val reuse = safeRing[nextIdx]
            val downsampled = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                downsampleToBitmap(bitmap, reuse)
            }
            if (downsampled != null && !downsampled.isRecycled) {
                safeRing[nextIdx] = downsampled
                ringIdx = nextIdx
                scaledSnapshot = downsampled
            }
        }
    }

    val drawBmp = if (directSafe) bitmap else scaledSnapshot

    Canvas(
        modifier = modifier.fillMaxSize()
    ) {
        // Read revision to subscribe to canvas frame updates
        @Suppress("UNUSED_VARIABLE")
        val rev = revision
        val targetBmp = drawBmp
        if (targetBmp == null || targetBmp.isRecycled || !isBitmapHwuiSafe(targetBmp)) return@Canvas
        val bw = targetBmp.width.toFloat()
        val bh = targetBmp.height.toFloat()
        if (bw <= 0f || bh <= 0f) return@Canvas

        val fitScale = min(size.width / bw, size.height / bh) * 0.95f
        val finalScale = fitScale * zoom
        val centerX = size.width / 2f + panX
        val centerY = size.height / 2f + panY

        drawIntoCanvas { canvas ->
            val nativeCanvas = canvas.nativeCanvas
            nativeCanvas.save()
            nativeCanvas.translate(centerX, centerY)
            nativeCanvas.rotate(rotation)
            nativeCanvas.scale(if (isFlipped) -finalScale else finalScale, finalScale)
            nativeCanvas.translate(-bw / 2f, -bh / 2f)
            val paint = if (isGrayscale) grayPaint else defaultPaint
            nativeCanvas.drawBitmap(targetBmp, 0f, 0f, paint)
            nativeCanvas.restore()
        }
    }
}

@Composable
private fun ReferenceSettingsPopup(
    expanded: Boolean,
    vm: PaintViewModel,
    onDismiss: () -> Unit,
    onAddImage: () -> Unit,
    onClearImage: () -> Unit
) {
    val popupState = rememberAnchorPopupState(expanded = expanded)
    if (!popupState.mounted) {
        return
    }

    val density = LocalDensity.current
    val marginPx = with(density) { 8.dp.roundToPx() }
    val marginRightPx = with(density) { 8.dp.roundToPx() }
    val topBarPx = with(density) { DragGripSpec.REFERENCE_TOP_BAR_HEIGHT_DP.dp.roundToPx() }
    val gapPx = with(density) { 4.dp.roundToPx() }
    val gearOffsetFromRightPx = with(density) { 56.dp.roundToPx() }
    val shadowPadHPx = with(density) { PaintingPopupShadowPadH.roundToPx() }
    val shadowPadVPx = with(density) { PaintingPopupShadowPadV.roundToPx() }

    val positionProvider = remember(
        marginPx,
        marginRightPx,
        topBarPx,
        gapPx,
        gearOffsetFromRightPx,
        shadowPadHPx,
        shadowPadVPx,
    ) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val cardW = (popupContentSize.width - shadowPadHPx * 2).coerceAtLeast(1)
                val cardH = (popupContentSize.height - shadowPadVPx * 2).coerceAtLeast(1)
                val maxCardX = (windowSize.width - cardW - marginPx).coerceAtLeast(marginPx)
                val maxCardY = (windowSize.height - cardH - marginPx).coerceAtLeast(marginPx)

                val cardX = (anchorBounds.right - marginRightPx - cardW).coerceIn(marginPx, maxCardX)
                val belowY = anchorBounds.top + topBarPx + gapPx
                val spaceBelow = windowSize.height - (anchorBounds.top + topBarPx) - marginPx
                val spaceAbove = anchorBounds.top - marginPx
                val openBelow = spaceBelow >= cardH + gapPx || spaceBelow >= spaceAbove
                val rawCardY = if (openBelow) belowY else (anchorBounds.top - cardH - gapPx)
                val cardY = rawCardY.coerceIn(marginPx, maxCardY)

                val gearCenterX = anchorBounds.right - gearOffsetFromRightPx
                val pivotX = ((gearCenterX - cardX).toFloat() / cardW.toFloat()).coerceIn(0.08f, 0.92f)
                val pivotY = when {
                    cardY != rawCardY -> ((belowY - cardY).toFloat() / cardH.toFloat()).coerceIn(0.08f, 0.92f)
                    openBelow -> 0f
                    else -> 1f
                }

                popupState.markPositioned(TransformOrigin(pivotX, pivotY), openBelow)
                return IntOffset(
                    (cardX - shadowPadHPx).coerceAtLeast(0),
                    (cardY - shadowPadVPx).coerceAtLeast(0),
                )
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)
    ) {
        FlClashPopupCard(
            state = popupState,
            expanded = expanded,
            targetCornerBase = 16.dp,
            startCornerBase = 8.dp,
            backgroundColor = Morandi.panelHi,
        ) {
            Column(
                modifier = Modifier
                    .width(IntrinsicSize.Max)
                    .widthIn(min = 190.dp, max = 240.dp)
                    .padding(vertical = 4.dp)
            ) {
                ReDropdownMenuItem(
                    text = stringResource(R.string.reference_grayscale),
                    icon = R.drawable.ic_contrast,
                    selected = vm.referenceIsGrayscale,
                    onClick = {
                        vm.referenceIsGrayscale = !vm.referenceIsGrayscale
                        vm.persistReferenceState()
                    },
                )
                ReDropdownMenuItem(
                    text = stringResource(R.string.reference_allow_rotate),
                    icon = R.drawable.ic_rotate_cw,
                    selected = vm.referenceAllowRotation,
                    onClick = { vm.updateReferenceAllowRotation(!vm.referenceAllowRotation) },
                )
                ReDropdownMenuItem(
                    text = stringResource(R.string.reference_flip_h),
                    icon = R.drawable.ic_flip_horizontal,
                    selected = vm.referenceIsFlipped,
                    onClick = {
                        vm.referenceIsFlipped = !vm.referenceIsFlipped
                        vm.persistReferenceState()
                    },
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = Morandi.hairline,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
                ReDropdownMenuItem(
                    text = stringResource(R.string.reference_add_image),
                    icon = R.drawable.ic_image,
                    onClick = onAddImage,
                )
                if (vm.hasLegacyReferenceImages) {
                    ReDropdownMenuItem(
                        text = stringResource(R.string.reference_import_legacy),
                        icon = R.drawable.ic_import,
                        onClick = {
                            vm.importLegacyProjectReferences()
                            onDismiss()
                        },
                    )
                }
                ReDropdownMenuItem(
                    text = stringResource(R.string.reference_clear_image),
                    icon = R.drawable.ic_trash,
                    isDestructive = true,
                    onClick = onClearImage,
                )
            }
        }
    }
}

@Composable
private fun ReferenceColorLoupe(
    samplePos: Offset,
    viewportSize: IntSize,
    initialColor: Color,
    currentColor: Color,
    modifier: Modifier = Modifier,
    loupeStyle: EyedropperLoupeStyle = EyedropperLoupeStyle.CENTERED,
) {
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .zIndex(10f)
    ) {
        val outerRadius = 40.dp.toPx()
        val innerRadius = 24.dp.toPx()
        val ringThickness = outerRadius - innerRadius
        val ringRadius = (outerRadius + innerRadius) / 2f

        val isCentered = loupeStyle == EyedropperLoupeStyle.CENTERED
        val loupeCenter = if (isCentered) {
            samplePos
        } else {
            var loupeY = samplePos.y - 65.dp.toPx()
            if (loupeY - outerRadius < 8.dp.toPx()) {
                loupeY = samplePos.y + 65.dp.toPx()
            }

            val minX = outerRadius + 8.dp.toPx()
            val maxX = (viewportSize.width - outerRadius - 8.dp.toPx()).coerceAtLeast(minX)
            val minY = outerRadius + 8.dp.toPx()
            val maxY = (viewportSize.height - outerRadius - 8.dp.toPx()).coerceAtLeast(minY)
            Offset(samplePos.x.coerceIn(minX, maxX), loupeY.coerceIn(minY, maxY))
        }

        // Outer edge drop shadow (hollow stroke so inner hole stays 100% clear)
        drawCircle(
            color = Color.Black.copy(alpha = 0.18f),
            radius = outerRadius + 1.5.dp.toPx(),
            center = loupeCenter,
            style = Stroke(width = 3.dp.toPx()),
        )

        // Top half ring: Reference / Previous color
        drawArc(
            color = initialColor,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(loupeCenter.x - ringRadius, loupeCenter.y - ringRadius),
            size = Size(ringRadius * 2, ringRadius * 2),
            style = Stroke(width = ringThickness)
        )

        // Bottom half ring: Current sampled color
        drawArc(
            color = currentColor,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(loupeCenter.x - ringRadius, loupeCenter.y - ringRadius),
            size = Size(ringRadius * 2, ringRadius * 2),
            style = Stroke(width = ringThickness)
        )

        // Outer border line
        drawCircle(
            color = Color.Black.copy(alpha = 0.5f),
            radius = outerRadius,
            center = loupeCenter,
            style = Stroke(width = 1.5.dp.toPx())
        )
        // Inner border line
        drawCircle(
            color = Color.Black.copy(alpha = 0.5f),
            radius = innerRadius,
            center = loupeCenter,
            style = Stroke(width = 1.5.dp.toPx())
        )

        if (isCentered) {
            val useDark = shouldUseDarkEyedropperCrosshair(
                currentColor.red,
                currentColor.green,
                currentColor.blue,
                currentColor.alpha,
            )
            val crosshairColor = if (useDark) {
                Color.Black.copy(alpha = 0.85f)
            } else {
                Color.White.copy(alpha = 0.92f)
            }
            val crossLen = 6.5.dp.toPx()
            val strokeW = 1.5.dp.toPx()
            drawLine(
                color = crosshairColor,
                start = Offset(loupeCenter.x - crossLen, loupeCenter.y),
                end = Offset(loupeCenter.x + crossLen, loupeCenter.y),
                strokeWidth = strokeW,
            )
            drawLine(
                color = crosshairColor,
                start = Offset(loupeCenter.x, loupeCenter.y - crossLen),
                end = Offset(loupeCenter.x, loupeCenter.y + crossLen),
                strokeWidth = strokeW,
            )
        } else {
            // Crosshair at the target touch point
            val crossLen = 12.dp.toPx()
            drawLine(
                color = Color.Black.copy(alpha = 0.5f),
                start = Offset(samplePos.x - crossLen, samplePos.y),
                end = Offset(samplePos.x + crossLen, samplePos.y),
                strokeWidth = 3.dp.toPx()
            )
            drawLine(
                color = Color.White,
                start = Offset(samplePos.x - crossLen, samplePos.y),
                end = Offset(samplePos.x + crossLen, samplePos.y),
                strokeWidth = 1.5.dp.toPx()
            )
            drawLine(
                color = Color.Black.copy(alpha = 0.5f),
                start = Offset(samplePos.x, samplePos.y - crossLen),
                end = Offset(samplePos.x, samplePos.y + crossLen),
                strokeWidth = 3.dp.toPx()
            )
            drawLine(
                color = Color.White,
                start = Offset(samplePos.x, samplePos.y - crossLen),
                end = Offset(samplePos.x, samplePos.y + crossLen),
                strokeWidth = 1.5.dp.toPx()
            )
        }
    }
}

internal fun colorToHex(color: Color): String {
    val r = (color.red * 255f).roundToInt().coerceIn(0, 255)
    val g = (color.green * 255f).roundToInt().coerceIn(0, 255)
    val b = (color.blue * 255f).roundToInt().coerceIn(0, 255)
    return String.format("#%02X%02X%02X", r, g, b)
}

internal fun toGrayscale(pixel: Int): Color {
    val a = (pixel ushr 24 and 0xFF) / 255f
    val r = (pixel ushr 16 and 0xFF) / 255f
    val g = (pixel ushr 8 and 0xFF) / 255f
    val b = (pixel and 0xFF) / 255f
    val gray = (0.213f * r + 0.715f * g + 0.072f * b).coerceIn(0f, 1f)
    return Color(gray, gray, gray, a)
}

private fun sampleReferenceColor(
    touchPos: Offset,
    viewportW: Float,
    viewportH: Float,
    zoom: Float,
    rotation: Float,
    panX: Float,
    panY: Float,
    isFlipped: Boolean,
    isGrayscale: Boolean,
    activeTab: Int,
    placedImages: List<PlacedReferenceImage>,
    totalSize: Size,
    canvasBitmap: Bitmap?
): Color? {
    if (viewportW <= 0f || viewportH <= 0f) return null
    val centerX = viewportW / 2f + panX
    val centerY = viewportH / 2f + panY
    val dx = touchPos.x - centerX
    val dy = touchPos.y - centerY

    val rad = Math.toRadians(-rotation.toDouble())
    val cosR = kotlin.math.cos(rad).toFloat()
    val sinR = kotlin.math.sin(rad).toFloat()
    val rx = dx * cosR - dy * sinR
    val ry = dx * sinR + dy * cosR

    if (activeTab == 0) {
        val totalW = totalSize.width
        val totalH = totalSize.height
        if (totalW <= 0f || totalH <= 0f || placedImages.isEmpty()) return null

        val fitScale = min(viewportW / totalW, viewportH / totalH) * 0.92f
        val finalScale = fitScale * zoom
        if (finalScale <= 0f) return null

        val sx = if (isFlipped) -finalScale else finalScale
        val sy = finalScale
        val worldX = rx / sx
        val worldY = ry / sy

        for (placed in placedImages) {
            val b = placed.bounds
            if (worldX >= b.left && worldX < b.right && worldY >= b.top && worldY < b.bottom) {
                val bmp = placed.bitmap
                if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) continue
                val u = (worldX - b.left) / b.width
                val v = (worldY - b.top) / b.height
                val ix = (u * bmp.width).toInt().coerceIn(0, bmp.width - 1)
                val iy = (v * bmp.height).toInt().coerceIn(0, bmp.height - 1)
                val pixel = bmp.getPixel(ix, iy)
                return if (isGrayscale) toGrayscale(pixel) else Color(pixel)
            }
        }
        return null
    } else {
        val bmp = canvasBitmap ?: return null
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return null
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        if (bw <= 0f || bh <= 0f) return null

        val fitScale = min(viewportW / bw, viewportH / bh) * 0.95f
        val finalScale = fitScale * zoom
        if (finalScale <= 0f) return null

        val sx = if (isFlipped) -finalScale else finalScale
        val sy = finalScale
        val worldX = rx / sx + bw / 2f
        val worldY = ry / sy + bh / 2f

        val ix = worldX.toInt()
        val iy = worldY.toInt()
        if (ix in 0 until bmp.width && iy in 0 until bmp.height) {
            val pixel = bmp.getPixel(ix, iy)
            return if (isGrayscale) toGrayscale(pixel) else Color(pixel)
        }
        return null
    }
}
