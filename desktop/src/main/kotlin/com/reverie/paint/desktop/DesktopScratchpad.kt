// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.BrushSizeLimits
import com.reverie.paint.model.PenTilt
import com.reverie.paint.studio.*
import com.reverie.paint.studio.resources.*
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal fun BrushTip.nativeBrush() = when (this) {
    BrushTip.Round, BrushTip.Krita -> Core.ROUND
    BrushTip.Soft -> Core.SOFT
    BrushTip.Pencil -> Core.PENCIL
    BrushTip.Calligraphy -> Core.CALLIGRAPHY
    BrushTip.Spray -> Core.SPRAY
    BrushTip.Pigment -> Core.PIGMENT
}

@Composable
internal fun DesktopBrushWorkbench(controller: DesktopController) {
    val session = controller.session
    val state = session.state
    var ink by remember { mutableStateOf(state.color) }
    var visible by remember { mutableStateOf(true) }
    var expanded by remember { mutableStateOf(false) }
    var background by remember { mutableIntStateOf(0) }
    val pad = remember(session) { session.brushPreview() }
    DisposableEffect(pad) { onDispose { pad.dispose() } }
    LaunchedEffect(
        state.smudgeActive, state.eraserActive, state.activePreset, state.tip, state.autoTip, state.stamps.current,
        state.diameter, state.opacity, state.activeRasterSurface, state.brushFlow,
    ) {
        if (!pad.drawing && pad.hasInk) pad.clear()
    }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (!focused) pad.finish(cancel = true) }
    LaunchedEffect(pad.clock) {
        val clock = pad.clock ?: return@LaunchedEffect
        if (clock.intervalMs == 0) return@LaunchedEffect
        while (pad.drawing && clock === pad.clock) {
            delay(clock.intervalMs.toLong())
            if (clock === pad.clock) pad.tick()
        }
    }
    val preview: @Composable (Boolean, Modifier) -> Unit = preview@{ wide, modifier ->
        if (!wide && !visible) {
            PaintingCollapsedScratchpad { visible = true }
            return@preview
        }
        val height = if (expanded) 220.dp else 140.dp
        val icons = scratchpadIconActions(state) { pad.image }
        val krita = state.activePreset != null ||
            (!state.smudgeActive && !state.eraserActive && state.stamps.current == null &&
                state.kritaAvailable && state.tip == BrushTip.Krita)
        PaintingScratchpad(
            wide, if (wide) modifier else modifier.height(height).padding(horizontal = 8.dp, vertical = 6.dp),
            expanded = expanded, toggleExpanded = { expanded = !expanded }, close = { visible = false },
            background = background, onBackground = { background = it },
            setThumbnail = icons.capture, importThumbnail = icons.importImage,
            engineLabel = if (krita) Res.string.brush_studio_scratchpad_sub else Res.string.draft_mode,
            canUndo = pad.canUndo && !pad.drawing, canClear = pad.hasInk && !pad.drawing,
            undo = pad::undo, clear = pad::clear, ink = ink, selectColor = { ink = it },
            size = state.diameter, opacity = state.opacity, baseInk = state.color, empty = !pad.hasInk,
        ) { surface ->
            DesktopScratchpadCanvas(pad, ink, surface)
        }
    }
    StudioBrushWorkbench(
        state, controller::leaveBrushStudio, preview,
        scratchpadVisible = visible, toggleScratchpad = { visible = !visible },
        registerBack = { controller.brushStudioBack = it },
    )
}

@Composable
internal fun DesktopScratchpadCanvas(pad: DesktopScratchpad, ink: Color, surface: Modifier) {
    val source = rememberTabletPressureSource()
    val currentInk by rememberUpdatedState(ink)
    Canvas(surface.clipToBounds().pointerInput(pad, source) {
        try {
            awaitEachGesture {
                val down = awaitFirstDown()
                if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) {
                    return@awaitEachGesture
                }
                val stroke = TabletStroke(source)
                val pressure = stroke.pressure(down, currentEvent)
                val started = pad.begin(
                    down, size, currentInk, density, pressure,
                    stroke.isStylus(down), stroke.tilt, stroke.isEraser(down),
                )
                if (!started) return@awaitEachGesture
                down.consume()
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val point = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (point.isConsumed || !point.position.isFinite || !pad.drawing) break
                        if (!point.pressed) {
                            pad.finish(cancel = false)
                            point.consume()
                            break
                        }
                        val value = stroke.pressure(point, event)
                        pad.move(point, size, value, stroke.isStylus(point), stroke.tilt)
                        point.consume()
                    }
                } finally {
                    pad.finish(cancel = true)
                }
            }
        } finally {
            pad.finish(cancel = true)
        }
    }) {
        pad.image?.let { drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())) }
    }
}

/** One worker at a time. Input accumulates into reusable batches while the engine is rendering.
 * No drawing samples, bitmaps, or undo entries are sent to the project's document. */
internal class DesktopScratchpad(
    private val state: StudioState,
    private val engine: ScheduledExecutorService,
    private val publish: (() -> Unit) -> Unit,
    private val preparePreset: (StudioPreset, Int) -> Boolean,
    private val surfaces: DesktopRasterSurface,
    private val tipMask: (String) -> ByteArray?,
    private val report: (Throwable) -> Unit,
) {
    private class Batch {
        val points = FloatArray(Core.MAX_BATCH * 3)
        val times = IntArray(Core.MAX_BATCH)
        val tilts = StrokeTilts()
        var count = 0
        var op = Core.SCRATCH_CLEAR
        var preset: StudioPreset? = null
        var stamp: StudioStamp? = null
        var erase = false
        var mask: ByteArray? = null
        var surface: RasterSurface? = null
        var tip = KritaTip()
        var brush = Core.ROUND
        var ink = 0
        var secondary = 0
        var diameter = 1f
        var flow = 1f

        fun add(x: Float, y: Float, pressure: Float, tilt: PenTilt, elapsedMs: Int = 0) {
            times[count] = elapsedMs
            tilts[count] = tilt
            val at = count++ * 3
            points[at] = x
            points[at + 1] = y
            points[at + 2] = pressure
        }
    }

    private val samples = StrokeSamples(state.speedPressureSource)
    private val pool = ArrayDeque<Batch>()
    private val pending = ArrayDeque<Batch>()
    private var busy = false
    @Volatile private var closed = false
    private var width = 0
    private var height = 0
    private var transfer = ByteArray(0)
    var clock by mutableStateOf<DesktopStrokeClock?>(null)
        private set
    var drawing by mutableStateOf(false)
        private set
    var image by mutableStateOf<ImageBitmap?>(null)
        private set
    var canUndo by mutableStateOf(false)
        private set
    val hasInk get() = image != null

    private fun batch(op: Int): Batch {
        val b = pool.removeFirstOrNull() ?: Batch()
        b.op = op
        b.count = 0
        b.preset = null
        pending.addLast(b)
        return b
    }

    fun begin(
        point: PointerInputChange, size: IntSize, ink: Color, density: Float, pressure: Float,
        isStylus: Boolean = false, tilt: PenTilt = PenTilt.Upright, eraser: Boolean = false,
    ): Boolean {
        if (closed || state.busy || drawing || pending.size >= 8 || size.width <= 0 || size.height <= 0) return false
        val pos = point.position
        if (!pos.isFinite || pos.x < 0f || pos.y < 0f || pos.x >= size.width || pos.y >= size.height) return false
        if (width == 0) {
            val scale = minOf(1f, 1024f / maxOf(size.width, size.height))
            width = (size.width * scale).roundToInt().coerceIn(1, 1024)
            height = (size.height * scale).roundToInt().coerceIn(1, 1024)
        }
        val zoom = size.width.toFloat() / width
        val tool = if (eraser) StudioTool.Eraser else state.tool
        val diameter = (state.diameterFor(tool) / zoom).coerceIn(BrushSizeLimits.DIAMETERS)
        val stamp = state.stamps.current.takeUnless { state.smudgeActive || tool == StudioTool.Eraser }?.forStroke()
        val input = stamp?.preset?.input
        val mask = stamp?.let { tipMask(it.id) ?: return false }
        val preset = state.presetFor(tool)
        val smoothing = input?.effectiveSmoothing(state.smoothing)
            ?: preset?.effectiveSmoothing(state.smoothing) ?: state.smoothing
        samples.begin(
            pos.x / zoom, pos.y * height / size.height, pressure, point.uptimeMillis,
            smoothing, state.pressureSmoothing, zoom, density,
            if (state.speedPressure) state.speedPressureInfluence else 0f,
            curve = state.pressureCurve.mapping,
            taper = input?.taper ?: preset?.taper ?: 0f, diameter = diameter,
            brushPressure = input?.brushPressure() ?: preset?.pressure,
            fingerOnly = state.speedPressureFingerOnly, isStylus = isStylus, tilt = tilt,
        )
        val start = batch(Core.SCRATCH_BEGIN)
        start.preset = preset
        start.surface = state.strokeSurface(tool)
        start.stamp = stamp
        start.erase = state.brushEraseMode
        start.mask = mask
        start.secondary = state.secondaryColor.toArgb()
        start.tip = state.autoTip
        start.ink = ink.copy(alpha = state.opacityFor(tool)).toArgb()
        start.diameter = diameter
        start.flow = preset?.flow ?: state.builtinFlowFor(tool)
        start.brush = when {
            // The physical eraser removes ink. Previewing an eraser preset with the tip still shows its mark.
            eraser -> if (preset != null) Core.SCRATCH_ERASE_PRESET else Core.ERASER
            stamp != null -> Core.SCRATCH_STAMP
            start.preset != null -> Core.SCRATCH_PRESET
            state.smudgeActive -> Core.SMUDGE
            state.eraserActive -> BrushTip.Round.nativeBrush()
            state.tip == BrushTip.Krita && state.kritaAvailable -> Core.SCRATCH_AUTO
            else -> state.tip.nativeBrush()
        }
        start.add(samples.x, samples.y, samples.p, samples.tilt)
        clock = if (preset != null || stamp?.preset?.needsClock == true) {
            DesktopStrokeClock(
                point.uptimeMillis, preset?.dynamics?.airbrushIntervalMs ?: 0, samples.x, samples.y, samples.p,
            )
        } else null
        drawing = true
        flush()
        return true
    }

    fun move(
        point: PointerInputChange, size: IntSize, pressure: Float,
        isStylus: Boolean = false, tilt: PenTilt = PenTilt.Upright,
    ) {
        if (!drawing || size.width <= 0 || size.height <= 0) return
        val pos = point.position
        val accepted = samples.sample(
            pos.x * width / size.width, pos.y * height / size.height, pressure, point.uptimeMillis, isStylus, tilt,
        )
        if (accepted) {
            clock?.sample(samples.x, samples.y, samples.p, point.uptimeMillis)
            append(samples.x, samples.y, samples.p)
        }
        flush()
    }

    fun tick() {
        val active = clock ?: return
        if (!drawing || busy || !active.tick()) return
        append(active.x, active.y, active.pressure)
        flush()
    }

    private fun append(x: Float, y: Float, p: Float) {
        var tail = pending.lastOrNull()
        if (tail == null || tail.op != Core.SCRATCH_MOVE || tail.count == Core.MAX_BATCH) {
            if (pending.size >= 12 && tail?.op == Core.SCRATCH_MOVE) tail.count--
            else tail = batch(Core.SCRATCH_MOVE)
        }
        tail.add(x, y, p, samples.tilt, clock?.elapsedMs ?: 0)
    }

    fun finish(cancel: Boolean) {
        if (!drawing) return
        drawing = false
        if (!cancel) samples.finish(::append)
        clock = null
        val last = pending.lastOrNull()
        if (!cancel && last?.op == Core.SCRATCH_MOVE) last.op = Core.SCRATCH_END
        else batch(if (cancel) Core.SCRATCH_CANCEL else Core.SCRATCH_END)
        flush()
    }

    fun undo() {
        if (busy || drawing || !canUndo) return
        batch(Core.SCRATCH_UNDO)
        flush()
    }

    fun clear() {
        if (drawing) return
        pending.clear()
        batch(Core.SCRATCH_CLEAR)
        flush()
    }

    private fun flush() {
        if (closed || busy || pending.isEmpty()) return
        val b = pending.removeFirst()
        busy = true
        try {
            engine.schedule({
                if (closed) return@schedule
                val result = try {
                    render(b)
                } catch (failure: Exception) {
                    report(failure)
                    null
                } catch (failure: LinkageError) {
                    report(failure)
                    null
                }
                publish {
                    busy = false
                    if (!closed) {
                        b.stamp = null
                        b.mask = null
                        b.surface = null
                        pool.addLast(b)
                        if (result == null) {
                            pending.clear()
                            drawing = false
                            canUndo = false
                            image = null
                            if (b.op != Core.SCRATCH_CLEAR) clear()
                        } else {
                            image = result.first
                            canUndo = result.second
                            flush()
                        }
                    }
                }
            }, if (b.op == Core.SCRATCH_MOVE) 8L else 0L, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            busy = false
            drawing = false
        }
    }

    private fun render(b: Batch): Pair<ImageBitmap?, Boolean> {
        val preset = b.preset
        if (preset != null) check(preparePreset(preset, b.secondary))
        if (transfer.isEmpty() && b.op != Core.SCRATCH_CLEAR) transfer = ByteArray(width * height * 4)
        val stamp = b.stamp
        val response = stamp?.preset?.nativeResponse()
        val flags = Core.processScratchpad(
            b.op, width, height, b.points, b.count, b.brush, b.ink, b.diameter,
            b.flow, stamp?.angle ?: preset?.angle ?: b.tip.angle,
            stamp?.spacing ?: preset?.spacing ?: b.tip.spacing,
            b.tip.shape.code, b.tip.ratio, b.tip.hardness, transfer, b.times,
            stamp?.width ?: 0, stamp?.height ?: 0, b.mask, surfaces.prepare(b.surface, b.secondary, stamp?.pipe),
            stamp?.scatter ?: 0f, stamp?.scatterBothAxes ?: true,
            response?.sizeMinimum ?: -1f, response?.opacityMinimum ?: -1f, response?.flowMinimum ?: -1f,
            if (b.op == Core.SCRATCH_BEGIN) response?.stampPacket(b.secondary, b.erase) else null,
            if (b.count == 0) null else b.tilts.input,
        )
        check(flags >= 0) { "Brush preview failed" }
        if (flags == 0) return null to false
        val bitmap = Bitmap()
        try {
            val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
            check(bitmap.installPixels(info, transfer, width * 4))
            return bitmap.setImmutable().asComposeImageBitmap() to (flags and 1 != 0)
        } catch (failure: Throwable) {
            bitmap.close()
            throw failure
        }
    }

    fun dispose() {
        if (closed) return
        closed = true
        clock = null
        drawing = false
        pending.clear()
        if (width == 0 || engine.isShutdown) return
        try {
            engine.execute {
                try {
                    render(Batch())
                } catch (failure: Exception) {
                    report(failure)
                } catch (failure: LinkageError) {
                    report(failure)
                }
            }
        } catch (_: RejectedExecutionException) {
            // Core.closeDocument also releases the scratchpad on shutdown.
        }
    }
}
