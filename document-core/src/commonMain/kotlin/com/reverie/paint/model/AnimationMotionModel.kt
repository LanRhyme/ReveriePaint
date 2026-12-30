/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

data class MotionBezier(
    val x1: Float = 0.42f, val y1: Float = 0f, val x2: Float = 0.58f, val y2: Float = 1f,
) {
    fun valid() = x1 in 0f..1f && y1 in 0f..1f && x2 in 0f..1f && y2 in 0f..1f

    // Keep in sync with LayerMotion::bezier. Bisection also handles vertical tangents.
    fun map(x: Double): Float {
        if (x <= 0.0) return 0f
        if (x >= 1.0) return 1f
        fun axis(u: Double, a: Float, b: Float): Double {
            val v = 1 - u
            return 3 * v * u * (v * a + u * b) + u * u * u
        }
        var lo = 0.0
        var hi = 1.0
        repeat(24) {
            val mid = (lo + hi) * 0.5
            val value = axis(mid, x1, x2)
            if (value == x) return axis(mid, y1, y2).toFloat()
            if (value < x) lo = mid else hi = mid
        }
        return axis((lo + hi) * 0.5, y1, y2).toFloat()
    }

    companion object {
        val Default = MotionBezier()
    }
}

// Stable wire order, shared with LayerMotion.h. The left key controls the outgoing segment.
enum class MotionEase {
    LINEAR, IN, OUT, SMOOTH, HOLD, CUSTOM;

    fun map(time: Double, curve: MotionBezier): Float {
        val t = time.toFloat()
        return when (this) {
            LINEAR -> t
            IN -> t * t
            OUT -> t * (2 - t)
            SMOOTH -> t * t * (3 - 2 * t)
            HOLD -> if (t >= 1f) 1f else 0f
            CUSTOM -> curve.map(time)
        }
    }
}

data class LayerPose(
    val frame: Int,
    val tx: Float = 0f,
    val ty: Float = 0f,
    val scale: Float = 1f,
    val angle: Float = 0f,
    val px: Float,
    val py: Float,
    val ease: MotionEase = MotionEase.LINEAR,
    val curve: MotionBezier = MotionBezier.Default,
) {
    private val radians get() = angle * (PI / 180.0)
    fun map(point: Point2D): Point2D {
        val c = cos(radians).toFloat() * scale
        val s = sin(radians).toFloat() * scale
        val x = point.x - px
        val y = point.y - py
        return Point2D(px + tx + c * x - s * y, py + ty + s * x + c * y)
    }

    fun inverse(point: Point2D): Point2D {
        val c = cos(radians).toFloat() / scale
        val s = sin(radians).toFloat() / scale
        val x = point.x - px - tx
        val y = point.y - py - ty
        return Point2D(px + c * x + s * y, py - s * x + c * y)
    }

    // Dragging the anchor changes the pivot of future edits without moving the artwork.
    fun anchorAt(target: Point2D): LayerPose {
        val pivot = inverse(target)
        return copy(px = pivot.x, py = pivot.y, tx = target.x - pivot.x, ty = target.y - pivot.y)
    }

    fun valid() = curve.valid() && frame in 0..1_000_000 && scale in 0.01f..20f &&
        abs(tx) <= 1e6f && abs(ty) <= 1e6f && abs(angle) <= 1e6f && abs(px) <= 1e6f && abs(py) <= 1e6f
}

object AnimationMotionModel {
    const val PREFIX = "reverie.anim.motion."
    const val LIMIT = 4096
    /** Total budget across all motion tracks in one desktop document. */
    const val MAX_TOTAL_KEYS = 65_536
    private const val STRIDE_V1 = 32
    private const val STRIDE_V2 = 48
    const val MAX_BYTES = 1 + LIMIT * STRIDE_V2

    fun valid(keys: List<LayerPose>): Boolean {
        if (keys.size > LIMIT) return false
        var previous = -1
        for (key in keys) {
            if (key.frame <= previous || !key.valid()) return false
            previous = key.frame
        }
        return true
    }

    fun at(keys: List<LayerPose>, frame: Int): LayerPose? {
        if (keys.isEmpty()) return null
        val index = keys.binarySearchBy(frame) { it.frame }
        if (index >= 0) return keys[index]
        val right = -index - 1
        if (right == 0) return keys.first().copy(frame = frame)
        if (right == keys.size) return keys.last().copy(frame = frame)
        val a = keys[right - 1]
        val b = keys[right]
        val t = a.ease.map((frame - a.frame).toDouble() / (b.frame - a.frame), a.curve)
        fun mix(x: Float, y: Float) = x + (y - x) * t
        return LayerPose(frame, mix(a.tx, b.tx), mix(a.ty, b.ty), mix(a.scale, b.scale),
            mix(a.angle, b.angle), mix(a.px, b.px), mix(a.py, b.py), a.ease, a.curve)
    }

    fun edit(keys: List<LayerPose>, frame: Int, pose: LayerPose?): List<LayerPose> {
        val i = keys.binarySearchBy(frame) { it.frame }
        if (pose == null) return if (i < 0) keys else keys.toMutableList().apply { removeAt(i) }
        if (!pose.valid() || pose.frame != frame || (i < 0 && keys.size >= LIMIT)) return keys
        return keys.toMutableList().apply { if (i < 0) add(-i - 1, pose) else set(i, pose) }
    }

    /** LayerMotion.h reads one version byte and fixed-width little-endian words, without a count. */
    fun encode(keys: List<LayerPose>): ByteArray {
        if (keys.isEmpty()) return ByteArray(0)
        require(keys.size <= LIMIT)
        val extended = keys.any { it.ease == MotionEase.CUSTOM || it.curve != MotionBezier.Default }
        val stride = if (extended) STRIDE_V2 else STRIDE_V1
        val bytes = ByteArray(1 + keys.size * stride)
        bytes[0] = if (extended) 2 else 1
        var offset = 1
        fun word(value: Int) {
            for (shift in 0..24 step 8) bytes[offset++] = (value ushr shift).toByte()
        }
        for (k in keys) {
            word(k.frame)
            word(k.tx.toRawBits())
            word(k.ty.toRawBits())
            word(k.scale.toRawBits())
            word(k.angle.toRawBits())
            word(k.px.toRawBits())
            word(k.py.toRawBits())
            word(k.ease.ordinal)
            if (extended) {
                word(k.curve.x1.toRawBits())
                word(k.curve.y1.toRawBits())
                word(k.curve.x2.toRawBits())
                word(k.curve.y2.toRawBits())
            }
        }
        return bytes
    }

    fun decode(bytes: ByteArray?): List<LayerPose> {
        if (bytes == null || bytes.isEmpty()) return emptyList()
        val stride = when (bytes[0].toInt()) {
            1 -> STRIDE_V1
            2 -> STRIDE_V2
            else -> return emptyList()
        }
        if (bytes.size !in (1 + stride)..(1 + LIMIT * stride) || bytes.size % stride != 1) return emptyList()
        var offset = 1
        fun word(): Int {
            var value = 0
            for (shift in 0..24 step 8) value = value or ((bytes[offset++].toInt() and 255) shl shift)
            return value
        }
        fun scalar() = Float.fromBits(word())
        val keys = ArrayList<LayerPose>(bytes.size / stride)
        while (offset < bytes.size) {
            val k = LayerPose(
                word(), scalar(), scalar(), scalar(), scalar(), scalar(), scalar(),
                MotionEase.entries.getOrNull(word()) ?: return emptyList(),
                if (stride == STRIDE_V2) MotionBezier(scalar(), scalar(), scalar(), scalar()) else MotionBezier.Default,
            )
            if (stride == STRIDE_V1 && k.ease == MotionEase.CUSTOM) return emptyList()
            if (!k.valid() || k.frame <= (keys.lastOrNull()?.frame ?: -1)) return emptyList()
            keys.add(k)
        }
        return keys
    }
}
