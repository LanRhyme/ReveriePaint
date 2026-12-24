// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** 文档坐标矩形。旋转视口取四角外接框，导出保持文档朝向。 */
internal data class InfiniteExportArea(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val followContent: Boolean = false,
) {
    val valid: Boolean
        get() {
            // Brush edges and transformed content can reach beyond the pen-centre limit.
            val limit = if (followContent) LIMIT * 2 else LIMIT
            return width in 1..2 * limit && height in 1..2 * limit &&
                x in -limit..(limit - width) && y in -limit..(limit - height)
        }

    private val scale = if (valid) {
        minOf(1.0, MAX_EDGE.toDouble() / maxOf(width, height), sqrt(MAX_PIXELS.toDouble() / width / height))
    } else {
        0.0
    }
    val outputWidth = if (valid) (width * scale).toInt().coerceAtLeast(1) else 0
    val outputHeight = if (valid) (height * scale).toInt().coerceAtLeast(1) else 0
    val scaled get() = valid && (width != outputWidth || height != outputHeight)

    companion object {
        const val MAX_EDGE = 8192
        const val MAX_PIXELS = 16_777_216
        private const val LIMIT = InfiniteTileWindow.LIMIT

        fun fromViewport(view: CanvasViewportSnapshot): InfiniteExportArea? {
            val scale = view.docToScreenScale
            val cx = view.viewportCenterDocX
            val cy = view.viewportCenterDocY
            if (view.viewportWidth <= 0 || view.viewportHeight <= 0 || !cx.isFinite() || !cy.isFinite() ||
                !view.rotationDeg.isFinite() || !scale.isFinite() || scale <= 0f
            ) return null
            val rad = Math.toRadians(view.rotationDeg.toDouble())
            val c = abs(cos(rad)).toFloat()
            val s = abs(sin(rad)).toFloat()
            val dx = (c * view.viewportWidth + s * view.viewportHeight) / (2f * scale)
            val dy = (s * view.viewportWidth + c * view.viewportHeight) / (2f * scale)
            val l = floor(cx - dx).toInt().coerceAtLeast(-LIMIT)
            val t = floor(cy - dy).toInt().coerceAtLeast(-LIMIT)
            val r = ceil(cx + dx).toInt().coerceAtMost(LIMIT)
            val b = ceil(cy + dy).toInt().coerceAtMost(LIMIT)
            if (l >= r || t >= b) return null
            return InfiniteExportArea(l, t, r - l, b - t)
        }
    }
}
