// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.reverie.paint.document.ShiftTraceState
import com.reverie.paint.document.ShiftTraceTarget
import com.reverie.paint.document.ShiftTransform
import com.reverie.paint.model.ONION_FUTURE_RGB
import com.reverie.paint.model.ONION_PAST_RGB

internal val ShiftTraceTarget.color: Color
    get() = Color((if (this == ShiftTraceTarget.PREV) ONION_PAST_RGB else ONION_FUTURE_RGB) or 0xff000000.toInt())

/** One in-flight image per side. Coalesce edits while the host is still rendering an older revision. */
internal class ShiftReference(
    private val layerId: Long,
    private val time: Int,
    private val request: ShiftFrameRequest,
) {
    var image by mutableStateOf<ImageBitmap?>(null)
        private set
    private var pending: Any? = null
    private var latest: Long? = null
    private var closed = false

    fun refresh(revision: Long) {
        if (closed || latest == revision) return
        latest = revision
        if (pending == null) load(revision)
    }

    private fun load(revision: Long) {
        val ticket = Any()
        pending = ticket
        request(layerId, time) { result ->
            if (pending === ticket) {
                pending = null
                val current = latest
                if (current != null && current != revision) {
                    load(current)
                } else {
                    // A blank key and an obsolete host request both have no pixels to show.
                    image = result
                }
            }
        }
    }

    fun close() {
        closed = true
        pending = null
        image = null
    }
}

@Composable
private fun rememberShiftReference(
    state: StudioState, layerId: Long, time: Int?, request: ShiftFrameRequest,
): ShiftReference? {
    if (time == null) return null
    val slot = remember(state, layerId, time, request) { ShiftReference(layerId, time, request) }
    DisposableEffect(slot) { onDispose(slot::close) }
    val revision = state.animation.thumbnailRevision
    LaunchedEffect(slot, revision, state.busy) {
        if (!state.busy) slot.refresh(revision)
    }
    return slot
}

@Composable
internal fun rememberShiftTrace(state: StudioState): ShiftOverlay? {
    val animation = state.animation
    if (!animation.tracing) return null
    val request = animation.onShiftFrame ?: return null
    val document = state.document
    val layer = document.current ?: return null
    val frames = state.shiftFrames()
    if (frames.empty) return null
    LaunchedEffect(animation, frames) {
        animation.shiftTrace = animation.shiftTrace.availableSide(frames)
    }
    val previous = rememberShiftReference(state, layer.id, frames.previous, request)
    val next = rememberShiftReference(state, layer.id, frames.next, request)
    val size = IntSize(document.width, document.height)
    val settings = animation.onionSettings
    return remember(size, previous, next, settings) { ShiftOverlay(size, previous, next, settings) }
}

/** Draw inside the canvas's existing document transform. Only the selected ghost has alignment guides. */
internal class ShiftOverlay(
    private val size: IntSize,
    private val previous: ShiftReference?,
    private val next: ShiftReference?,
    settings: OnionSettings,
) {
    private val center = Offset(size.width * .5f, size.height * .5f)
    private val opacity = settings.opacity / 255f
    private val past = ShiftTraceTarget.PREV.color
    private val future = ShiftTraceTarget.NEXT.color
    private val pastFilter = past.traceFilter(settings.tint)
    private val futureFilter = future.traceFilter(settings.tint)
    private fun Color.traceFilter(tint: Int): ColorFilter? =
        if (tint == 0) null else ColorFilter.tint(copy(alpha = tint * .01f), BlendMode.SrcAtop)

    fun draw(scope: DrawScope, shift: ShiftTraceState, scale: Float) {
        if (!shift.active || scale <= 0f || !scale.isFinite()) return
        val before = shift.target == ShiftTraceTarget.PREV
        next?.image?.let { drawGhost(scope, it, shift.next, futureFilter, if (before) null else future, scale) }
        previous?.image?.let { drawGhost(scope, it, shift.previous, pastFilter, if (before) past else null, scale) }
    }

    private fun drawGhost(
        scope: DrawScope, image: ImageBitmap, transform: ShiftTransform, tint: ColorFilter?,
        guide: Color?, viewScale: Float,
    ) {
        scope.withTransform({
            translate(transform.translation.x, transform.translation.y)
            rotate(transform.rotation, this@ShiftOverlay.center)
            scale(transform.scale, transform.scale, this@ShiftOverlay.center)
        }) {
            drawImage(
                image, dstSize = this@ShiftOverlay.size, filterQuality = FilterQuality.Low,
                alpha = opacity, colorFilter = tint,
            )
            if (guide != null) guides(guide, viewScale * transform.scale)
        }
    }

    private fun DrawScope.guides(color: Color, scale: Float) {
        val rect = Size(this@ShiftOverlay.size.width.toFloat(), this@ShiftOverlay.size.height.toFloat())
        val pixel = 1.dp.toPx() / scale
        val dash = PathEffect.dashPathEffect(floatArrayOf(12f * pixel, 8f * pixel))
        drawRect(color.copy(.85f), size = rect, style = Stroke(width = pixel * 1.5f, pathEffect = dash))
        val dx = minOf(24f * pixel, rect.width * .3f)
        val dy = minOf(24f * pixel, rect.height * .3f)
        fun corner(x: Float, y: Float, horizontal: Float, vertical: Float) {
            drawLine(color, Offset(x, y), Offset(x + horizontal, y), pixel * 2.5f)
            drawLine(color, Offset(x, y), Offset(x, y + vertical), pixel * 2.5f)
        }
        corner(0f, 0f, dx, dy)
        corner(rect.width, 0f, -dx, dy)
        corner(0f, rect.height, dx, -dy)
        corner(rect.width, rect.height, -dx, -dy)
    }
}
