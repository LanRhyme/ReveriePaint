/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.reverie.paint.model.TransformMode
import com.reverie.paint.model.TransformShape
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

internal enum class TransformValue { X, Y, WIDTH, HEIGHT, ROTATION, SHEAR_X, SHEAR_Y }

internal const val MIN_TRANSFORM_SCALE = 0.02f
// Same input ceiling as canvas resize. Larger existing frames can still be reduced.
internal const val MAX_TRANSFORM_SIZE = 16_384f

/** The four local points can change without leaving standard/free mode or baking the selection. */
internal data class TransformPose(
    val bounds: Rect,
    val scaleX: Float,
    val scaleY: Float,
    val rotation: Float,
    val offset: Offset,
    val shape: TransformShape<Offset>,
) {
    private val radians = Math.toRadians(rotation.toDouble())
    private val cosR = cos(radians).toFloat()
    private val sinR = sin(radians).toFloat()

    val corners: List<Offset> get() = shape.corners ?: with(bounds) {
        listOf(topLeft - center, topRight - center, bottomRight - center, bottomLeft - center)
    }

    // The intersection of the diagonals is the image of the source center under a homography.
    val pivot: Offset get() {
        shape.pivot?.let { return it }
        val q = shape.corners ?: return Offset.Zero
        val a = q[2] - q[0]
        val b = q[3] - q[1]
        val det = a.cross(b)
        if (abs(det) < 1e-6f) return Offset.Zero
        return q[0] + a * ((q[1] - q[0]).cross(b) / det)
    }

    val reference get() = map(pivot)

    // Match ReverieCore::applyTransformLayers and KisTransformWorker. Shears are factors, not degrees.
    fun linear(p: Offset): Offset {
        val x = p.x * scaleX + shape.shearX * p.y * scaleY
        val y = p.y * scaleY + shape.shearY * x
        return Offset(x * cosR - y * sinR, x * sinR + y * cosR)
    }

    fun map(p: Offset): Offset = bounds.center + offset + linear(p)

    fun inverseDelta(p: Offset): Offset {
        val x = p.x * cosR + p.y * sinR
        val y = p.y * cosR - p.x * sinR - shape.shearY * x
        return Offset((x - shape.shearX * y) / scaleX, y / scaleY)
    }

    /** Keep the chosen point fixed by folding the pivot correction into the engine translation. */
    fun around(anchor: Offset, next: TransformPose): TransformPose =
        next.copy(offset = offset + (linear(anchor) - next.linear(anchor)))

    fun scaledBy(kx: Float, ky: Float, uniform: Boolean): TransformPose {
        if (!kx.isFinite() || !ky.isFinite()) return this
        val width = value(TransformValue.WIDTH)
        val height = value(TransformValue.HEIGHT)
        if (width <= 0f || height <= 0f) return this
        val maxX = maxOf(1f, MAX_TRANSFORM_SIZE / width)
        val maxY = maxOf(1f, MAX_TRANSFORM_SIZE / height)
        val minX = minOf(1f, MIN_TRANSFORM_SCALE / abs(scaleX))
        val minY = minOf(1f, MIN_TRANSFORM_SCALE / abs(scaleY))
        if (uniform) {
            // Clamp a single multiplier so a narrow or already mirrored side cannot change the ratio.
            val factor = if (abs(kx - 1f) > abs(ky - 1f)) kx else ky
            val k = factor.clampMagnitude(maxOf(minX, minY), minOf(maxX, maxY))
            return copy(scaleX = scaleX * k, scaleY = scaleY * k)
        }
        return copy(
            scaleX = scaleX * kx.clampMagnitude(minX, maxX),
            scaleY = scaleY * ky.clampMagnitude(minY, maxY),
        )
    }

    fun withCorners(points: List<Offset>): TransformPose {
        // A folded or singular quad would put a pole inside the preview and cannot be committed safely.
        for (i in 0..3) {
            val a = points[(i + 1) % 4] - points[i]
            val b = points[(i + 2) % 4] - points[(i + 1) % 4]
            val cross = a.cross(b)
            if (!cross.isFinite() || cross <= 1e-4f) return this
        }
        return copy(shape = shape.copy(corners = points))
    }

    fun value(field: TransformValue): Float = when (field) {
        TransformValue.X -> reference.x
        TransformValue.Y -> reference.y
        TransformValue.WIDTH -> abs(scaleX) * (shape.corners?.let { q -> q.maxOf { it.x } - q.minOf { it.x } }
            ?: bounds.width)
        TransformValue.HEIGHT -> abs(scaleY) * (shape.corners?.let { q -> q.maxOf { it.y } - q.minOf { it.y } }
            ?: bounds.height)
        TransformValue.ROTATION -> rotation
        TransformValue.SHEAR_X -> Math.toDegrees(atan(shape.shearX.toDouble())).toFloat()
        TransformValue.SHEAR_Y -> Math.toDegrees(atan(shape.shearY.toDouble())).toFloat()
    }

    fun withValue(field: TransformValue, number: Float, locked: Boolean): TransformPose {
        if (!number.isFinite() || bounds.isEmpty) return this
        val change = number - value(field)
        if (change == 0f) return this
        val next = when (field) {
            TransformValue.X -> return copy(offset = offset + Offset(change, 0f))
            TransformValue.Y -> return copy(offset = offset + Offset(0f, change))
            TransformValue.WIDTH, TransformValue.HEIGHT -> {
                if (number <= 0f) return this
                val ratio = number / value(field)
                if (field == TransformValue.WIDTH) scaledBy(ratio, 1f, locked) else scaledBy(1f, ratio, locked)
            }
            TransformValue.ROTATION -> copy(rotation = normalizeTransformAngle(number))
            TransformValue.SHEAR_X -> copy(shape = shape.copy(shearX = shearFactor(number)))
            TransformValue.SHEAR_Y -> copy(shape = shape.copy(shearY = shearFactor(number)))
        }
        return around(pivot, next)
    }
}

private fun Offset.cross(other: Offset) = x * other.y - y * other.x

internal fun normalizeTransformAngle(degrees: Float): Float {
    val r = degrees % 360f
    return when {
        r > 180f -> r - 360f
        r <= -180f -> r + 360f
        else -> r
    }
}

private fun Float.clampMagnitude(min: Float, max: Float): Float =
    if (this < 0f) -abs(this).coerceIn(min, max) else coerceIn(min, max)

internal const val MAX_SHEAR_DEGREES = 80f
internal fun shearFactor(degrees: Float): Float =
    tan(Math.toRadians(degrees.coerceIn(-MAX_SHEAR_DEGREES, MAX_SHEAR_DEGREES).toDouble())).toFloat()

internal var TransformState.pose: TransformPose
    get() = TransformPose(bounds, scaleX, scaleY, rotation, Offset(tx, ty), shape)
    set(value) {
        scaleX = value.scaleX
        scaleY = value.scaleY
        rotation = value.rotation
        tx = value.offset.x
        ty = value.offset.y
        shape = value.shape
    }

internal fun TransformState.editPose(change: (TransformPose) -> TransformPose) {
    if (!active || !hasFrame || handle != -1) return
    val next = change(pose)
    beginNudgeGesture()
    pose = next
    endNudgeGesture()
}

internal fun TransformState.setValue(field: TransformValue, value: Float) {
    editPose { it.withValue(field, value, mode == TransformMode.STANDARD) }
}
