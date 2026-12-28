// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import com.reverie.paint.model.crosshairContrastMatrix

@Composable
internal fun rememberFrameContrast(): StudioFrameContrast {
    val layer = rememberGraphicsLayer()
    return remember(layer) { StudioFrameContrast(layer) }
}

/** Include the grid and the area outside the paper in the same display list as the transformed image. */
@Composable
internal fun Modifier.transformOutline(viewport: StudioViewport, edit: StudioCanvasEdit?): Modifier {
    if (edit !is StudioCanvasTransform) return this
    val contrast = rememberFrameContrast()
    return drawWithContent {
        if (edit.draft.value.puppet != null || size.minDimension <= 0f || viewport.width <= 0 || viewport.height <= 0) {
            drawContent()
            return@drawWithContent
        }
        val active = edit.activeHandle
        val frame = CanvasTransformFrame(viewport, edit.source, edit.draft.value, size.toIntSize(), density, active)
        contrast.draw(this, frame, active) { this@drawWithContent.drawContent() }
    }
}

/** Replay the composited canvas through Android's luminance threshold along the outer contour. */
internal class StudioFrameContrast(private val layer: GraphicsLayer) {
    private val threshold = Paint().apply {
        colorFilter = ColorFilter.colorMatrix(ColorMatrix(crosshairContrastMatrix()))
    }
    private val mask = Path()
    private val inner = Path()
    private val weights = DoubleArray(StudioMesh.COUNT)
    private var source: CanvasArea? = null
    private lateinit var original: StudioMesh

    fun draw(scope: DrawScope, frame: TransformFrame, active: Int, content: DrawScope.() -> Unit) = with(scope) {
        layer.record(block = content)
        drawLayer(layer)
        mask.reset()
        if (frame.mesh != null) {
            grid(frame, frame.mesh)
        } else for (i in 0..3) {
            val a = frame.corners[frame.outlineCorner(i)]
            val b = frame.corners[frame.outlineCorner((i + 1) % 4)]
            val selected = !frame.perspective && active == frame.outlineEdge(i) + 4
            edge(a, b, if (selected) 1.dp.toPx() else .5.dp.toPx())
        }
        if (!mask.isEmpty) clipPath(mask) {
            drawContext.canvas.withSaveLayer(mask.getBounds(), threshold) { drawLayer(layer) }
        }
    }

    private fun DrawScope.grid(frame: TransformFrame, mesh: StudioMesh) {
        if (source != frame.source) {
            source = frame.source
            original = StudioMesh.from(frame.source)
        }
        inner.reset()
        var last = Offset.Zero
        val radius = .5.dp.toPx()
        mesh.trace(frame.source, original, weights) { border, first, point ->
            val p = frame.screen(point)
            when {
                border -> if (!first) edge(last, p, radius)
                first -> inner.moveTo(p.x, p.y)
                else -> inner.lineTo(p.x, p.y)
            }
            last = p
        }
        drawPath(inner, Color(0x38181B22), style = Stroke(1.6.dp.toPx()))
        drawPath(inner, Color(0x66AAB3C2), style = Stroke(.9.dp.toPx()))
    }

    // Use a consistent winding so adjoining strips overlap even after a view or layer flip.
    private fun edge(a: Offset, b: Offset, radius: Float) {
        val d = b - a
        val length = d.getDistance()
        if (!d.isFinite || length <= 0f || !length.isFinite()) return
        val n = Offset(-d.y, d.x) * (radius / length)
        mask.moveTo(a.x - n.x, a.y - n.y)
        mask.lineTo(b.x - n.x, b.y - n.y)
        mask.lineTo(b.x + n.x, b.y + n.y)
        mask.lineTo(a.x + n.x, a.y + n.y)
        mask.close()
    }
}
