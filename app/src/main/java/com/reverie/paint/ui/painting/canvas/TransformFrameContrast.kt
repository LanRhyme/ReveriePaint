// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.canvas

import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.crosshairContrastMatrix

@Composable
internal fun rememberTransformFrameContrast(): TransformFrameContrast {
    val canvas = rememberGraphicsLayer()
    val preview = rememberGraphicsLayer()
    return remember(canvas, preview) { TransformFrameContrast(canvas, preview) }
}

/** Replay the existing display lists through the frame mask. Never read back or retain document tiles. */
internal class TransformFrameContrast(
    private val base: GraphicsLayer,
    private val preview: GraphicsLayer,
) {
    private val filter = Paint().apply { colorFilter = ColorMatrixColorFilter(crosshairContrastMatrix()) }
    private val stroke = Paint().apply { style = Paint.Style.STROKE }
    private val mask = Path()
    private val edge = Path()
    private val imageToScreen = Matrix()
    private val screenToImage = Matrix()

    fun capture(background: Int, grid: Paint?): Modifier = Modifier.drawWithContent {
        base.record {
            val canvas = drawContext.canvas.nativeCanvas
            canvas.drawColor(background)
            if (grid != null) canvas.drawPaint(grid)
            this@drawWithContent.drawContent()
        }
        drawLayer(base)
    }

    // The preview is drawn in centered image coordinates. Record in view coordinates so that
    // negative image positions and previews moved beyond the document edges remain visible.
    inline fun drawPreview(
        scope: DrawScope,
        center: Offset,
        sx: Float,
        sy: Float,
        rotation: Float,
        crossinline draw: DrawScope.() -> Unit,
    ) = with(scope) {
        imageToScreen.setScale(sx, sy)
        imageToScreen.postRotate(rotation)
        imageToScreen.postTranslate(center.x, center.y)
        if (!imageToScreen.invert(screenToImage)) return@with
        preview.record {
            val canvas = drawContext.canvas.nativeCanvas
            canvas.save()
            canvas.concat(imageToScreen)
            draw()
            canvas.restore()
        }
        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.concat(screenToImage)
        drawLayer(preview)
        canvas.restore()
    }

    fun drawQuad(scope: DrawScope, corners: List<Offset>, active: Int) {
        edge.rewind()
        edge.moveTo(corners[0].x, corners[0].y)
        for (i in 1..3) edge.lineTo(corners[i].x, corners[i].y)
        edge.close()
        stroke.strokeWidth = with(scope) { 1.dp.toPx() }
        stroke.getFillPath(edge, mask)
        if (active in 4..7) {
            val a = corners[active - 4]
            val b = corners[(active - 3) % 4]
            edge.rewind()
            edge.moveTo(a.x, a.y)
            edge.lineTo(b.x, b.y)
            stroke.strokeWidth *= 2f
            stroke.getFillPath(edge, activeEdge)
            mask.op(activeEdge, Path.Op.UNION)
        }
        drawMask(scope, false)
    }

    private val activeEdge = Path()

    fun drawImagePath(scope: DrawScope, path: Path, scale: Float) {
        stroke.strokeWidth = with(scope) { 1.dp.toPx() } / scale.coerceAtLeast(0.001f)
        stroke.getFillPath(path, mask)
        drawMask(scope, true)
    }

    private fun drawMask(scope: DrawScope, imageSpace: Boolean) = with(scope) {
        val canvas = drawContext.canvas.nativeCanvas
        val saved = canvas.save()
        if (canvas.clipPath(mask)) {
            if (imageSpace) canvas.concat(screenToImage)
            canvas.saveLayer(null, filter)
            drawLayer(base)
            drawLayer(preview)
        }
        canvas.restoreToCount(saved)
    }
}

internal inline fun DrawScope.drawFramePreview(
    contrast: TransformFrameContrast?,
    center: Offset,
    sx: Float,
    sy: Float,
    rotation: Float,
    crossinline draw: DrawScope.() -> Unit,
) {
    if (contrast == null) draw() else contrast.drawPreview(this, center, sx, sy, rotation, draw)
}
