// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import com.reverie.paint.model.BrushCursorGeometry
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.SYMMETRY_RAY_COUNT_MAX
import com.reverie.paint.model.StylusCursorRotation
import com.reverie.paint.studio.home.CursorPreferences
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

internal class StudioBrushCursor {
    var position by mutableStateOf(Offset.Unspecified)
        private set
    var touching by mutableStateOf(false)
    var eraser by mutableStateOf(false)
    var pressure by mutableFloatStateOf(1f)
    private var tiltX by mutableFloatStateOf(0f)
    private var tiltY by mutableFloatStateOf(0f)
    private var barrel by mutableFloatStateOf(0f)
    var tilt: PenTilt
        get() = PenTilt.of(tiltX, tiltY, barrel)
        set(value) {
            tiltX = value.x
            tiltY = value.y
            barrel = value.rotation
        }
    private var anchor = Offset.Unspecified
    private var motionDegrees by mutableFloatStateOf(0f)
    private var lastDynamics: PresetDynamics? = null
    private var rotation = 0.0
    private val point = FloatArray(2)
    private val mirrorX = FloatArray(2 * SYMMETRY_RAY_COUNT_MAX - 1)
    private val mirrorY = FloatArray(mirrorX.size)
    private var strokes = CursorStrokes(1f)
    private var lastOutline: List<FloatArray>? = null
    private var lastRadius = 0f
    private var lastHeight = 0f
    private val outlinePath by lazy { Path() }

    // Tilt and pressure can change either dimension. Translation and rotation alone reuse the path.
    fun stampPath(stamp: StudioStamp, radius: Float, reflect: Boolean = false): Path? {
        val polygons = stamp.outline?.value ?: return null
        if (polygons.isEmpty()) return null
        val height = if (reflect) radius * (stamp.preset?.cursorRatio(pressure, tilt) ?: 1f) else radius
        if (polygons === lastOutline && radius == lastRadius && height == lastHeight) return outlinePath
        outlinePath.rewind()
        for (points in polygons) {
            if (points.size < 6 || points.size % 2 != 0) continue
            outlinePath.moveTo(points[0] * radius, points[1] * height)
            for (i in 2 until points.size step 2) outlinePath.lineTo(points[i] * radius, points[i + 1] * height)
            outlinePath.close()
        }
        lastRadius = radius
        lastHeight = height
        lastOutline = polygons
        return outlinePath
    }

    fun strokes(density: Float): CursorStrokes {
        if (strokes.density != density) strokes = CursorStrokes(density)
        return strokes
    }

    /** Android measures motion in document pixels, accumulating small steps until they exceed 1.5 px. */
    fun moveTo(at: Offset, viewport: StudioViewport, down: Boolean) {
        position = at
        viewport.screenToDoc(at.x, at.y, point)
        val doc = Offset(point[0], point[1])
        if (down || !anchor.isSpecified) {
            anchor = doc
            return
        }
        val delta = doc - anchor
        if (hypot(delta.x, delta.y) > 1.5f) {
            motionDegrees = (atan2(delta.y.toDouble(), delta.x.toDouble()) * 180 / PI).toFloat()
            anchor = doc
        }
    }

    fun degrees(state: StudioState, tool: StudioTool): Float {
        val preset = if (tool.freehand) state.presetFor(tool) else null
        val dynamics = preset?.dynamics
        if (lastDynamics !== dynamics) {
            lastDynamics = dynamics
            rotation = dynamics?.get(PresetField.TipRotation)?.toDoubleOrNull() ?: 0.0
        }
        val angle = when {
            preset != null -> preset.angle
            tool != StudioTool.Brush -> 0f
            state.stamps.selectedId != null -> state.stamps.current?.angle ?: 0f
            state.tip == BrushTip.Krita -> state.autoTip.angle
            else -> 0f
        }
        val stamp = if (preset == null && tool == StudioTool.Brush) state.stamps.current?.preset else null
        val sensor = dynamics?.options?.get("Rotation") ?: stamp?.tilt?.get(StampAxisChannel.Rotation)
        val follows = stamp?.variation?.followDirection == true ||
            sensor?.enabled == true && sensor.sensorId == BrushSensor.DRAWING_ANGLE.id
        return StylusCursorRotation.degrees(
            brushAngle = angle.toDouble(),
            brushRotation = rotation + (sensor?.penDegrees(tilt) ?: 0.0),
            barrelRoll = 0.0,
            motionDegrees = if (follows) motionDegrees else 0f,
            canvasRotation = state.viewport.view.rotation,
        )
    }

    inline fun forEachMirror(state: StudioState, draw: (Offset) -> Unit) {
        val guide = state.guides.config
        if (!guide.assistedDrawing || guide.mode != GuideMode.SYMMETRY) return
        val viewport = state.viewport
        viewport.screenToDoc(position.x, position.y, point)
        val count = guide.writeSymmetricPoints(
            point[0], point[1], state.document.width, state.document.height, mirrorX, mirrorY,
        )
        for (i in 0 until count) {
            viewport.docToScreen(mirrorX[i], mirrorY[i], point)
            draw(Offset(point[0], point[1]))
        }
    }

    fun leave() {
        position = Offset.Unspecified
        anchor = Offset.Unspecified
    }

    fun clear() {
        leave()
        motionDegrees = 0f
        tilt = PenTilt.Upright
        touching = false
        eraser = false
    }

    fun visible(value: CursorPreferences, tool: StudioTool): Boolean {
        val mode = if (eraser || tool == StudioTool.Eraser) value.eraserMode else value.brushMode
        return BrushCursorGeometry.visible(mode, touching, !touching)
    }
}

/** Reflect measured inputs only. Random per-dab variations do not move the cursor. */
internal fun cursorSizeFraction(
    pressure: Float, preset: StudioPreset?, stamp: StampPreset? = null, tilt: PenTilt = PenTilt.Upright,
): Float {
    if (!pressure.isFinite()) return 1f
    val p = pressure.coerceIn(0f, 1f)
    // Matches the desktop round and stamp rasterizers in DesktopStroke and DesktopStamp.
    if (preset == null) {
        if (stamp == null) return .15f + .85f * p
        return stamp.sizeResponse(p) * (stamp.tilt[StampAxisChannel.Size]?.tiltScale(tilt) ?: 1f)
    }
    val size = preset.dynamics.options["Size"] ?: return 1f
    if (!size.enabled) return 1f
    return if (size.sensorId == BrushSensor.PRESSURE.id) size.cursorFraction(p) else size.tiltScale(tilt)
}

internal fun StampPreset.cursorRatio(pressure: Float, tilt: PenTilt): Float {
    val curve = curves[StampChannel.Ratio]
    val floor = variation.roundnessMinimum
    val ratio = when {
        !input.pressureEnabled || !pressure.isFinite() -> 1f
        curve?.enabled == true -> curve.evaluate(pressure)
        else -> floor + (1f - floor) * pressure.coerceIn(0f, 1f)
    }
    return ratio * (this.tilt[StampAxisChannel.Ratio]?.tiltScale(tilt) ?: 1f)
}

private fun DynamicOptionConfig.tiltScale(tilt: PenTilt): Float {
    if (!enabled) return 1f
    if (sensorId == BrushSensor.ROTATION.id) return evaluate(.5f + tilt.rotation / 360f)
    if (!tilt.hasTilt) return 1f
    val input = when (sensorId) {
        BrushSensor.TILT_ELEVATION.id -> tilt.elevation()
        BrushSensor.TILT_X.id -> tilt.horizontal()
        BrushSensor.TILT_Y.id -> tilt.vertical()
        else -> return 1f
    }
    return evaluate(input)
}

private fun DynamicOptionConfig.penDegrees(tilt: PenTilt): Double {
    if (!enabled) return 0.0
    val value = when (sensorId) {
        BrushSensor.TILT_DIRECTION.id -> if (tilt.hasTilt) tilt.direction() else return 0.0
        BrushSensor.ROTATION.id -> .5f + tilt.rotation / 360f
        else -> return 0.0
    }
    val angle = ((2.0 * evaluate(value) - 1) * strength - 1) * 180
    return if (angle < -180) angle + 360 else angle
}

// Use the same Catmull-Rom interpolation as ReverieCore::brushPressureFraction without allocating
// spline arrays on the pen event path. PresetDynamics verifies ascending X coordinates.
private fun DynamicOptionConfig.cursorFraction(p: Float): Float {
    if (points.size < 2) return 1f
    if (p <= points.first().x) return points.first().y
    if (p >= points.last().x) return points.last().y
    var i = 0
    while (i + 2 < points.size && points[i + 1].x < p) i++
    val a = points[i]
    val b = points[i + 1]
    val t = (p - a.x) / (b.x - a.x).coerceAtLeast(1e-9f)
    if (points.size == 2) return a.y + (b.y - a.y) * t
    val before = points[(i - 1).coerceAtLeast(0)].y
    val after = points[(i + 2).coerceAtMost(points.lastIndex)].y
    return (.5f * (2f * a.y + (b.y - before) * t +
        (2f * before - 5f * a.y + 4f * b.y - after) * t * t +
        (3f * (a.y - b.y) + after - before) * t * t * t)).coerceIn(0f, 1f)
}

// CanvasTouchView paints use density-scaled strokes, but the ring and tick offsets are physical pixels.
private val RingShadow = Color(0x82000000)
private val RingLight = Color(0xf0ffffff)
private val CrossShadow = Color(0x78000000)
private val OutlineInk = Color(0xbe000000)
private const val RingOffset = .8f

internal class CursorStrokes(val density: Float) {
    val shadow = Stroke(1.6f * density)
    val light = Stroke(.9f * density)
    val outline = Stroke(.4f * density)
}

private fun DrawScope.drawRing(at: Offset, radius: Float, strokes: CursorStrokes) {
    drawCircle(RingShadow, radius + RingOffset, at, style = strokes.shadow)
    drawCircle(RingLight, radius, at, style = strokes.light)
}

private fun DrawScope.drawTick(at: Offset, radius: Float, angle: Float, strokes: CursorStrokes) {
    val length = minOf(5f * density, radius)
    if (length <= .5f) return
    rotate(angle, at) {
        val start = Offset(at.x + radius - RingOffset, at.y)
        val end = Offset(start.x - length, at.y)
        drawLine(RingShadow, start, end, strokes.shadow.width)
        drawLine(RingLight, start, end, strokes.light.width)
    }
}

private fun DrawScope.drawCross(at: Offset, length: Float, angle: Float) {
    rotate(angle, at) {
        val horizontal = Offset(length, 0f)
        val vertical = Offset(0f, length)
        drawLine(CrossShadow, at - horizontal, at + horizontal, 1.2f * density)
        drawLine(CrossShadow, at - vertical, at + vertical, 1.2f * density)
        drawLine(Color.White, at - horizontal, at + horizontal, .7f * density)
        drawLine(Color.White, at - vertical, at + vertical, .7f * density)
    }
}

private fun DrawScope.drawTipOutline(
    state: StudioState, cursor: StudioBrushCursor, tool: StudioTool, radius: Float, stroke: Stroke, reflect: Boolean,
) {
    val at = cursor.position
    val stamp = if (tool == StudioTool.Brush) state.stamps.current else null
    val path = stamp?.let { cursor.stampPath(it, radius, reflect) }
    val procedural = tool == StudioTool.Brush && stamp == null && state.presetFor(tool) == null
    val nib = procedural && state.tip == BrushTip.Calligraphy
    val auto = if (procedural && state.tip == BrushTip.Krita) state.autoTip else null
    if (path == null && !nib && auto == null) {
        // Android uses a single dark ring when the engine cannot provide a bounded contour.
        drawCircle(OutlineInk, radius, at, style = stroke)
        return
    }
    // DesktopStroke uses x² + y² + 4(x+y)² for its diagonal calligraphy nib.
    val angle = cursor.degrees(state, tool) - if (nib) 45f else 0f
    rotate(angle, at) {
        if (path != null) {
            translate(at.x, at.y) { drawPath(path, OutlineInk, style = stroke) }
        } else {
            val height = radius * (auto?.ratio ?: (1f / 3f))
            val start = Offset(at.x - radius, at.y - height)
            val bounds = Size(radius * 2, height * 2)
            if (auto?.shape == KritaShape.Rectangle) drawRect(OutlineInk, start, bounds, style = stroke)
            else drawOval(OutlineInk, start, bounds, style = stroke)
        }
    }
}

internal fun DrawScope.drawBrushCursor(
    state: StudioState,
    cursor: StudioBrushCursor,
    options: CursorPreferences,
    scale: Float,
) {
    val at = cursor.position
    val tool = if (cursor.eraser) StudioTool.Eraser else state.keyboard.drag.action.canvasTool ?: state.tool
    if (!at.isSpecified || !cursor.visible(options, tool) || options.style == 4) return
    val vector = tool.supportsVectorInk && state.document.current?.targetsVector == true
    val erasing = tool == StudioTool.Eraser || state.brushEraseMode
    val edit = vector && (erasing || state.vectorInkMode != StudioVectorInkMode.Draw)
    val effective = !edit && options.reflectSize && cursor.touching && tool != StudioTool.Liquify
    val fraction = if (effective) {
        val stamp = if (tool == StudioTool.Brush) state.stamps.current?.preset else null
        cursorSizeFraction(cursor.pressure, state.presetFor(tool), stamp, cursor.tilt)
    } else 1f
    val size = when {
        tool == StudioTool.Liquify -> state.liquify.size
        edit -> {
            val mode = if (erasing) StudioVectorInkMode.Draw else state.vectorInkMode
            mode.radius(state.diameterFor(tool), density, scale) * 2f
        }
        else -> state.diameterFor(tool)
    }
    val radius = BrushCursorGeometry.outlineRadius(size, scale, fraction, effective)
    val strokes = cursor.strokes(density)
    // Edit gestures use a round hit area even with an asymmetric tip or a pressure-sensitive brush.
    if (edit && cursor.touching && options.style in 1..2) drawRing(at, radius, strokes)
    when (options.style) {
        6 -> {
            if (edit) drawRing(at, radius, strokes)
            else drawTipOutline(state, cursor, tool, radius, strokes.outline, effective)
        }
        0 -> {
            drawRing(at, radius, strokes)
            if (!edit) drawTick(at, radius, cursor.degrees(state, tool), strokes)
        }
        1 -> drawCross(at, 7f * density, cursor.degrees(state, tool))
        2 -> {
            drawCircle(RingShadow, 3f * density, at, style = strokes.shadow)
            drawCircle(RingLight, 1.8f * density, at, style = strokes.light)
        }
        5 -> {
            drawRing(at, radius, strokes)
            drawCross(at, 4.5f * density, cursor.degrees(state, tool))
        }
    }
    if (!vector) cursor.forEachMirror(state) { drawRing(it, radius, strokes) }
}
