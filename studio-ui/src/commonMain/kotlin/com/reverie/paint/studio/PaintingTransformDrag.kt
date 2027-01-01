/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.TransformSnap
import com.reverie.paint.model.TransformSnapResult
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

object TransformHandle {
    const val MOVE = 8
    const val ROTATE = 9
    val rotationHandles = ROTATE..(ROTATE + 7)
    const val PIVOT = 17
}

enum class TransformOperation {
    MOVE, PIVOT, SCALE, UNIFORM, ROTATE, ROTATE_STEP, SHEAR, DISTORT, PERSPECTIVE, COPY_RESTRICTED,
}

/** Re-evaluate from the same down snapshot on every pointer or key change, including a stationary pointer. */
class PaintingTransformDrag(
    val start: TransformPose,
    val down: Offset,
    val handle: Int,
    private val outside: Boolean,
    private val copyOnly: Boolean,
    private val docWidth: Int,
    private val docHeight: Int,
    private val threshold: Float,
    private val grid: DrawingGuideConfig?,
) {
    private val corners = start.corners
    private val pivot = start.pivot
    var last: Offset = down
        private set
    var operation = TransformOperation.MOVE
        private set
    var centered = false
        private set
    var guide: TransformSnapResult? = null
        private set

    fun update(
        point: Offset = last, uniform: Boolean, snapEnabled: Boolean,
        ctrl: Boolean, alt: Boolean, shift: Boolean,
    ): TransformPose {
        if (!point.x.isFinite() || !point.y.isFinite() || start.bounds.isEmpty) return start
        last = point
        val snap = shift || snapEnabled
        val op = when {
            handle == TransformHandle.PIVOT -> TransformOperation.PIVOT
            handle in TransformHandle.rotationHandles || (outside && shift) ->
                if (snap) TransformOperation.ROTATE_STEP else TransformOperation.ROTATE
            handle == TransformHandle.MOVE -> TransformOperation.MOVE
            ctrl && handle in 4..7 -> TransformOperation.SHEAR
            ctrl && copyOnly -> TransformOperation.COPY_RESTRICTED
            ctrl && alt && shift -> TransformOperation.PERSPECTIVE
            ctrl -> TransformOperation.DISTORT
            handle in 0..3 && (uniform xor shift) -> TransformOperation.UNIFORM
            else -> TransformOperation.SCALE
        }
        operation = op
        centered = alt && op != TransformOperation.MOVE && op != TransformOperation.PIVOT &&
            op != TransformOperation.COPY_RESTRICTED
        guide = null
        val delta = point - down
        if (delta == Offset.Zero || op == TransformOperation.COPY_RESTRICTED) {
            return start
        }
        val local = start.inverseDelta(delta)
        return when (op) {
            TransformOperation.PIVOT -> start.copy(shape = start.shape.copy(pivot = pivot + local))
            TransformOperation.MOVE -> move(delta, snap)
            TransformOperation.ROTATE, TransformOperation.ROTATE_STEP -> rotate(point, snap)
            TransformOperation.SCALE, TransformOperation.UNIFORM ->
                scale(local, alt, op == TransformOperation.UNIFORM)
            TransformOperation.SHEAR -> shear(local, alt)
            TransformOperation.DISTORT -> distort(local, alt)
            TransformOperation.PERSPECTIVE -> perspective(local)
            TransformOperation.COPY_RESTRICTED -> start
        }
    }

    private fun move(delta: Offset, snap: Boolean): TransformPose {
        if (!snap) return start.copy(offset = start.offset + delta)
        val c = start.bounds.center
        val result = TransformSnap.snapTranslation(
            start.offset.x, start.offset.y, delta.x, delta.y, c.x, c.y, docWidth, docHeight, threshold, grid,
        )
        guide = result
        return start.copy(offset = Offset(result.tx, result.ty))
    }

    private fun rotate(point: Offset, snap: Boolean): TransformPose {
        val a = down - start.reference
        val b = point - start.reference
        if (a.getDistanceSquared() < 1e-6f || b.getDistanceSquared() < 1e-6f) return start
        val delta = atan2(a.x * b.y - a.y * b.x, a.x * b.x + a.y * b.y)
        val angle = normalizeTransformAngle(start.rotation + delta * (180.0 / PI).toFloat())
        return start.around(pivot, start.copy(rotation = if (snap) TransformSnap.snapRotationDeg(angle) else angle))
    }

    private fun grip(index: Int): Offset = if (handle < 4) corners[index]
        else (corners[index] + corners[(index + 1) % 4]) * 0.5f

    private fun scale(delta: Offset, centered: Boolean, uniform: Boolean): TransformPose {
        val anchor = if (centered) pivot else grip((handle + 2) % 4)
        val arm = grip(handle % 4) - anchor
        val dx = if (handle != 4 && handle != 6 && abs(arm.x) > 1e-4f) delta.x / arm.x else 0f
        val dy = if (handle != 5 && handle != 7 && abs(arm.y) > 1e-4f) delta.y / arm.y else 0f
        return start.around(anchor, start.scaledBy(1f + dx, 1f + dy, uniform))
    }

    private fun shear(delta: Offset, centered: Boolean): TransformPose {
        val anchor = if (centered) pivot else grip((handle + 2) % 4)
        val arm = grip(handle % 4) - anchor
        val s = start.shape
        val limit = shearFactor(MAX_SHEAR_DEGREES)
        val sx = start.scaleX
        val sy = start.scaleY
        val next = if (handle == 4 || handle == 6) {
            if (abs(arm.y) < 1e-4f) return start
            val h = (s.shearX + sx * delta.x / (sy * arm.y)).coerceIn(-limit, limit)
            start.copy(shape = s.copy(shearX = h))
        } else {
            if (abs(arm.x) < 1e-4f) return start
            // Compose a local vertical shear before the current affine map, keeping the opposite edge fixed.
            val d = sy * delta.y / arm.x
            val x = sx + s.shearX * d
            if (abs(x) !in start.scaleRange) return start
            val y = sx * sy / x
            val v = s.shearY + d / x
            val h = s.shearX * x / sx
            if (abs(y) !in start.scaleRange || abs(v) > limit || abs(h) > limit) return start
            start.copy(scaleX = x, scaleY = y, shape = s.copy(shearX = h, shearY = v))
        }
        return start.around(anchor, next)
    }

    private fun distort(delta: Offset, centered: Boolean): TransformPose {
        if (!centered) {
            return start.withCorners(corners.toMutableList().apply { this[handle] = this[handle] + delta })
        }
        // A linear displacement about the pivot moves the opposite corner in the reverse direction.
        val arm = corners[handle] - pivot
        val wx = if (abs(arm.x) > 1e-4f) 1f / arm.x else 0f
        val wy = if (abs(arm.y) > 1e-4f) 1f / arm.y else 0f
        val axes = if (wx != 0f && wy != 0f) 2f else 1f
        return start.withCorners(corners.map { p ->
            val r = p - pivot
            p + delta * ((r.x * wx + r.y * wy) / axes)
        })
    }

    private fun perspective(delta: Offset): TransformPose {
        // One projective denominator for all four corners. The dragged edge follows the dominant
        // axis, the opposite edge converges/diverges and the reference point maps to itself.
        val horizontal = abs(delta.x * start.scaleX) >= abs(delta.y * start.scaleY)
        val arm = corners[handle] - pivot
        val span = if (horizontal) arm.x else arm.y
        val depth = if (horizontal) arm.y else arm.x
        if (abs(span) < 1e-4f || abs(depth) < 1e-4f) return start
        // At the default pivot the near/far scales are 1 + k and 1 - k. Clamp before a horizon
        // can enter the quad, including when a custom pivot is close to the dragged edge.
        val farthest = corners.maxOf { p ->
            abs(if (horizontal) p.y - pivot.y else p.x - pivot.x)
        }
        val limit = 0.95f * abs(depth) / farthest
        val k = ((if (horizontal) delta.x else delta.y) / span).coerceIn(-limit, limit)
        if (k == 0f) return start
        val points = corners.map { p ->
            val r = p - pivot
            val denominator = 1f - k * (if (horizontal) r.y else r.x) / depth
            pivot + r * ((1f - k * k) / denominator)
        }
        return start.withCorners(points)
    }
}
