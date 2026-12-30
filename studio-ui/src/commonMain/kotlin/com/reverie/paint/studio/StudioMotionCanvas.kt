// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.LayerPose
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

/** A diamond remains independent of the raster key, hold, selection and static band on the same cell. */
@Composable
internal fun Modifier.motionMarker(keyed: Boolean, time: Int): Modifier {
    if (!keyed) return this
    val text = stringResource(Res.string.anim_motion_key, time + 1)
    val colors = RevoTheme.colors
    return semantics { stateDescription = text }.drawWithContent {
        drawContent()
        val center = Offset(8.dp.toPx(), 8.dp.toPx())
        val radius = 3.dp.toPx()
        rotate(45f, center) {
            drawRect(colors.text, center - Offset(radius, radius), Size(radius * 2, radius * 2))
        }
    }
}

@Composable
internal fun MotionCanvas(
    tools: LayerMotionTools,
    pose: LayerPose,
    image: ImageBitmap?,
    tiles: TileRenderer?,
    enabled: Boolean,
    modifier: Modifier,
    preview: (LayerPose?) -> Unit,
    commit: (LayerPose) -> Unit,
) {
    val doc = tools.source.document
    val document = IntSize(doc.width, doc.height)
    val current by rememberUpdatedState(pose)
    val change by rememberUpdatedState(preview)
    val submit by rememberUpdatedState(commit)
    val checker = rememberChecker()
    val colors = RevoTheme.colors
    val label = stringResource(Res.string.anim_motion_canvas)
    Canvas(
        modifier.background(colors.bg).clipToBounds().semantics { contentDescription = label }
            .pointerInput(tools, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val view = MotionViewport(document, size, tools.parents)
                    val start = current
                    val origin = down.position
                    val anchor = (origin - view.anchor(start)).getDistance() < 24.dp.toPx()
                    var dragging = false
                    var result: LayerPose? = null
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val pointer = event.changes.singleOrNull { it.id == down.id }
                        if (pointer == null || pointer.isConsumed || event.changes.size > 1) {
                            if (dragging) change(null)
                            break
                        }
                        pointer.consume()
                        if (!dragging && (pointer.position - origin).getDistance() > 1.dp.toPx()) dragging = true
                        if (dragging) {
                            val poseAtPointer = view.drag(start, origin, pointer.position, anchor)
                            if (poseAtPointer != null && poseAtPointer != result) {
                                result = poseAtPointer
                                change(poseAtPointer)
                            }
                        }
                        if (!pointer.pressed) {
                            val final = result
                            if (final != null && final != start) submit(final)
                            else if (dragging) change(null)
                            break
                        }
                    }
                }
            },
    ) {
        val viewport = MotionViewport(
            document, IntSize(size.width.roundToInt(), size.height.roundToInt()), tools.parents,
        )
        val origin = viewport.origin
        val fit = viewport.fit
        val right = origin.x + document.width * fit
        val bottom = origin.y + document.height * fit
        clipRect(origin.x, origin.y, right, bottom) {
            drawRect(checker)
            withTransform({
                translate(origin.x, origin.y)
                scale(fit, fit, Offset.Zero)
            }) {
                if (image != null) drawImage(image, dstSize = document, filterQuality = FilterQuality.Low)
                else if (tiles != null) tiles(FilterQuality.Low)
            }
        }
        val point = viewport.anchor(pose)
        val margin = 12.dp.toPx()
        if (point.x in -margin..size.width + margin && point.y in -margin..size.height + margin) {
            drawCircle(colors.panel, 10.dp.toPx(), point)
            drawCircle(colors.accent, 10.dp.toPx(), point, style = Stroke(2.dp.toPx()))
            val dx = Offset(6.dp.toPx(), 0f)
            val dy = Offset(0f, dx.x)
            drawLine(colors.accent, point - dx, point + dx, 1.5.dp.toPx())
            drawLine(colors.accent, point - dy, point + dy, 1.5.dp.toPx())
        }
    }
}
