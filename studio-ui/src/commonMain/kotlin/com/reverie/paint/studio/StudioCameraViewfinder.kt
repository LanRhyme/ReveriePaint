// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.CameraKey
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

/** Playback can move through a held drawing, revisit the same frame in a cycle or play backwards. */
@Composable
internal fun TimelinePreviewFrame(preview: TimelinePreview, time: Int) {
    val frame = preview.frames[time - preview.timeline.first]
    val key = if (preview.cameraEnabled) preview.timeline.cameraAt(time) else null
    val source = IntSize(preview.sourceWidth, preview.sourceHeight)
    CameraViewfinder(source, key, Modifier.fillMaxSize()) {
        // Render the proxy directly in document coordinates. Never transform or replace cached bitmaps.
        drawImage(frame, dstSize = source, filterQuality = FilterQuality.Low)
    }
}

/** Both the editor's live tiles and the playback proxy are unframed, in the same document space. */
@Composable
internal fun CameraViewfinder(
    source: IntSize, key: CameraKey?, modifier: Modifier, draw: DrawScope.() -> Unit,
) {
    val checker = rememberChecker()
    Canvas(modifier) {
        if (source.width <= 0 || source.height <= 0 || size.isEmpty()) return@Canvas
        val fit = minOf(size.width / source.width, size.height / source.height)
        val extent = Size(source.width * fit, source.height * fit)
        val origin = center - Offset(extent.width, extent.height) / 2f
        drawRect(checker, origin, extent)
        clipRect(origin.x, origin.y, origin.x + extent.width, origin.y + extent.height) {
            withTransform({
                translate(origin.x, origin.y)
                scale(fit, fit, Offset.Zero)
                if (key != null) {
                    val cx = source.width * .5f
                    val cy = source.height * .5f
                    // Map a centered point through rotation, zoom, then negative camera pan.
                    translate(cx - key.tx, cy - key.ty)
                    rotate(key.rotDeg, Offset.Zero)
                    scale(key.scale, key.scale, Offset.Zero)
                    translate(-cx, -cy)
                }
            }) { draw() }
        }
    }
}

@Composable
internal fun rememberCameraGuide(animation: StudioAnimationState, width: Int, height: Int): CameraGuide? {
    val timeline = animation.timeline ?: return null
    if (!animation.cameraEnabled || timeline.camera.isEmpty() || width <= 0 || height <= 0) return null
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val label = stringResource(Res.string.timeline_camera_frame)
    val layout = remember(label, measurer) { measurer.measure(label, TextStyle(fontSize = 11.sp)) }
    val strokeWidth = with(LocalDensity.current) { 1.5.dp.toPx() }
    return remember(width, height, layout, timeline.camera, timeline.current, strokeWidth) {
        CameraGuide(CameraFraming(width, height, timeline.cameraPose()), layout, Stroke(strokeWidth))
    }
}

/** Reuse screen geometry across brush redraws. Keep the label upright as the workspace rotates. */
internal class CameraGuide(
    private val framing: CameraFraming, private val label: TextLayoutResult, private val stroke: Stroke,
) {
    private val path = Path()
    private val points = FloatArray(8)

    fun draw(scope: DrawScope, viewport: StudioViewport, color: Color) = with(scope) {
        val center = viewport.docToScreen(framing.focus)
        // Separate an identity key from the paper edge. Inset the whole frame if it touches the window.
        val padding = 5.dp.toPx()
        var inset = false
        for (i in framing.corners.indices) {
            val point = viewport.docToScreen(framing.corners[i])
            points[2 * i] = point.x
            points[2 * i + 1] = point.y
            if (minOf(abs(point.x), abs(size.width - point.x)) < padding ||
                minOf(abs(point.y), abs(size.height - point.y)) < padding
            ) inset = true
        }
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        path.rewind()
        for (i in framing.corners.indices) {
            val point = Offset(points[2 * i], points[2 * i + 1])
            val delta = point - center
            val offset = (padding / delta.getDistance().coerceAtLeast(1f)).coerceAtMost(.4f)
            val corner = point + delta * (if (inset) -offset else offset)
            if (i == 0) path.moveTo(corner.x, corner.y) else path.lineTo(corner.x, corner.y)
            left = minOf(left, corner.x)
            top = minOf(top, corner.y)
        }
        path.close()
        drawPath(path, color, style = stroke)
        val above = top - label.size.height - padding
        val y = if (above < 0f && top >= 0f) top + padding else above
        drawText(label, color = color, topLeft = Offset(left + padding, y))
    }
}
