/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.animation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.model.MotionBezier
import com.reverie.paint.ui.theme.Theme
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoChip
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTextButton

@Composable
internal fun MotionCurveDialog(initial: MotionBezier, dismiss: () -> Unit, apply: (MotionBezier) -> Unit) {
    var curve by remember { mutableStateOf(initial) }
    var first by remember { mutableStateOf(true) }
    var time by remember { mutableFloatStateOf(0.5f) }
    val progress = curve.map(time.toDouble())
    val colors = Theme.current
    val path = remember { Path() }
    RevoDialogSurface(onDismissRequest = dismiss, maxWidth = 400.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.anim_motion_curve_title), Modifier.weight(1f), color = colors.text,
                fontSize = 16.sp)
            RevoTextButton(onClick = { curve = MotionBezier.Default }) {
                Text(stringResource(R.string.common_reset), fontSize = 12.sp)
            }
        }
        Text(stringResource(R.string.anim_motion_curve_hint), color = colors.subText, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        Canvas(
            Modifier.fillMaxWidth().weight(1f, fill = false).height(200.dp)
                .background(colors.panel, RoundedCornerShape(Theme.corners.card))
                .pointerInput(Unit) {
                    val pad = 20.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val w = size.width - pad * 2
                        val h = size.height - pad * 2
                        if (w <= 0 || h <= 0) return@awaitEachGesture
                        val base = curve
                        val a = Offset(pad + w * base.x1, pad + h * (1f - base.y1))
                        val b = Offset(pad + w * base.x2, pad + h * (1f - base.y2))
                        val da = (down.position - a).getDistance()
                        val db = (down.position - b).getDistance()
                        if (minOf(da, db) <= 26.dp.toPx() && kotlin.math.abs(da - db) > 2.dp.toPx()) {
                            first = da < db
                        }
                        val start = if (first) a else b
                        val offset = if ((start - down.position).getDistance() < 26.dp.toPx()) {
                            start - down.position
                        } else Offset.Zero
                        fun move(position: Offset) {
                            val p = position + offset
                            val x = ((p.x - pad) / w).coerceIn(0f, 1f)
                            val y = (1f - (p.y - pad) / h).coerceIn(0f, 1f)
                            curve = if (first) base.copy(x1 = x, y1 = y) else base.copy(x2 = x, y2 = y)
                        }
                        move(down.position)
                        do {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            move(change.position)
                        } while (change.pressed)
                    }
                },
        ) {
            val pad = 20.dp.toPx()
            val w = size.width - pad * 2
            val h = size.height - pad * 2
            if (w <= 0 || h <= 0) return@Canvas
            fun point(x: Float, y: Float) = Offset(pad + w * x, pad + h * (1f - y))
            val start = point(0f, 0f)
            val end = point(1f, 1f)
            val a = point(curve.x1, curve.y1)
            val b = point(curve.x2, curve.y2)
            for (i in 0..4) {
                val t = i / 4f
                drawLine(colors.gridLine, point(t, 0f), point(t, 1f), 1.dp.toPx())
                drawLine(colors.gridLine, point(0f, t), point(1f, t), 1.dp.toPx())
            }
            drawLine(colors.subText.copy(alpha = 0.25f), start, end, 1.dp.toPx())
            drawLine(colors.subText, start, a, 1.5.dp.toPx())
            drawLine(colors.subText, end, b, 1.5.dp.toPx())
            path.rewind()
            path.moveTo(start.x, start.y)
            path.cubicTo(a.x, a.y, b.x, b.y, end.x, end.y)
            drawPath(path, colors.accent, style = Stroke(3.dp.toPx()))
            val probe = point(time, progress)
            val guide = colors.accent.copy(alpha = 0.55f)
            drawLine(guide, point(time, 0f), probe, 1.dp.toPx())
            drawLine(guide, point(0f, progress), probe, 1.dp.toPx())
            drawCircle(colors.text, 4.dp.toPx(), probe)
            drawCircle(colors.accent, 3.dp.toPx(), start)
            drawCircle(colors.accent, 3.dp.toPx(), end)
            fun handle(p: Offset, active: Boolean) {
                drawCircle(colors.panel, 8.dp.toPx(), p)
                drawCircle(if (active) colors.accent else colors.subText, 8.dp.toPx(), p,
                    style = Stroke(2.dp.toPx()))
                if (active) drawCircle(colors.accent, 4.dp.toPx(), p)
            }
            handle(if (first) b else a, false)
            handle(if (first) a else b, true)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            RevoChip(stringResource(R.string.anim_motion_curve_start), { first = true }, selected = first)
            RevoChip(stringResource(R.string.anim_motion_curve_end), { first = false }, selected = !first)
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.anim_motion_curve_coords,
                if (first) curve.x1 else curve.x2, if (first) curve.y1 else curve.y2),
                color = colors.subText, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.anim_motion_curve_sample, (time * 100).roundToInt(), (progress * 100).roundToInt()),
            color = colors.text, fontSize = 12.sp)
        RevoSlider(time, { time = it }, modifier = Modifier.fillMaxWidth().height(20.dp))
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            RevoTextButton(onClick = dismiss) { Text(stringResource(R.string.common_cancel)) }
            RevoTextButton(onClick = { apply(curve) }, primary = true) { Text(stringResource(R.string.common_apply)) }
        }
    }
}
