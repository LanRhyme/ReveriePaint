// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.TransformGestureHistory
import com.reverie.paint.model.TransformMode
import com.reverie.paint.model.TransformSnap
import kotlin.math.*

/** Signed scale, clockwise rotation and translation. Absolute control points supersede the affine placement. */
data class StudioTransform(
    val tx: Float = 0f,
    val ty: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotation: Float = 0f,
    val nearest: Boolean = false,
    val quad: StudioQuad? = null,
    val mesh: StudioMesh? = null,
    val puppet: StudioPuppet? = null,
) {
    internal val affine get() = quad == null && mesh == null && puppet == null
    val valid: Boolean get() = abs(tx) <= 32768f && abs(ty) <= 32768f && rotation in -180f..180f &&
        abs(scaleX) in .01f..16f && abs(scaleY) in .01f..16f &&
        (quad == null || mesh == null) && (puppet == null || (quad == null && mesh == null)) &&
        quad?.valid != false && mesh?.valid != false && puppet?.valid != false

    /** Edge contact alone has zero area. Test both pairs of separating axes, including the rotated pair. */
    fun intersects(document: StudioDocument, source: CanvasArea = document.transformSource): Boolean {
        val width = document.width
        val height = document.height
        if (!valid || width <= 0 || height <= 0 || source.width !in 1..width || source.height !in 1..height ||
            source.x !in 0..width - source.width || source.y !in 0..height - source.height
        ) return false
        if (quad != null) return quad.intersects(width, height)
        if (mesh != null) return mesh.intersects(width, height)
        // Pin positions alone cannot bound the silhouette. The renderer checks the deformed triangles.
        if (puppet != null) return true
        val w = width * .5
        val h = height * .5
        val x = source.x + source.width * .5 + tx - w
        val y = source.y + source.height * .5 + ty - h
        val a = source.width * .5 * abs(scaleX)
        val b = source.height * .5 * abs(scaleY)
        val radians = rotation * (PI / 180.0)
        val c = if (abs(rotation) == 90f) 0.0 else cos(radians)
        val s = if (abs(rotation) == 180f) 0.0 else sin(radians)
        return abs(x) < w + a * abs(c) + b * abs(s) &&
            abs(y) < h + a * abs(s) + b * abs(c) &&
            abs(x * c + y * s) < a + w * abs(c) + h * abs(s) &&
            abs(y * c - x * s) < b + w * abs(s) + h * abs(c)
    }
}

private fun StudioTransform.mapPoints(transform: (Offset) -> Offset) =
    copy(quad = quad?.map(transform), mesh = mesh?.map(transform))

internal val StudioDocument.transformSource get() = selection ?: CanvasArea(0, 0, width, height)

internal fun wrappedRotation(degrees: Float): Float {
    val result = degrees % 360f
    return when {
        result > 180f -> result - 360f
        result < -180f -> result + 360f
        else -> result
    }
}

/** Immutable placement shared by the painted frame and the gesture that starts on that frame. */
internal open class TransformFrame(
    private val width: Int,
    private val height: Int,
    val source: CanvasArea,
    private val value: StudioTransform,
    size: IntSize,
    private val dp: Float,
    activeHandle: Int = -1,
    private val projection: CanvasTransformProjection? = null,
) {
    private val margin = min(32f * dp, min(size.width, size.height) * .22f)
    val fit = when {
        width <= 0 || height <= 0 || size.width <= 0 || size.height <= 0 -> 0f
        projection != null -> projection.scale
        else -> min((size.width - 2 * margin) / width, (size.height - 2 * margin) / height)
    }
    private val extent = Size(width * fit, height * fit)
    // Platform font metrics can leave an odd pixel of padding. Keep both rendering and input on the same pixel.
    val canvas = Rect(Offset(floor((size.width - extent.width) / 2), floor((size.height - extent.height) / 2)), extent)
    private val pivot = Offset(source.x + source.width * .5f, source.y + source.height * .5f)
    private val translated = pivot + Offset(value.tx, value.ty)
    val center = projection?.toScreen(translated) ?: (canvas.topLeft + translated * fit)
    private val radians = value.rotation * (PI / 180.0)
    private val u = Offset(cos(radians).toFloat(), sin(radians).toFloat())
    private val v = Offset(-u.y, u.x)
    private val half = Offset(source.width / 2f, source.height / 2f)
    private val x = u * (half.x * value.scaleX)
    private val y = v * (half.y * value.scaleY)
    private fun corner(dx: Offset, dy: Offset) =
        projection?.toScreen(translated + dx + dy) ?: (center + dx * fit + dy * fit)

    fun screen(point: Offset) = projection?.toScreen(point) ?: (canvas.topLeft + point * fit)

    fun toDocument(point: Offset) = projection?.toDoc(point) ?: ((point - canvas.topLeft) / fit)

    val mesh = value.mesh
    val perspective = value.quad != null
    val corners = value.quad?.let { quad ->
        List(4) { screen(quad[it]) }
    } ?: listOf(corner(-x, -y), corner(x, -y), corner(x, y), corner(-x, y))
    // Draw edges in a stable order so their antialiased overlaps do not swap on a flip.
    // The handles themselves retain their original indices throughout a drag.
    private val outlineMask = (if (value.scaleX < 0) 1 else 0) xor (if (value.scaleY < 0) 3 else 0)
    fun outlineCorner(index: Int) = index xor outlineMask
    fun outlineEdge(index: Int) = outlineCorner((index + (outlineMask and 1)) % 4)

    // The compact dialog leaves 32 dp around the document. Keep a 12 dp margin for the knob itself.
    val controls = if (projection == null) {
        PaintingTransformFrame(corners, dp, size.width.toFloat(), size.height.toFloat(), activeHandle, 20f * dp)
    } else {
        PaintingTransformFrame(corners, dp, size.width.toFloat(), size.height.toFloat(), activeHandle)
    }
    val knob get() = controls.rotationCenter

    // Ordinals match PaintingTransformFrame. Rotations keep their attachment slot until release.
    enum class Handle {
        TopLeft, TopRight, BottomRight, BottomLeft, Top, Right, Bottom, Left, Move, Rotate,
        Mesh0, Mesh1, Mesh2, Mesh3, Mesh4, Mesh5, Mesh6, Mesh7,
        Mesh8, Mesh9, Mesh10, Mesh11, Mesh12, Mesh13, Mesh14, Mesh15,
    }

    fun activeIndex(handle: Handle): Int = when {
        mesh != null -> if (handle == Handle.Move) 99 else handle.ordinal - Handle.Mesh0.ordinal
        handle == Handle.Rotate -> controls.rotationHandle
        else -> handle.ordinal
    }

    fun hit(at: Offset): Handle {
        if (!value.affine) {
            var best = Handle.Move
            var radius = 18f * dp
            val count = if (mesh != null) StudioMesh.COUNT else 4
            for (i in 0 until count) {
                val point = if (mesh != null) screen(mesh[i]) else corners[i]
                val distance = (at - point).getDistance()
                if (distance < radius) {
                    best = Handle.entries[if (mesh != null) Handle.Mesh0.ordinal + i else i]
                    radius = distance
                }
            }
            return best
        }
        val id = controls.hit(at)
        return if (id in PaintingTransformFrame.rotationHandles) Handle.Rotate else Handle.entries[id]
    }

    fun drag(
        handle: Handle, start: Offset, at: Offset, locked: Boolean, snap: Boolean, grid: DrawingGuideConfig?,
    ): StudioTransform {
        if (at == start || fit <= 0f || !fit.isFinite() || !start.isFinite || !at.isFinite) return value
        if (!value.affine) {
            val delta = if (projection == null) (at - start) / fit else projection.toDoc(at) - projection.toDoc(start)
            val next = if (handle == Handle.Move) {
                val result = if (!snap) null else TransformSnap.snapTranslation(
                    0f, 0f, delta.x, delta.y, translated.x, translated.y, width, height,
                    10f * dp / max(.01f, fit), grid,
                )
                val shift = if (result == null) delta else Offset(result.tx, result.ty)
                value.mapPoints { it + shift }
            } else if (mesh != null) {
                value.copy(mesh = mesh.movePoint(activeIndex(handle), delta))
            } else {
                // Android control points follow the pointer directly, even while snapping is active.
                value.copy(quad = value.quad?.moveCorner(handle.ordinal, delta))
            }
            return if (next.valid) next else value
        }
        return when (handle) {
            Handle.Move -> {
                val d = if (projection == null) (at - start) / fit else projection.toDoc(at) - projection.toDoc(start)
                val result = if (!snap) null else TransformSnap.snapTranslation(
                    value.tx, value.ty, d.x, d.y, pivot.x, pivot.y, width, height, 10f * dp / max(.01f, fit), grid,
                )
                value.copy(
                    tx = (result?.tx ?: (value.tx + d.x)).coerceIn(-32768f, 32768f),
                    ty = (result?.ty ?: (value.ty + d.y)).coerceIn(-32768f, 32768f),
                )
            }
            Handle.Rotate -> {
                if ((at - center).getDistance() < dp) return value
                val a = relative(start)
                val b = relative(at)
                val turn = atan2(a.x * b.y - a.y * b.x, a.dot(b)) * (180 / PI).toFloat()
                val raw = wrappedRotation(value.rotation + turn)
                value.copy(rotation = if (snap) TransformSnap.snapRotationDeg(raw) else raw)
            }
            else -> scale(handle, start, at, locked)
        }
    }

    private fun relative(point: Offset): Offset =
        if (projection == null) (point - center) / fit else projection.toDoc(point) - translated

    private fun scale(handle: Handle, start: Offset, at: Offset, locked: Boolean): StudioTransform {
        fun bounded(next: Float, previous: Float): Float {
            val sign = if (next == 0f) previous.sign else next.sign
            return sign * abs(next).coerceIn(.01f, 16f)
        }
        val factors = transformScaleFactors(
            relative(start), relative(at), value.rotation, handle.ordinal, locked,
        )
        return value.copy(
            scaleX = bounded(value.scaleX * factors.x, value.scaleX),
            scaleY = bounded(value.scaleY * factors.y, value.scaleY),
        )
    }

    private fun Offset.dot(other: Offset) = x * other.x + y * other.y
}

internal enum class TransformField { X, Y, ScaleX, ScaleY, Rotation }

/** Keep intermediate text (e.g. a minus sign) separate from the last usable preview. */
@Stable
internal class TransformDraft(initial: TransformDraft? = null) {
    private val text = mutableStateMapOf<TransformField, String>()
    var value: StudioTransform by mutableStateOf(initial?.value ?: StudioTransform())
        private set
    // The canvas mode governs corner gestures. The numeric editor links its own fields independently.
    var mode: TransformMode by mutableStateOf(initial?.mode ?: TransformMode.STANDARD)
        private set
    var locked: Boolean by mutableStateOf(initial?.locked ?: true)
        private set
    var snap: Boolean by mutableStateOf(initial?.snap ?: false)
    val valid get() = text.all { (field, raw) -> parse(field, raw) != null }

    var selectedPin by mutableIntStateOf(-1)
        private set
    var showPuppetMesh by mutableStateOf(true)
    private var puppetDensity = com.reverie.paint.model.PuppetWarpGeometry.DENSITY_NORMAL

    private data class Snapshot(
        val transform: StudioTransform, val locked: Boolean, val mode: TransformMode, val selectedPin: Int,
    )
    private val history = TransformGestureHistory<Snapshot>()
    private var gesture: Snapshot? by mutableStateOf(null)
    private var hasHistory by mutableStateOf(false)
    val canUndo get() = hasHistory && gesture == null

    fun beginGesture() {
        if (gesture == null) gesture = Snapshot(value, locked, mode, selectedPin)
    }

    fun endGesture(cancelled: Boolean = false) {
        val before = gesture ?: return
        gesture = null
        if (cancelled) {
            restore(before)
        } else if (before.transform != value || before.locked != locked) {
            // Android edges stretch one axis, even in standard mode. Reflect this in the linked inputs.
            if (abs(value.scaleX) != abs(value.scaleY)) locked = false
            history.push(before)
            hasHistory = true
        }
    }

    private fun restore(snapshot: Snapshot) {
        text.clear()
        // Standard and free share one geometry. Other modes need matching controls.
        if (!value.affine || !snapshot.transform.affine) mode = snapshot.mode
        value = snapshot.transform
        locked = snapshot.locked
        selectedPin = snapshot.selectedPin
        value.puppet?.let { puppetDensity = it.density }
    }

    fun undo() {
        if (!canUndo) return
        restore(history.pop() ?: return)
        hasHistory = history.canUndo
    }

    fun startPinGesture(pin: PuppetGesture?) {
        if (pin == null) {
            selectedPin = -1
            return
        }
        beginGesture()
        selectedPin = pin.index
        update(value.copy(puppet = pin.initial))
    }

    fun setPuppetDensity(density: Int) {
        val puppet = value.puppet ?: return
        val next = puppet.copy(density = density)
        if (gesture != null || !next.valid) return
        puppetDensity = density
        update(value.copy(puppet = next))
    }

    fun changePinDepth(delta: Int) {
        val puppet = value.puppet ?: return
        val pin = puppet.pins.getOrNull(selectedPin) ?: return
        if (gesture != null) return
        val next = pin.copy(depth = (pin.depth + delta).coerceIn(-10, 10))
        update(value.copy(puppet = puppet.replace(selectedPin, next)))
    }

    fun deletePin() {
        val puppet = value.puppet ?: return
        if (gesture != null || selectedPin !in puppet.pins.indices) return
        val pins = puppet.pins.toMutableList().apply { removeAt(selectedPin) }
        update(value.copy(puppet = puppet.copy(pins = pins)))
        selectedPin = -1
    }

    fun nudge(dx: Float, dy: Float) {
        if (!valid) return
        val tx = (value.tx + dx).coerceIn(-32768f, 32768f)
        val ty = (value.ty + dy).coerceIn(-32768f, 32768f)
        val shift = Offset(tx - value.tx, ty - value.ty)
        val puppet = value.puppet
        if (puppet != null && puppet.pins.isEmpty()) return
        val next = value.copy(tx = tx, ty = ty, puppet = puppet?.nudge(selectedPin, shift)).mapPoints { it + shift }
        if (next.valid) update(next)
    }

    fun selectMode(next: TransformMode, source: CanvasArea) {
        if (mode == next || gesture != null) return
        // Android seeds each new set of controls from the settled source bounds.
        val base = value.copy(quad = null, mesh = null, puppet = null)
        val initial = when (next) {
            TransformMode.PERSPECTIVE -> base.copy(quad = StudioQuad.from(source))
            TransformMode.DISTORT -> base.copy(mesh = StudioMesh.from(source))
            TransformMode.PUPPET -> base.copy(puppet = StudioPuppet(density = puppetDensity))
            TransformMode.STANDARD, TransformMode.FREE -> base
        }
        if (!initial.valid) return
        mode = next
        selectedPin = -1
        value = initial
    }

    private fun pivot(source: CanvasArea) =
        Offset(source.x + source.width * .5f + value.tx, source.y + source.height * .5f + value.ty)

    fun flip(horizontal: Boolean, source: CanvasArea) {
        val center = pivot(source)
        val next = value.mapPoints {
            if (horizontal) it.copy(x = 2f * center.x - it.x) else it.copy(y = 2f * center.y - it.y)
        }
        if (!next.valid) return
        update(if (horizontal) next.copy(scaleX = -value.scaleX) else next.copy(scaleY = -value.scaleY))
    }

    fun rotate(delta: Float, source: CanvasArea) {
        val center = pivot(source)
        val next = value.mapPoints {
            val d = it - center
            center + when (delta) {
                90f -> Offset(-d.y, d.x)
                -90f -> Offset(d.y, -d.x)
                else -> -d
            }
        }
        if (next.valid) update(next.copy(rotation = wrappedRotation(value.rotation + delta)))
    }

    private fun parse(field: TransformField, raw: String): Float? {
        val input = raw.trim().replace(',', '.')
        if (input.isEmpty() || input.any { it !in "0123456789+-." }) return null
        val n = input.toDoubleOrNull() ?: return null
        return when (field) {
            TransformField.X, TransformField.Y -> n.takeIf { abs(it) <= 32768 }
            TransformField.Rotation -> n.takeIf { abs(it) <= 180 }
            else -> n.takeIf { abs(it) in 1.0..1600.0 }?.div(100)
        }?.toFloat()
    }

    fun display(field: TransformField): String {
        text[field]?.let { return it }
        val number = when (field) {
            TransformField.X -> value.tx
            TransformField.Y -> value.ty
            TransformField.Rotation -> value.rotation
            TransformField.ScaleX -> value.scaleX * 100
            TransformField.ScaleY -> value.scaleY * 100
        }
        // Avoid scientific notation near the origin and long float tails while dragging.
        val fixed = (abs(number).toDouble() * 1000).roundToInt()
        val sign = if (fixed > 0 && number < 0) "-" else ""
        val fraction = (fixed % 1000).toString().padStart(3, '0').trimEnd('0')
        return sign + (fixed / 1000) + if (fraction.isEmpty()) "" else ".$fraction"
    }

    fun edit(field: TransformField, raw: String) {
        if (raw.length > 24) return
        text[field] = raw
        val n = parse(field, raw) ?: return
        val t = value
        val next = when (field) {
            TransformField.X -> t.copy(tx = n)
            TransformField.Y -> t.copy(ty = n)
            TransformField.Rotation -> t.copy(rotation = n)
            TransformField.ScaleX -> if (!locked) t.copy(scaleX = n) else {
                text.remove(TransformField.ScaleY)
                t.copy(scaleX = n, scaleY = t.scaleY.sign * abs(n))
            }
            TransformField.ScaleY -> if (!locked) t.copy(scaleY = n) else {
                text.remove(TransformField.ScaleX)
                t.copy(scaleX = t.scaleX.sign * abs(n), scaleY = n)
            }
        }
        recordChange(next)
        value = next
    }

    private fun recordChange(next: StudioTransform) {
        if (gesture == null && value != next) {
            history.push(Snapshot(value, locked, mode, selectedPin))
            hasHistory = true
        }
    }

    fun update(next: StudioTransform) {
        recordChange(next)
        if (next.tx != value.tx) text.remove(TransformField.X)
        if (next.ty != value.ty) text.remove(TransformField.Y)
        if (next.scaleX != value.scaleX) text.remove(TransformField.ScaleX)
        if (next.scaleY != value.scaleY) text.remove(TransformField.ScaleY)
        if (next.rotation != value.rotation) text.remove(TransformField.Rotation)
        value = next
    }

    fun constrain(enabled: Boolean) {
        if (enabled) update(value.copy(scaleY = value.scaleY.sign * abs(value.scaleX)))
        locked = enabled
    }

    fun reset() {
        text.clear()
        value = StudioTransform()
        mode = TransformMode.STANDARD
        selectedPin = -1
        locked = true
        gesture = null
        hasHistory = false
        history.clear()
    }
}
