// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** 文档坐标矩形。旋转视口取四角外接框，导出保持文档朝向。 */
internal data class InfiniteExportArea(val x: Int, val y: Int, val width: Int, val height: Int) {
    val valid: Boolean
        get() = width in 1..MAX_EDGE && height in 1..MAX_EDGE && width * height <= MAX_PIXELS &&
            x in -LIMIT..(LIMIT - width) && y in -LIMIT..(LIMIT - height)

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
