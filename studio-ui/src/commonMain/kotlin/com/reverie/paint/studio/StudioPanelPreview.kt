// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import com.reverie.paint.model.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.PI
import kotlin.math.ceil

/** Leave room for handles beyond a cropped page without letting distant vertices hide the page. */
private fun StudioPanelDraft.previewBounds(): PanelBounds {
    val w = page.width.coerceAtLeast(0).toFloat()
    val h = page.height.coerceAtLeast(0).toFloat()
    val pageBounds = PanelBounds(0f, 0f, w, h)
    return group?.panels?.fold(pageBounds) { frame, panel ->
        val b = panel.quad.bounds()
        PanelBounds(
            minOf(frame.left, b.left).coerceAtLeast(-w), minOf(frame.top, b.top).coerceAtLeast(-h),
            maxOf(frame.right, b.right).coerceAtMost(2 * w), maxOf(frame.bottom, b.bottom).coerceAtMost(2 * h),
        )
    } ?: pageBounds
}

/** Project the original document in both directions. Keep that transform stable throughout a drag. */
private class PanelPreviewFit(page: StudioPanelPage, frame: PanelBounds, size: IntSize) {
    val scale = CanvasFit.scale(
        size.width, size.height, ceil(frame.width).toInt(), ceil(frame.height).toInt(), toEdges = false,
    ) ?: 0f
    val extent = Size(page.width * scale, page.height * scale)
    val origin = Offset(size.width * .5f - frame.center.x * scale, size.height * .5f - frame.center.y * scale)

    fun document(point: Offset) = Point2D((point.x - origin.x) / scale, (point.y - origin.y) / scale)
    fun screen(point: Point2D) = origin + Offset(point.x, point.y) * scale
}

private fun PanelQuad.contour(radius: Float) = Path().apply {
    roundedCorners(radius).forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
    close()
}

/** Keep the rounded rendering separate from the original editable polygon. */
private class PanelOutline(quad: PanelQuad, style: ResolvedPanelStyle) {
    val outer = quad.contour(style.cornerRadius)
    val fill = Color(style.fillColor).takeIf { style.fillEnabled }
    val ink = Color(style.borderColor).takeIf { style.borderWidth > 0f }
    val hole = if (ink == null) null else {
        quad.insetBorder(style.borderWidth).takeUnless { it == quad }?.contour(style.cornerRadius)
    }
}

private data class PanelGesture(val draft: StudioPanelDraft?, val line: DivideLineSnap? = null)

/** The stroke must actually cross this panel. Match the canvas direction lock and endpoint tolerance. */
private fun StudioPanelDraft.divide(start: Point2D, end: Point2D, gap: Float, extend: Float): PanelGesture {
    val target = selected?.quad ?: return PanelGesture(null)
    val crosses = segmentCutsQuad(target, start, end, extend)
    val targets = if (crosses || target.contains(start)) listOf(target) else emptyList()
    val line = snapDivideLine(start, end, targets, (PI / 72).toFloat())
    return PanelGesture(split(line.start, line.end, gap, extend), line)
}

@Composable
internal fun StudioPanelPreview(
    draft: StudioPanelDraft,
    dividing: Boolean,
    gap: Float,
    modifier: Modifier,
    update: (StudioPanelDraft) -> Unit,
    reject: () -> Unit,
) {
    val colors = RevoTheme.colors
    val checker = rememberChecker()
    val label = stringResource(Res.string.panel_tool_preview)
    val frame = remember(draft.page, draft.group) { draft.previewBounds() }
    val current by rememberUpdatedState(draft)
    val change by rememberUpdatedState(update)
    val invalid by rememberUpdatedState(reject)
    var gesture by remember { mutableStateOf<PanelGesture?>(null) }
    val shown = gesture?.draft ?: draft
    val shapes = shown.quads.mapIndexed { index, quad ->
        val style = (shown.panels.getOrNull(index)?.style ?: PanelStyle()).resolve(shown.defaults)
        remember(quad, style) { PanelOutline(quad, style) }
    }
    Canvas(
        modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.md)).background(colors.bg)
            .semantics { contentDescription = label }
            .pointerInput(draft.page, draft.group, dividing, gap) {
                if (draft.creating) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) {
                        return@awaitEachGesture
                    }
                    val initial = current
                    val fit = PanelPreviewFit(initial.page, frame, size)
                    if (fit.scale <= 0f) return@awaitEachGesture
                    val from = fit.document(down.position)
                    val radius = if (initial.editable) 10.dp.toPx() / fit.scale else -1f
                    val hit = hitTestPanels(initial.quads, initial.index, from, radius)
                    if (!dividing && hit == PanelHit.None) return@awaitEachGesture
                    val start = if (!dividing && hit is PanelHit.Body) initial.select(hit.panelIndex) else initial
                    val corner = (hit as? PanelHit.Handle)?.corner
                    val extend = 12.dp.toPx() / fit.scale
                    down.consume()
                    var dragging = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val point = event.changes.singleOrNull() ?: break
                            if (point.id != down.id || point.isConsumed || initial != current) break
                            point.consume()
                            if ((point.position - down.position).getDistance() > 2.dp.toPx()) dragging = true
                            if (dragging && start.editable) {
                                val to = fit.document(point.position)
                                gesture = if (dividing) start.divide(from, to, gap, extend)
                                    else PanelGesture(start.drag(corner, to - from))
                            }
                            if (!point.pressed) {
                                val result = gesture
                                when {
                                    result == null -> change(start)
                                    result.draft == null -> invalid()
                                    else -> change(result.draft)
                                }
                                break
                            }
                        }
                    } finally {
                        gesture = null
                    }
                }
            },
    ) {
        val fit = PanelPreviewFit(draft.page, frame, size.toIntSize())
        if (fit.scale <= 0f) return@Canvas
        drawRect(checker, fit.origin, fit.extent)
        withTransform({
            translate(fit.origin.x, fit.origin.y)
            scale(fit.scale, fit.scale, Offset.Zero)
        }) {
            val width = 1.dp.toPx() / fit.scale
            clipRect(0f, 0f, draft.page.width.toFloat(), draft.page.height.toFloat()) {
                for (shape in shapes) shape.fill?.let { drawPath(shape.outer, it) }
                for (shape in shapes) {
                    val ink = shape.ink
                    val hole = shape.hole
                    when {
                        ink == null || ink.alpha == 0f ->
                            drawPath(shape.outer, colors.subText.copy(alpha = .6f), style = Stroke(width))
                        hole == null -> drawPath(shape.outer, ink)
                        else -> clipPath(hole, ClipOp.Difference) { drawPath(shape.outer, ink) }
                    }
                }
            }
            if (!shown.creating && shown.index in shapes.indices) {
                val color = if (gesture?.draft == null && gesture != null) colors.error else colors.accent
                drawPath(shapes[shown.index].outer, color, style = Stroke(width * 1.5f))
            }
        }
        if (!dividing && shown.editable) {
            shown.selected?.quad?.corners?.forEach {
                val at = fit.screen(it)
                drawCircle(colors.accent, 5.dp.toPx(), at)
                drawCircle(colors.panel, 3.dp.toPx(), at)
            }
        }
        gesture?.line?.let { line ->
            val color = if (gesture?.draft == null) colors.error else colors.accent
            drawLine(color, fit.screen(line.start), fit.screen(line.end), 2.dp.toPx())
        }
    }
}
