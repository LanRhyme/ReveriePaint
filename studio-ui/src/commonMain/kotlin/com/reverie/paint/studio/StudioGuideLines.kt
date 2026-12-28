// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.CanvasDecorGeometry
import com.reverie.paint.model.CompositionGuide
import com.reverie.paint.model.CompositionGuideGeometry

/** The overlays never enter the native pixels or exported images. */
internal class StudioGuideLines(private val settings: StudioGuides, private val width: Int, private val height: Int) {
    private val w = width.toFloat()
    private val h = height.toFloat()
    private val config = settings.resolve(width, height)
    private val color = Color(config.colorHex.removePrefix("#").toLongOrNull(16) ?: 0x88a0b0L)
        .copy(alpha = config.opacity.coerceIn(0f, 1f))
    private var dashWidth = 0f
    private var dash: PathEffect? = null

    fun draw(scope: DrawScope, scale: Float, accent: Color, panelOpen: Boolean) {
        with(scope) {
            if (settings.linesVisible && CanvasDecorGeometry.guidesVisible(config)) {
                translate(w / 2f, h / 2f) {
                    drawPaintingGuides(config, width, height, w, h, scale, color, accent, panelOpen)
                }
            }
            if (settings.composition.isEmpty()) return
            val lineWidth = 1.dp.toPx() / scale
            if (CompositionGuide.SAFE_FRAME in settings.composition && lineWidth != dashWidth) {
                dashWidth = lineWidth
                dash = PathEffect.dashPathEffect(floatArrayOf(6 * lineWidth, 4 * lineWidth))
            }
            clipRect(0f, 0f, w, h) {
                CompositionGuideGeometry.forEachLine(
                    settings.composition, settings.horizon, w, h,
                ) { guide, x1, y1, x2, y2, dashed ->
                    val effect = if (dashed) dash else null
                    drawLine(
                        Color(guide.colorArgb).copy(alpha = .5f), Offset(x1, y1), Offset(x2, y2),
                        strokeWidth = lineWidth, pathEffect = effect,
                    )
                }
            }
        }
    }
}
