// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.geometry.isSpecified
import com.reverie.paint.model.CanvasDecorGeometry
import com.reverie.paint.model.CanvasEditAction
import com.reverie.paint.model.DragAction
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.QuickShapeViewportGesture
import com.reverie.paint.model.computeEyedropperOffsetXDp
import com.reverie.paint.model.computeEyedropperOffsetYDp
import com.reverie.paint.studio.home.canvasBackdrop
import com.reverie.paint.studio.home.rememberCanvasGrid
import kotlinx.coroutines.delay
import top.reverienook.revo.ui.RevoTheme
import kotlin.time.TimeSource

/** AWT mouse events have no pressure channel, even if their placeholder pressure varies. */
internal fun PointerInputChange.canvasPressure(): Float =
    if (type == PointerType.Mouse) 1f else pressure.takeIf { it.isFinite() }?.coerceIn(.01f, 1f) ?: 1f

/** A tile includes a one-pixel sampling border at interior edges for smooth fractional zoom. */
class DisplayTile(
    val bitmap: ImageBitmap,
    val origin: IntOffset,
    val bounds: Rect,
) {
    internal var linearPaint: Paint? = null
}

internal expect fun DisplayTile.linearSamplingPaint(): Paint?

// Smooth clips at internal edges leave translucent seams. Use the platform's hard clip.
internal expect fun androidx.compose.ui.graphics.Canvas.clipDisplayTile(bounds: Rect)

/** Tiles are borrowed only while recording a draw. Hosts can then retire obsolete image handles. */
typealias TileRenderer = DrawScope.(FilterQuality) -> Unit

interface CanvasInput {
    /** Smoothed pressure and tilt for the currently active stroke. */
    val cursorPressure: Float get() = 1f
    val cursorTilt: PenTilt get() = PenTilt.Upright
    /** The live enclosure belongs to the captured gesture, independently of the selected tool. */
    val enclosePreview: FreehandPath? get() = null
    fun down(
        x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long = 0L,
        density: Float = 1f, isStylus: Boolean = false, tilt: PenTilt = PenTilt.Upright,
    )
    fun longPressPick(x: Float, y: Float) = down(x, y, 1f, StudioTool.Picker)
    /** A drop is one fill transaction, independent of the currently selected tool and any held stroke. */
    fun dropColor(x: Int, y: Int) {}
    fun selectLayerAtPoint(anchor: Offset, x: Float, y: Float) {}
    fun canvasEditCapabilities(result: (available: Boolean, capabilities: Int) -> Unit) = result(false, 0)
    fun move(
        x: Float, y: Float, pressure: Float, time: Long = 0L, isStylus: Boolean = false,
        tilt: PenTilt = PenTilt.Upright,
    )
    fun up()
    /** Finish immediately. Only hosts that can safely retract this exact tap opt in. */
    fun upForDoubleTap(): CanvasTap? {
        up()
        return null
    }
    fun cancel()
}

@Composable
internal fun Modifier.studioCanvasBackdrop(state: StudioState): Modifier {
    val display = state.appearance.canvasDisplay
    val background = state.appearance.canvasBackground ?: if (state.dark) Color(0xff242428) else Color(0xffe0e0e4)
    val grid = rememberCanvasGrid(background, display.grid, display.opacity, display.sizeDp)
    return canvasBackdrop(background, grid)
}

/** The overlay follows the live canvas across dock moves and density changes. */
sealed class StudioCanvasEdit(val preview: () -> ImageBitmap?) {
    internal var canvasOrigin by mutableStateOf(Offset.Unspecified)
}

@Composable
fun StudioCanvas(
    state: StudioState,
    input: CanvasInput,
    tiles: TileRenderer,
    modifier: Modifier = Modifier,
    hiddenPointer: PointerIcon = PointerIcon.Default,
    edit: StudioCanvasEdit? = null,
    onMenuAction: (CanvasEditAction) -> Unit = {},
    onCommand: (Command) -> Unit = {},
) {
    val execute = rememberUpdatedState(onCommand)
    val menuAction = rememberUpdatedState(onMenuAction)
    val tablet = if (edit == null) rememberTabletPressureSource() else null
    val viewport = state.viewport
    val width = state.document.width
    val height = state.document.height
    var area by remember { mutableStateOf(IntSize.Zero) }
    val brushCursor = remember(state, input) { StudioBrushCursor() }
    val focused = LocalWindowInfo.current.isWindowFocused
    val display = state.appearance.canvasDisplay
    val pixelGrid = remember { StudioPixelGrid() }
    val guides = remember(state.guides, width, height) { StudioGuideLines(state.guides, width, height) }
    val drag = state.keyboard.drag.action
    val cursorTool = drag.canvasTool ?: state.tool
    val hand = cursorTool == StudioTool.Hand
    val text = state.typography
    val placeholder = rememberStudioTextPlaceholder(text.config.takeIf { text.active }, state.brushOpacity)
    SideEffect { text.placeholderSize = placeholder?.size ?: IntSize.Zero }
    val measureText = if (state.tool == StudioTool.Measure) rememberTextMeasurer(cacheSize = 2) else null
    val loupeLabel = rememberLoupeLabel(state.sampling.picker)
    val enclosure = input.enclosePreview?.takeIf { edit == null && it.document === state.document }
    val selectionOverlay = rememberSelectionOverlay(state, edit is StudioCanvasTransform, enclosure != null)
    // Confirm the seed immediately, even when the worker has not yet returned a contour.
    val wandFlash = remember(state, input) { mutableStateOf<Offset?>(null) }
    wandFlash.value?.let { seed ->
        LaunchedEffect(wandFlash, seed) {
            delay(450)
            wandFlash.value = null
        }
    }
    val gradientStops = remember(state) {
        derivedStateOf {
            val gradient = state.gradient
            gradientDisplayStops(gradient.effectiveStops(state), gradient.reverse)
        }
    }
    val camera = rememberCameraGuide(state.animation, width, height)
    val shift = if (edit == null && state.flipbook.display.solo == null) rememberShiftTrace(state) else null
    val accent = RevoTheme.colors.accent
    val panelColor = RevoTheme.colors.panel
    val flash = rememberStudioLayerFlash(state, accent)
    ObserveGradientStyle(state)
    if (state.lasso.active) SideEffect { state.lasso.invalidateIfChanged(state.document) }
    val options = state.appearance.cursor
    val drawing = cursorTool.usesBrushCursor && !state.busy && !state.quickShape.active
    val cursor = when {
        drag == DragAction.ROTATE -> PointerIcon.Crosshair
        hand -> PointerIcon.Hand
        !drawing -> PointerIcon.Crosshair
        options.style == 4 || !brushCursor.visible(options, cursorTool) -> PointerIcon.Default
        else -> hiddenPointer
    }
    LaunchedEffect(width, height, display.fitToEdges) {
        viewport.resize(area.width, area.height, width, height, display.fitToEdges)
    }
    LaunchedEffect(focused) {
        if (!focused) {
            brushCursor.clear()
            state.cancelSelectionTolerance()
            input.cancel()
            // Cancel the captured stroke before returning from a temporarily held tool.
            state.keyboard.cancel()
        }
    }
    Canvas(
        modifier.fillMaxSize().clipToBounds()
            .transformOutline(viewport, edit)
            .studioCanvasBackdrop(state)
            .onGloballyPositioned {
                state.panelEvasion.origin = it.positionInRoot()
                state.layerHit.origin = it.positionInWindow()
                edit?.canvasOrigin = state.panelEvasion.origin
            }
            .onSizeChanged {
                area = it
                viewport.resize(it.width, it.height, state.document.width, state.document.height, display.fitToEdges)
            }
            .then(
                if (edit == null) {
                    Modifier.pointerHoverIcon(cursor).canvasInput(
                        state, input, brushCursor, wandFlash, execute, menuAction, tablet,
                    )
                } else Modifier,
            ),
    ) {
        if (width <= 0 || height <= 0) return@Canvas
        val view = viewport.view
        val scale = viewport.scale
        withTransform({
            translate(center.x + view.panX, center.y + view.panY)
            rotate(view.rotation, Offset.Zero)
            scale(if (viewport.mirrored) -scale else scale, if (viewport.flippedY) -scale else scale, Offset.Zero)
            translate(-width * .5f, -height * .5f)
        }) {
            val filtered = CanvasDecorGeometry.shouldFilterBitmap(scale, state.appearance.magnificationInterpolation)
            val quality = if (filtered) FilterQuality.Low else FilterQuality.None
            // Clipboard pixels are absent from the live tiles even before moving or after reset.
            val identity = edit is StudioCanvasTransform && !edit.clipboard && edit.draft.value.unchanged
            val image = when {
                identity -> null
                edit != null -> edit.preview()
                text.active -> text.preview()
                else -> null
            }
            if (image == null) {
                tiles(quality)
            } else {
                // Use the same sampling as the live tiles for a full-resolution projection.
                val sampling = if (image.width == width && image.height == height) quality else FilterQuality.Low
                // A rotated image otherwise antialiases past the hard perimeter of the live tiles.
                val canvas = drawContext.canvas
                canvas.save()
                try {
                    canvas.clipDisplayTile(Rect(0f, 0f, width.toFloat(), height.toFloat()))
                    drawImage(image, dstSize = IntSize(width, height), filterQuality = sampling)
                } finally {
                    canvas.restore()
                }
            }
            // The alignment lives above the painting, never in the tiles sampled by a picker or an export.
            shift?.draw(this, state.animation.shiftTrace, scale)
            // Keep the same document-space overlays on the live tiles and the filter's compare frame.
            if (CanvasDecorGeometry.pixelGridDrawn(state.appearance.pixelGridEnabled, scale)) {
                pixelGrid.draw(drawContext.canvas, viewport, width, height)
            }
            if (flash != null) state.layerFlash.image?.let { mask ->
                flash.draw(this, mask, IntOffset.Zero, IntSize(width, height))
            }
            if (edit == null) {
                wandFlash.value?.let { seed ->
                    drawCircle(Color.White.copy(alpha = .85f), 6.dp.toPx(), seed, style = Stroke(3.dp.toPx()))
                }
                drawShapeOverlay(state, accent, panelColor)
                text.box(density, scale)?.let { box ->
                    drawStudioTextOverlay(box, text.guides, IntSize(width, height), accent, placeholder)
                }
                val gradient = state.gradientDraft
                if (gradient.active) {
                    drawPaintingGradientHandles(
                        gradient.start, gradient.end, gradientStops.value, gradient.handle, scale, accent,
                    )
                }
            }
            selectionOverlay?.draw(this, state, enclosure?.outline(), accent)
            guides.draw(this, scale, accent, state.guidePanelOpen)
            if (edit == null && state.vectorGesture.active) {
                state.vectorGesture.draw(this, state.document.current, scale, accent)
            }
        }
        camera?.draw(this, viewport, accent)
        if (edit != null) return@Canvas
        if (state.quickShape.active) drawQuickShapeHandles(state, accent, panelColor)
        if (measureText != null && state.measure.start.isSpecified) {
            val measure = state.measure
            val a = viewport.docToScreen(measure.start)
            val b = viewport.docToScreen(measure.end)
            drawMeasureSegment(a, b, measure.width, 1f)
            drawMeasureBadge(measure, b, measureText)
        }
        val sampler = state.sampling
        val picked = sampler.picked
        if (picked != null && sampler.samplePoint.isSpecified) {
            drawColorLoupe(
                sampler.samplePoint, state.color, picked, sampleLayersMode = sampler.picker,
                modeLabel = loupeLabel, loupeStyle = sampler.loupe,
            )
        } else if (drawing) drawBrushCursor(state, brushCursor, options, scale)
    }
}

fun DrawScope.drawDisplayTiles(frame: List<DisplayTile>, sampling: FilterQuality) {
    val linear = sampling == FilterQuality.Low && frame.size > 1
    var right = 0f
    var bottom = 0f
    if (linear) for (i in frame.indices) {
        val bounds = frame[i].bounds
        right = maxOf(right, bounds.right)
        bottom = maxOf(bottom, bounds.bottom)
    }
    for (i in frame.indices) {
        val tile = frame[i]
        val canvas = drawContext.canvas
        canvas.save()
        try {
            canvas.clipDisplayTile(tile.bounds)
            val paint = if (linear) tile.linearSamplingPaint() else null
            // The one-pixel sampling border can shrink below half a screen pixel. Anti-alias only the
            // document perimeter. The hard clip assigns each interior pixel to exactly one tile.
            if (paint != null) canvas.drawRect(0f, 0f, right, bottom, paint)
            else drawImage(tile.bitmap, dstOffset = tile.origin, filterQuality = sampling)
        } finally {
            canvas.restore()
        }
    }
}

private val StudioTool.usesBrushCursor get() = freehand || this == StudioTool.Liquify

@Composable
internal fun rememberChecker(): Brush {
    val side = with(LocalDensity.current) { 10.dp.roundToPx().coerceAtLeast(1) }
    return remember(side) {
        val image = ImageBitmap(side * 2, side * 2)
        val unit = side.toFloat()
        val canvas = androidx.compose.ui.graphics.Canvas(image)
        val paint = Paint().apply { color = Color.White }
        canvas.drawRect(0f, 0f, unit * 2, unit * 2, paint)
        paint.color = Color(0xffd7d9dc)
        canvas.drawRect(0f, 0f, unit, unit, paint)
        canvas.drawRect(unit, unit, unit * 2, unit * 2, paint)
        ShaderBrush(ImageShader(image, TileMode.Repeated, TileMode.Repeated))
    }
}

private enum class Gesture {
    None, Captured, MenuSlide, Finger, Pan, Align, Rotate, HoldRotate, Zoom, Size, Guide, Pending, Draw,
}

/** Keep only the original sample. Crossing the screen-space slop starts the stroke at that point. */
internal class PendingCanvasPress(
    val point: Offset, private val tool: StudioTool, private val pressure: Float, val time: Long,
    private val density: Float, sampling: StudioSampling,
) {
    private val start = TimeSource.Monotonic.markNow()
    val action = sampling.longPressAction
    private val delay = sampling.longPressDelayMs
    private val slop = sampling.longPressSlopDp * density
    val remaining get() = delay - start.elapsedNow().inWholeMilliseconds
    fun moved(to: Offset) = (to - point).getDistanceSquared() > slop * slop
    fun draw(
        input: CanvasInput, doc: FloatArray, penPressure: Float? = null,
        isStylus: Boolean = false, tilt: PenTilt = PenTilt.Upright, eraser: Boolean = false,
    ) = input.down(
        doc[0], doc[1], penPressure ?: pressure, if (eraser) StudioTool.Eraser else tool,
        time, density, isStylus, tilt,
    )
}

private fun StudioState.canHoldPen() = when (sampling.longPressAction) {
    CanvasLongPress.Eyedropper -> penModeStylusEyedropperEnabled
    CanvasLongPress.RotateHold -> true
    else -> false
}

private fun StudioSampling.pickerOffset(density: Float) = Offset(
    computeEyedropperOffsetXDp(offset) * density,
    computeEyedropperOffsetYDp(offset, loupe) * density,
)

private fun Modifier.canvasInput(
    state: StudioState, input: CanvasInput, cursor: StudioBrushCursor, wandFlash: MutableState<Offset?>,
    execute: State<(Command) -> Unit>, menuAction: State<(CanvasEditAction) -> Unit>, source: TabletPressureSource?,
): Modifier =
    pointerInput(state, input, source) {
        val doc = FloatArray(2)
        val viewport = state.viewport
        var gesture = Gesture.None
        var rotation: CanvasRotationDrag? = null
        var holdRotation: CanvasHoldRotation? = null
        var zoom: CanvasZoomDrag? = null
        var guide: StudioGuideDrag? = null
        var pointer = PointerId(-1)
        var last = Offset.Zero
        var pressure = 1f
        val tablet = TabletStroke(source)
        val motion = if (source != null) TabletMotionCanvas(state, input) else null
        var adjusting = false
        var wandSeed: Offset? = null
        val taps = state.keyboard.taps
        val pinch = QuickShapeViewportGesture()
        var navigatingShape = false
        var navigation: CanvasPinch? = null
        var alignment: ShiftTraceDrag? = null
        val multiTap = state.keyboard.multiTap
        var pickOffset = Offset.Unspecified
        var longPicking = false
        fun mapPoint(point: Offset) {
            val sample = if (pickOffset.isSpecified) (point + pickOffset).also { state.sampling.samplePoint = it }
            else point
            viewport.screenToDoc(sample.x, sample.y, doc)
        }
        fun cancelDraw() {
            taps.cancel()
            guide = null
            longPicking = false
            if (gesture != Gesture.Draw) return
            if (adjusting) state.cancelSelectionTolerance()
            input.cancel()
        }
        try {
            awaitPointerEventScope {
                while (true) {
                    val pending = state.keyboard.pendingPress
                    if (gesture == Gesture.Pending && pending == null) {
                        gesture = Gesture.None
                        cursor.clear()
                    }
                    val hold = multiTap.hold
                    val wait = pending?.remaining ?: hold?.remaining
                    val event = if (wait == null) awaitPointerEvent()
                    else withTimeoutOrNull(wait) { awaitPointerEvent() }
                    if (event == null) {
                        if (hold != null) {
                            multiTap.fireHold(hold, input, execute.value)
                            continue
                        }
                        // A pen starts drawing immediately. Disarming its timer must not lose the stroke.
                        if (gesture == Gesture.Draw && pending != null && state.keyboard.pendingPress === pending &&
                            (!state.canHoldPen() || pending.action != state.sampling.longPressAction ||
                                state.quickShape.active)
                        ) {
                            state.keyboard.pendingPress = null
                            continue
                        }
                        // Escape or focus loss may have released the capture while the pointer was still.
                        if (pending == null || state.keyboard.pendingPress !== pending || state.busy ||
                            pending.action != state.sampling.longPressAction ||
                            gesture == Gesture.Finger && state.touchDisabled
                        ) {
                            state.keyboard.cancel()
                            gesture = Gesture.None
                            cursor.clear()
                            continue
                        }
                        state.keyboard.pendingPress = null
                        taps.cancel()
                        // Queue cancellation before sampling so the picker never sees the pen's own dab.
                        if (gesture == Gesture.Draw) input.cancel()
                        if (pending.action == CanvasLongPress.QuickMenu) {
                            gesture = Gesture.Captured
                            cursor.clear()
                            state.openCanvasMenu(input, pending.point)
                            continue
                        }
                        if (pending.action == CanvasLongPress.SelectLayer) {
                            gesture = Gesture.Captured
                            cursor.clear()
                            state.pickAtCanvasPoint(input, pending.point)
                            continue
                        }
                        if (pending.action == CanvasLongPress.RotateHold) {
                            holdRotation = CanvasHoldRotation(viewport, pending.point, pending.time, density, longPress = true)
                            gesture = Gesture.HoldRotate
                            cursor.clear()
                            continue
                        }
                        pickOffset = state.sampling.pickerOffset(density)
                        mapPoint(pending.point)
                        input.longPressPick(doc[0], doc[1])
                        longPicking = true
                        gesture = Gesture.Draw
                        continue
                    }
                    if (state.busy || event.changes.any { it.type != PointerType.Touch || it.isConsumed }) {
                        multiTap.cancel()
                    }
                    if (state.touchDisabled && event.changes.all { it.type == PointerType.Touch }) {
                        if (gesture != Gesture.None) {
                            cancelDraw()
                            state.keyboard.cancel()
                            gesture = Gesture.None
                        }
                        navigation = null
                        event.changes.forEach { it.consume() }
                        continue
                    }
                    if (gesture == Gesture.MenuSlide) {
                        val menu = state.canvasMenu
                        val touch = event.changes.singleOrNull()
                        if (touch == null || touch.id != pointer || touch.type != PointerType.Touch ||
                            touch.isConsumed || !touch.position.isFinite || !menu.sliding ||
                            !state.keyboard.contact || state.busy
                        ) {
                            menu.cancelSlide()
                            state.keyboard.up()
                            gesture = Gesture.None
                            // Let another finger start navigation or a pen take over below.
                        } else {
                            val delta = touch.position - last
                            if (touch.pressed) {
                                menu.slide(delta, density)
                            } else {
                                gesture = Gesture.None
                                state.keyboard.up()
                                menu.endSlide(delta, density)?.let(menuAction.value)
                            }
                            touch.consume()
                            continue
                        }
                    }
                    if (gesture == Gesture.Captured) {
                        if (event.changes.none { it.pressed } || !state.keyboard.contact) {
                            gesture = Gesture.None
                            state.keyboard.up()
                        }
                        event.changes.forEach { it.consume() }
                        continue
                    }
                    val draft = state.quickShape
                    if (draft.stage == ShapeStage.Editing || navigatingShape) {
                        val first = event.changes.firstOrNull { it.pressed }
                        val second = event.changes.firstOrNull { it.pressed && it.id != first?.id }
                        if (first != null && second != null && draft.active) {
                            draft.interruptEdit()
                            navigatingShape = true
                            val view = viewport.view
                            if (pinch.update(
                                    first.id.value, first.position.x, first.position.y,
                                    second.id.value, second.position.x, second.position.y,
                                    viewport.width, viewport.height, view.zoom, view.panX, view.panY, viewport.locked,
                                )
                            ) viewport.applyShapeGesture(pinch)
                        } else pinch.reset()
                        if (navigatingShape) {
                            if (first == null) {
                                navigatingShape = false
                                if (gesture == Gesture.Draw && draft.active) input.up()
                                gesture = Gesture.None
                                state.keyboard.up()
                                cursor.clear()
                            }
                            event.changes.forEach { it.consume() }
                            continue
                        }
                    }
                    if ((gesture == Gesture.Rotate || gesture == Gesture.HoldRotate ||
                            gesture == Gesture.Pan || gesture == Gesture.Align || gesture == Gesture.Zoom ||
                            gesture == Gesture.Guide || gesture == Gesture.Size) &&
                        !state.keyboard.contact
                    ) {
                        guide = null
                        gesture = Gesture.None
                        rotation = null
                        zoom = null
                    }
                    // Discard a palm's pending brush press or tolerance preview before routing the same down to the pen.
                    val penTakesTouch = (gesture == Gesture.Pending || gesture == Gesture.Draw && adjusting) &&
                        event.changes.size > 1 &&
                        event.changes.any { it.id == pointer && it.type == PointerType.Touch } &&
                        event.changes.any {
                            (it.type == PointerType.Stylus || it.type == PointerType.Eraser) && it.changedToDown()
                        }
                    if (penTakesTouch || gesture == Gesture.Finger && (!state.keyboard.contact ||
                            event.changes.any { it.type != PointerType.Touch && it.pressed })
                    ) {
                        cancelDraw()
                        state.keyboard.up()
                        gesture = Gesture.None
                        cursor.clear()
                    }
                    // Quick shapes own their second-finger actions. A pen can reclaim the
                    // canvas mid-pinch, and palm contacts must not take it back from the pen.
                    val touches = (navigation != null || event.changes.size >= 2) &&
                        event.changes.all { it.type == PointerType.Touch }
                    if (!touches || draft.active) {
                        navigation = null
                        if (draft.active || event.changes.none { it.pressed }) multiTap.cancel()
                    } else if (navigation != null || !state.busy && event.changes.count { it.pressed } >= 2) {
                        if (navigation == null) {
                            val shiftPinch = state.shiftGesture()
                            val canTap = shiftPinch == null && event.changes.any { it.changedToDown() } &&
                                !state.typography.active && !state.gradientDraft.active && !state.lasso.active &&
                                !longPicking && gesture != Gesture.HoldRotate && gesture != Gesture.Guide
                            cancelDraw()
                            state.keyboard.cancel(keepMultiTap = canTap)
                            multiTap.begin(state.sampling.multiFinger.takeIf { canTap })
                            cursor.clear()
                            gesture = Gesture.None
                            rotation = null
                            holdRotation = null
                            zoom = null
                            navigation = CanvasPinch(shiftPinch)
                        }
                        // Capture through the last lift. A surviving finger must not restart the stroke.
                        val action = multiTap.update(event, density, state.sampling.multiFinger)
                        if (event.changes.none { it.pressed } || event.changes.any { it.isConsumed || !it.position.isFinite }) {
                            navigation = null
                        } else if (!multiTap.captured) {
                            navigation?.move(
                                event, viewport, state.appearance.gestures, density, multiTap.awaitingPairMotion,
                            )
                        }
                        event.changes.forEach { it.consume() }
                        if (action != null) state.dispatchCanvasTap(action, input, execute.value)
                        continue
                    }
                    // A second contact cancels the gesture even if it lifts before the first.
                    if ((gesture == Gesture.HoldRotate || gesture == Gesture.Zoom ||
                            gesture == Gesture.Guide || gesture == Gesture.Size ||
                            gesture == Gesture.Pending ||
                            gesture == Gesture.Draw && (longPicking || input.enclosePreview != null)) &&
                        event.changes.any { it.id != pointer && it.pressed }
                    ) {
                        cancelDraw()
                        state.keyboard.cancel()
                        gesture = Gesture.None
                        cursor.clear()
                        continue
                    }
                    val change = when {
                        gesture != Gesture.None -> event.changes.firstOrNull { it.id == pointer }
                        event.changes.size <= 1 -> event.changes.firstOrNull()
                        else -> event.changes.firstOrNull { it.type != PointerType.Touch && it.pressed }
                            ?: event.changes.firstOrNull()
                    }
                    if (change == null) continue
                    val point = change.position
                    if (!point.isFinite || change.isConsumed || state.busy) {
                        viewport.shortcutZoom.leave()
                        state.keyboard.drag.pointer = Offset.Unspecified
                        cursor.clear()
                        cancelDraw()
                        if (gesture != Gesture.None) state.keyboard.cancel()
                        gesture = Gesture.None
                        continue
                    }
                    // Captured moves and releases can follow Exit. Keep their raw samples for the stroke only.
                    val outside = event.type == PointerEventType.Exit ||
                        point.x < 0f || point.y < 0f || point.x >= size.width || point.y >= size.height
                    if (outside) cursor.leave()
                    else cursor.moveTo(point, viewport, change.changedToDown() || event.type == PointerEventType.Enter)
                    state.keyboard.drag.pointer = cursor.position
                    // Keep the raw canvas position independent of the brush cursor and picker offsets.
                    when {
                        outside -> viewport.shortcutZoom.leave()
                        !change.pressed && change.type == PointerType.Mouse ->
                            state.keyboard.zoomPoint(point.x, point.y)
                        !change.pressed && (change.type == PointerType.Stylus || change.type == PointerType.Eraser) ->
                            state.keyboard.zoomPoint(point.x, point.y, lifted = change.changedToUp())
                    }
                    if (event.type == PointerEventType.Scroll) {
                        taps.cancel()
                        val scroll = change.scrollDelta.y
                        if (gesture == Gesture.None) {
                            val keys = event.keyboardModifiers
                            val modified = keys.isAltPressed || keys.isCtrlPressed || keys.isMetaPressed
                            val target = if (modified) null else state.shiftGesture()
                            if (target == null) {
                                viewport.scroll(scroll, state.appearance.gestures.wheelPercent, point.x, point.y)
                            } else target.wheel(scroll, rotate = keys.isShiftPressed)
                        }
                        change.consume()
                        continue
                    }
                    if (change.pressed) {
                        val wasPen = tablet.active && change.previousPressed
                        pressure = tablet.pressure(
                            change, event, state.tool.usesBrushCursor, pending = gesture == Gesture.Pending,
                        )
                        if (tablet.active && !wasPen) taps.cancel()
                    }
                    val eraser = tablet.isEraser(change)
                    cursor.eraser = eraser
                    if (change.changedToDown()) {
                        state.layerFlash.cancel()
                        val pickingLayer = state.layerHit.waiting
                        state.layerHit.cancelRequest()
                        if (pickingLayer) {
                            taps.cancel()
                            state.actions.message = null
                            state.keyboard.down(state.tool)
                            cursor.clear()
                            gesture = Gesture.Captured
                            state.pickAtCanvasPoint(input, point)
                            change.consume()
                            continue
                        }
                        pointer = change.id
                        last = point
                        val keys = event.keyboardModifiers
                        val primary = !draft.active && !event.buttons.isTertiaryPressed &&
                            !event.buttons.isSecondaryPressed &&
                            (change.type != PointerType.Mouse || event.buttons.isPrimaryPressed)
                        val action = if (primary) state.keyboard.drag.onPress(
                            keys.isAltPressed, keys.isCtrlPressed || keys.isMetaPressed, keys.isShiftPressed,
                        ) else DragAction.OFF
                        if (action == DragAction.SIZE) {
                            taps.cancel()
                            if (event.changes.any { it.id != pointer && it.pressed }) continue
                            state.keyboard.beginSizeDrag(point.x, density)
                            gesture = Gesture.Size
                            cursor.clear()
                            change.consume()
                            continue
                        }
                        val tool = action.canvasTool ?: when {
                            event.buttons.isTertiaryPressed -> StudioTool.Hand
                            state.quickShape.active -> StudioTool.Brush
                            event.buttons.isSecondaryPressed -> StudioTool.Picker
                            eraser -> StudioTool.Eraser
                            else -> state.tool
                        }
                        if ((tool == StudioTool.EncloseFill || tool == StudioTool.Zoom ||
                                action == DragAction.ROTATE) &&
                            event.changes.any { it.id != pointer && it.pressed }
                        ) {
                            continue
                        }
                        if (action == DragAction.OFF && !event.buttons.isTertiaryPressed &&
                            !event.buttons.isSecondaryPressed &&
                            event.changes.none { it.id != pointer && it.pressed }
                        ) {
                            guide = StudioGuideDrag.begin(state, point, density)
                            if (guide != null) {
                                taps.cancel()
                                state.keyboard.down(tool)
                                gesture = Gesture.Guide
                                cursor.clear()
                                change.consume()
                                continue
                            }
                        }
                        state.keyboard.down(tool)
                        val finger = state.penOnlyMode && change.type == PointerType.Touch
                        // Primary drawing, stylus events, guide drags and held keyboard tools keep priority.
                        val rotateView = change.type == PointerType.Mouse && event.buttons.isTertiaryPressed &&
                            keys.isShiftPressed && state.appearance.gestures.rotation
                        val canAlign = action == DragAction.OFF && !rotateView && (tool == StudioTool.Hand || finger)
                        alignment = if (canAlign) state.shiftGesture() else null
                        if (!tablet.active && primary && action == DragAction.OFF &&
                            (tool.usesBrushCursor || finger && tool != StudioTool.Zoom) &&
                            !outside && event.changes.size == 1 && !keys.isAltPressed && !keys.isCtrlPressed &&
                            !keys.isMetaPressed && !keys.isShiftPressed
                        ) {
                            if (taps.press(state, input, change, event, density)) {
                                gesture = Gesture.Captured
                                cursor.clear()
                                change.consume()
                                continue
                            }
                        } else taps.cancel()
                        if (change.type == PointerType.Touch && tool != StudioTool.Zoom && primary &&
                            action == DragAction.OFF &&
                            !outside && event.changes.size == 1 && state.sampling.touchSlideMenuEnabled()
                        ) {
                            state.openCanvasMenu(input, point, slide = true)
                            if (state.canvasMenu.sliding) {
                                taps.cancel()
                                cursor.clear()
                                gesture = Gesture.MenuSlide
                                change.consume()
                                continue
                            }
                        }
                        val isPen = tablet.isStylus(change)
                        val canHold = action == DragAction.OFF && tool.usesBrushCursor &&
                            !draft.active && state.sampling.longPressAction != CanvasLongPress.None &&
                            event.changes.none { it.pressed && it.id != pointer }
                        state.keyboard.pendingPress = if (!isPen && canHold &&
                            (change.type == PointerType.Mouse || change.type == PointerType.Touch)
                        ) {
                            PendingCanvasPress(point, tool, pressure, change.uptimeMillis, density, state.sampling)
                        } else null
                        gesture = if (tool == StudioTool.Zoom) {
                            zoom = if (viewport.locked) null
                            else CanvasZoomDrag(viewport, point, change.uptimeMillis, density)
                            Gesture.Zoom
                        } else if (action == DragAction.ROTATE) {
                            holdRotation = CanvasHoldRotation(viewport, point, change.uptimeMillis, density)
                            Gesture.HoldRotate
                        } else if (tool == StudioTool.Hand) {
                            if (alignment != null) Gesture.Align
                            else if (rotateView) {
                                rotation = CanvasRotationDrag(viewport, point, density)
                                Gesture.Rotate
                            } else Gesture.Pan
                        } else if (finger) {
                            // Keep tap, hold and multi-touch recognition alive without entering
                            // any painting, fill-tolerance, layer-move or selection tool path.
                            adjusting = false
                            wandSeed = null
                            cursor.clear()
                            Gesture.Finger
                        } else {
                            if (state.quickColorAutoHideOnStroke) {
                                state.windows = state.windows.dismissTemporaryColor()
                            }
                            pickOffset = when {
                                tool != StudioTool.Picker -> Offset.Unspecified
                                // Alt/right-click is a direct sample. The dedicated tool follows the offset setting.
                                state.tool != StudioTool.Picker || event.buttons.isSecondaryPressed ||
                                    action == DragAction.PICK -> Offset.Zero
                                else -> state.sampling.pickerOffset(density)
                            }
                            mapPoint(point)
                            val fill = tool == StudioTool.Fill
                            adjusting = (tool.colorSelects || fill) &&
                                doc[0] >= 0 && doc[1] >= 0 &&
                                doc[0] < state.document.width && doc[1] < state.document.height
                            if (adjusting) {
                                wandSeed = if (fill) null else Offset(doc[0], doc[1])
                                val value = if (fill) state.sampling.fill.tolerance else state.selectionOptions.tolerance
                                state.toleranceDrag.begin(point, value, fill)
                            }
                            state.quickShape.constrained = event.keyboardModifiers.isShiftPressed
                            if (state.keyboard.pendingPress != null) {
                                Gesture.Pending
                            } else {
                                input.down(
                                    doc[0], doc[1], pressure, tool, change.uptimeMillis, density, isPen, tablet.tilt,
                                )
                                if (isPen && canHold && state.canHoldPen()) {
                                    state.keyboard.pendingPress = PendingCanvasPress(
                                        point, tool, pressure, change.uptimeMillis, density, state.sampling,
                                    )
                                }
                                Gesture.Draw
                            }
                        }
                    } else if (gesture == Gesture.None) continue
                    else if (gesture == Gesture.Finger) {
                        if (change.changedToUp()) {
                            taps.release(state, null, change, density)
                            state.keyboard.up()
                            gesture = Gesture.None
                        } else if (pending == null || pending.moved(point)) {
                            state.keyboard.pendingPress = null
                            if (state.penModeSingleFingerPanEnabled && state.tool != StudioTool.Move) {
                                alignment?.move(last, point) ?: viewport.panGesture(point.x - last.x, point.y - last.y)
                            }
                        }
                        last = point
                        cursor.clear()
                        change.consume()
                        continue
                    } else if (gesture == Gesture.Pending) {
                        if (pending == null || state.keyboard.pendingPress !== pending) continue
                        if (!tablet.active && !change.changedToUp() && !pending.moved(point)) {
                            change.consume()
                            continue
                        }
                        state.keyboard.pendingPress = null
                        mapPoint(pending.point)
                        if (eraser) state.keyboard.down(StudioTool.Eraser)
                        pending.draw(
                            input, doc, if (tablet.active) pressure else null,
                            tablet.isStylus(change), tablet.tilt, eraser,
                        )
                        // The first OS pressure packet may arrive on the first small mouse move.
                        if (tablet.active && state.canHoldPen()) state.keyboard.pendingPress = pending
                        gesture = Gesture.Draw
                    }
                    if (motion != null && gesture == Gesture.Draw && change.pressed && state.keyboard.freehandContact &&
                        !draft.active && !longPicking
                    ) {
                        last = motion.replay(tablet, change, last)
                    }
                    if (gesture == Gesture.Draw && pending != null &&
                        (pending.moved(point) || event.changes.any { it.pressed && it.id != pointer })
                    ) {
                        state.keyboard.pendingPress = null
                    }
                    if (gesture == Gesture.Zoom && (point != last || change.changedToUp()) &&
                        zoom?.update(point, change.uptimeMillis, change.changedToUp()) != true
                    ) zoom = null
                    if (gesture == Gesture.HoldRotate && (point != last || change.changedToUp()) &&
                        holdRotation?.update(point, change.uptimeMillis, change.changedToUp()) != true
                    ) holdRotation = null
                    val extraContact = draft.active && draft.stage == ShapeStage.Holding &&
                        event.changes.any { it.pressed && it.id != pointer }
                    val constrained = event.keyboardModifiers.isShiftPressed || extraContact
                    val modifierChanged = draft.active && draft.constrained != constrained
                    if (point != last || modifierChanged) {
                        if (gesture == Gesture.Size && change.pressed) state.keyboard.dragSize(point.x)
                        if (gesture == Gesture.Guide) {
                            viewport.screenToDoc(point.x, point.y, doc)
                            guide?.move(Offset(doc[0], doc[1]))
                        }
                        if (gesture == Gesture.Pan) viewport.pan(point.x - last.x, point.y - last.y)
                        if (gesture == Gesture.Align) alignment?.move(last, point)
                        if (gesture == Gesture.Rotate) {
                            val options = state.appearance.gestures
                            if (!options.rotation || rotation?.move(point.x - last.x, options.snapDegrees) != true) {
                                rotation = null
                            }
                        }
                        // The lift commits the last previewed tolerance. Only drawing tools need the final coordinate.
                        if (gesture == Gesture.Draw && (!adjusting || change.pressed)) {
                            mapPoint(point)
                            val drag = state.toleranceDrag
                            if (adjusting) drag.move(point, density, state)
                            draft.constrained = constrained
                            // Fill and color selection share the down point until a 12 dp move starts preview.
                            if (!adjusting || drag.visible) {
                                input.move(
                                    doc[0], doc[1], pressure, change.uptimeMillis, tablet.isStylus(change), tablet.tilt,
                                )
                            }
                        }
                        last = point
                    }
                    if (change.changedToUp()) {
                        if (gesture == Gesture.Draw) {
                            val drag = state.toleranceDrag
                            if (adjusting && drag.missedTap(point, density)) {
                                cancelDraw()
                            } else {
                                if (adjusting) {
                                    if (wandSeed != null && drag.active) wandFlash.value = wandSeed
                                    drag.finish()
                                }
                                taps.release(state, input, change, density)
                            }
                        }
                        state.keyboard.up()
                        longPicking = false
                        guide = null
                        rotation = null
                        holdRotation = null
                        zoom = null
                        gesture = Gesture.None
                    }
                    cursor.touching = gesture == Gesture.Draw || gesture == Gesture.Pending
                    if (cursor.touching) {
                        cursor.pressure = input.cursorPressure
                        cursor.tilt = input.cursorTilt
                    } else cursor.tilt = PenTilt.Upright
                    if (!cursor.touching && gesture != Gesture.None) {
                        cursor.leave()
                    }
                    change.consume()
                }
            }
        } finally {
            cursor.clear()
            cancelDraw()
            state.keyboard.cancel()
        }
    }
