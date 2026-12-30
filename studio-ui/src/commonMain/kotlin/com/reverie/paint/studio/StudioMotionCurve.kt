// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.MotionBezier
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.abs
import kotlin.math.roundToInt

/** REVP stores two cubic Bézier control handles. A handle may cross the other in X. */
internal class MotionCurvePlot(width: Float, height: Float, private val padding: Float) {
    private val w = (width - padding * 2f).coerceAtLeast(1f)
    private val h = (height - padding * 2f).coerceAtLeast(1f)
    fun point(x: Float, y: Float) = Offset(padding + x * w, padding + (1f - y) * h)
    fun handle(curve: MotionBezier, first: Boolean): Offset =
        if (first) point(curve.x1, curve.y1) else point(curve.x2, curve.y2)

    fun move(curve: MotionBezier, first: Boolean, target: Offset): MotionBezier {
        val x = ((target.x - padding) / w).coerceIn(0f, 1f)
        val y = (1f - (target.y - padding) / h).coerceIn(0f, 1f)
        return if (first) curve.copy(x1 = x, y1 = y) else curve.copy(x2 = x, y2 = y)
    }
}

@Composable
internal fun MotionCurveEditor(initial: MotionBezier, dismiss: () -> Unit, commit: (MotionBezier) -> Unit) {
    var curve by remember(initial) { mutableStateOf(initial) }
    var first by remember { mutableStateOf(true) }
    var time by remember { mutableFloatStateOf(.5f) }
    val progress = curve.map(time.toDouble())
    val colors = RevoTheme.colors
    val title = stringResource(Res.string.anim_motion_curve_title)
    val hint = stringResource(Res.string.anim_motion_curve_hint)
    RevoDialogSurface(dismiss, maxWidth = 468.dp) {
        Text(title, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(hint, color = colors.subText, fontSize = 12.sp)
            MotionGraph(
                curve, first, time, progress, Modifier.fillMaxWidth().height(220.dp)
                    .semantics { contentDescription = hint },
            ) { select, value ->
                first = select
                curve = value
            }
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RevoChip(stringResource(Res.string.anim_motion_curve_start), { first = true }, selected = first)
                RevoChip(stringResource(Res.string.anim_motion_curve_end), { first = false }, selected = !first)
                Spacer(Modifier.weight(1f))
                val x = if (first) curve.x1 else curve.x2
                val y = if (first) curve.y1 else curve.y2
                PaintingSliderReadout("X " + motionNumber(x), x, 0f..1f, decimals = 4) {
                    curve = if (first) curve.copy(x1 = it) else curve.copy(x2 = it)
                }
                PaintingSliderReadout("Y " + motionNumber(y), y, 0f..1f, decimals = 4) {
                    curve = if (first) curve.copy(y1 = it) else curve.copy(y2 = it)
                }
            }
            val sample = stringResource(
                Res.string.anim_motion_curve_sample, (time * 100).roundToInt(), (progress * 100).roundToInt(),
            )
            Text(sample, color = colors.text, fontSize = 12.sp)
            RevoSlider(
                time, { time = it },
                Modifier.fillMaxWidth().height(26.dp).semantics { contentDescription = sample },
            )
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton({ curve = MotionBezier.Default }) { Text(stringResource(Res.string.common_reset)) }
            RevoTextButton(dismiss) { Text(stringResource(Res.string.common_cancel)) }
            RevoButton({ commit(curve) }, enabled = curve.valid()) { Text(stringResource(Res.string.common_apply)) }
        }
    }
}

@Composable
private fun MotionGraph(
    curve: MotionBezier, first: Boolean, time: Float, progress: Float, modifier: Modifier,
    change: (Boolean, MotionBezier) -> Unit,
) {
    val colors = RevoTheme.colors
    val path = remember { Path() }
    val selected by rememberUpdatedState(first)
    val current by rememberUpdatedState(curve)
    val submit by rememberUpdatedState(change)
    Canvas(
        modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val plot = MotionCurvePlot(size.width.toFloat(), size.height.toFloat(), 18.dp.toPx())
                val start = current
                val a = (plot.handle(start, true) - down.position).getDistance()
                val b = (plot.handle(start, false) - down.position).getDistance()
                val radius = 26.dp.toPx()
                val useFirst = if (minOf(a, b) <= radius && abs(a - b) > 2.dp.toPx()) a < b else selected
                val gap = plot.handle(start, useFirst) - down.position
                val offset = if (gap.getDistance() <= radius) gap else Offset.Zero
                down.consume()
                submit(useFirst, plot.move(start, useFirst, down.position + offset))
                while (true) {
                    val pointer = awaitPointerEvent().changes.singleOrNull { it.id == down.id } ?: break
                    if (pointer.isConsumed) break
                    pointer.consume()
                    submit(useFirst, plot.move(start, useFirst, pointer.position + offset))
                    if (!pointer.pressed) break
                }
            }
        },
    ) {
        val plot = MotionCurvePlot(size.width, size.height, 18.dp.toPx())
        val start = plot.point(0f, 0f)
        val end = plot.point(1f, 1f)
        val a = plot.handle(curve, true)
        val b = plot.handle(curve, false)
        val grid = colors.subText.copy(.24f)
        for (i in 0..4) {
            val t = i / 4f
            drawLine(grid, plot.point(0f, t), plot.point(1f, t), 1.dp.toPx())
            drawLine(grid, plot.point(t, 0f), plot.point(t, 1f), 1.dp.toPx())
        }
        drawLine(grid, start, end, 1.dp.toPx())
        drawLine(colors.subText, start, a, 1.5.dp.toPx())
        drawLine(colors.subText, end, b, 1.5.dp.toPx())
        path.reset()
        path.moveTo(start.x, start.y)
        path.cubicTo(a.x, a.y, b.x, b.y, end.x, end.y)
        drawPath(path, colors.accent, style = Stroke(3.dp.toPx()))
        val sample = plot.point(time, progress)
        drawLine(colors.accent, plot.point(time, 0f), sample, 1.dp.toPx())
        drawLine(colors.accent, plot.point(0f, progress), sample, 1.dp.toPx())
        drawCircle(colors.text, 4.dp.toPx(), sample)
        fun handle(point: Offset, active: Boolean) {
            val tint = if (active) colors.accent else colors.subText
            drawCircle(colors.panel, 8.dp.toPx(), point)
            drawCircle(tint, 8.dp.toPx(), point, style = Stroke(2.dp.toPx()))
            if (active) drawCircle(tint, 4.dp.toPx(), point)
        }
        handle(if (first) b else a, false)
        handle(if (first) a else b, true)
    }
}
