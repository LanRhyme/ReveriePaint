// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Maps the two independent views through normalized image coordinates (including downsampled previews). */
class ReferenceViewport {
    private val main = CanvasViewTransform()
    private val point = FloatArray(2)
    private var width = 0
    private var height = 0
    private var panX = 0f
    private var panY = 0f
    private var cx = 0f
    private var cy = 0f
    private var spanX = 0f
    private var spanY = 0f
    private var projected = false
    private var cos = 1f
    private var sin = 0f

    // Intersecting two rectangles yields at most eight vertices. Reuse both buffers during gestures.
    private var vertices = FloatArray(20)
    private var scratch = FloatArray(20)
    var count = 0
        private set
    fun x(i: Int) = vertices[2 * i]
    fun y(i: Int) = vertices[2 * i + 1]

    fun updateMain(
        w: Int, h: Int, imageW: Int, imageH: Int, scale: Float, rotation: Float,
        offsetX: Float, offsetY: Float, flipX: Boolean, flipY: Boolean,
    ): Boolean {
        if (w <= 0 || h <= 0 || imageW <= 0 || imageH <= 0 || !scale.isFinite() || scale <= 0f ||
            !rotation.isFinite() || !offsetX.isFinite() || !offsetY.isFinite()
        ) {
            val changed = width != 0
            width = 0
            projected = false
            count = 0
            return changed
        }
        val initial = width == 0
        width = w
        height = h
        panX = offsetX
        panY = offsetY
        return main.update(w, h, panX, panY, scale, 1f, rotation, imageW, imageH, 1, 1, flipX, flipY) || initial
    }

    /** The preview's signed spans include its own fit, zoom and horizontal mirror. */
    fun project(centerX: Float, centerY: Float, signedWidth: Float, imageHeight: Float, rotation: Float) {
        count = 0
        projected = false
        if (width == 0 || signedWidth == 0f || imageHeight <= 0f || !signedWidth.isFinite() ||
            !imageHeight.isFinite() || !rotation.isFinite() || !centerX.isFinite() || !centerY.isFinite()
        ) return
        cx = centerX
        cy = centerY
        spanX = signedWidth
        spanY = imageHeight
        projected = true
        val radians = rotation * (PI / 180.0)
        cos = cos(radians).toFloat()
        sin = sin(radians).toFloat()
        for (i in 0..3) {
            main.screenToDoc(if (i == 1 || i == 2) width.toFloat() else 0f, if (i >= 2) height.toFloat() else 0f, point)
            vertices[2 * i] = point[0]
            vertices[2 * i + 1] = point[1]
        }
        count = 4
        for (axis in 0..1) {
            clip(axis, 0f)
            clip(axis, 1f)
        }
        for (i in 0 until count) {
            val dx = (x(i) - .5f) * spanX
            val dy = (y(i) - .5f) * spanY
            vertices[2 * i] = cx + dx * cos - dy * sin
            vertices[2 * i + 1] = cy + dx * sin + dy * cos
        }
    }

    private fun clip(axis: Int, bound: Float) {
        if (count == 0) return
        var previous = count - 1
        var n = 0
        for (i in 0 until count) {
            val a = vertices[2 * previous + axis]
            val b = vertices[2 * i + axis]
            val inside = if (bound == 0f) b >= bound else b <= bound
            val wasInside = if (bound == 0f) a >= bound else a <= bound
            if (inside != wasInside && a != bound && b != bound) {
                val t = (bound - a) / (b - a)
                scratch[n++] = x(previous) + t * (x(i) - x(previous))
                scratch[n++] = y(previous) + t * (y(i) - y(previous))
            }
            if (inside) {
                scratch[n++] = x(i)
                scratch[n++] = y(i)
            }
            previous = i
        }
        val old = vertices
        vertices = scratch
        scratch = old
        count = n / 2
    }

    private fun unproject(x: Float, y: Float) {
        point[0] = .5f + ((x - cx) * cos + (y - cy) * sin) / spanX
        point[1] = .5f + ((y - cy) * cos - (x - cx) * sin) / spanY
    }

    private var anchorX = 0f
    private var anchorY = 0f
    private var startX = 0f
    private var startY = 0f
    var targetPanX = 0f
        private set
    var targetPanY = 0f
        private set

    private fun previewPoint(x: Float, y: Float): Boolean {
        if (!projected || width == 0 || !x.isFinite() || !y.isFinite()) return false
        unproject(x, y)
        return point[0] in 0f..1f && point[1] in 0f..1f
    }

    /** Convert a point on the preview to main-view pixels, including points outside its viewport. */
    fun mainPoint(x: Float, y: Float, out: FloatArray): Boolean {
        if (out.size < 2 || !previewPoint(x, y)) return false
        main.docToScreen(point[0], point[1], out)
        return out[0].isFinite() && out[1].isFinite()
    }

    /** Recenter even when the main viewport has left the image completely. Dragging can continue here. */
    fun centerAt(x: Float, y: Float): Boolean {
        if (!previewPoint(x, y)) return false
        anchorX = 0f
        anchorY = 0f
        startX = point[0]
        startY = point[1]
        return target(startX, startY)
    }

    fun beginDrag(x: Float, y: Float): Boolean {
        if (count < 3 || !previewPoint(x, y)) return false
        val u = point[0]
        val v = point[1]
        main.docToScreen(u, v, point)
        if (point[0] !in 0f..width.toFloat() || point[1] !in 0f..height.toFloat()) return false
        main.screenToDoc(width / 2f, height / 2f, point)
        startX = point[0]
        startY = point[1]
        anchorX = u - startX
        anchorY = v - startY
        return true
    }

    /** Keep the grabbed point under the finger. Limit movement without jumping if already outside the image. */
    fun dragTo(x: Float, y: Float): Boolean {
        if (!projected || width == 0 || !x.isFinite() || !y.isFinite()) return false
        unproject(x, y)
        val u = (point[0] - anchorX).coerceIn(minOf(startX, 0f), maxOf(startX, 1f))
        val v = (point[1] - anchorY).coerceIn(minOf(startY, 0f), maxOf(startY, 1f))
        return target(u, v)
    }

    private fun target(u: Float, v: Float): Boolean {
        main.docToScreen(u, v, point)
        targetPanX = panX + width / 2f - point[0]
        targetPanY = panY + height / 2f - point[1]
        return targetPanX.isFinite() && targetPanY.isFinite()
    }
}
