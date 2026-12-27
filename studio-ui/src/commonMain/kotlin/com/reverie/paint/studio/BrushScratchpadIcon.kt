// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

const val BRUSH_ICON_EDGE = 256

/** The supplied image must be immutable or exclusively owned by the rendering thread. */
fun brushScratchpadIcon(source: ImageBitmap?, ink: Color, size: Float, opacity: Float): ImageBitmap {
    val output = ImageBitmap(BRUSH_ICON_EDGE, BRUSH_ICON_EDGE)
    val canvas = Canvas(output)
    val edge = BRUSH_ICON_EDGE.toFloat()
    val paint = Paint().apply { color = Color(0xfff3f2f0) }
    canvas.drawRect(0f, 0f, edge, edge, paint)
    val bounds = source?.inkBounds()
    if (source != null && bounds != null && bounds.width > 6 && bounds.height > 6) {
        val target = edge - 64f
        val scale = minOf(target / bounds.width, target / bounds.height).coerceIn(.1f, 4f)
        val width = (bounds.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bounds.height * scale).roundToInt().coerceAtLeast(1)
        paint.filterQuality = FilterQuality.Low
        canvas.drawImageRect(
            source, IntOffset(bounds.left, bounds.top), IntSize(bounds.width, bounds.height),
            IntOffset((BRUSH_ICON_EDGE - width) / 2, (BRUSH_ICON_EDGE - height) / 2), IntSize(width, height), paint,
        )
    } else {
        // Android's blank-pad fallback uses the brush color, diameter and opacity.
        paint.color = ink.copy(alpha = (opacity * 255).toInt().coerceIn(40, 255) / 255f)
        paint.style = PaintingStyle.Stroke
        paint.strokeCap = StrokeCap.Round
        paint.strokeWidth = if (size.isFinite()) size.coerceIn(12f, 36f) else 12f
        val stroke = Path().apply {
            moveTo(40f, 216f)
            cubicTo(80f, 160f, 176f, 100f, 216f, 40f)
        }
        canvas.drawPath(stroke, paint)
    }
    return output
}

private fun ImageBitmap.inkBounds(): IntRect? {
    if (width <= 0 || height <= 0) return null
    val row = IntArray(width)
    var left = width
    var top = height
    var right = -1
    var bottom = -1
    for (y in 0 until height) {
        readPixels(row, 0, y, width, 1)
        for (x in row.indices) {
            if (row[x] ushr 24 <= 12) continue
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x)
            bottom = maxOf(bottom, y)
        }
    }
    return if (right < left) null else IntRect(left, top, right + 1, bottom + 1)
}
