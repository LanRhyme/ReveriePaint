// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.PuppetWarpGeometry
import kotlin.math.cos
import kotlin.math.sin

/** Draw the topology of the displayed preview. Pending solutions do not yet have a corresponding image. */
internal fun DrawScope.drawPuppetWire(frame: TransformFrame, preview: StudioPuppetPreview, wire: Path) {
    if (!preview.hasMesh) return
    val indices = preview.mesh.triIndices
    val verts = preview.deformed
    wire.reset()
    for (i in 0 until preview.mesh.numTris) {
        for (j in 0..2) {
            val v = indices[i * 3 + j] * 2
            val p = frame.screen(Offset(verts[v], verts[v + 1]))
            if (j == 0) wire.moveTo(p.x, p.y) else wire.lineTo(p.x, p.y)
        }
        wire.close()
    }
    drawPath(wire, Color(0x30181B22), style = Stroke(1.4.dp.toPx()))
    drawPath(wire, Color(0x66AAB3C2), style = Stroke(.8.dp.toPx()))
}

internal fun DrawScope.drawPuppetPins(frame: TransformFrame, plan: StudioPuppet, selected: Int, accent: Color) {
    if (frame.fit <= 0f || !frame.fit.isFinite()) return
    val radius = 7.dp.toPx()
    val ringRadius = PuppetWarpGeometry.ROT_RING_RADIUS_DP.dp.toPx()
    val shadow = Stroke(2.dp.toPx())
    val rim = Stroke(1.4.dp.toPx())
    plan.pins.forEachIndexed { i, pin ->
        val point = Offset(pin.curX, pin.curY)
        val center = frame.screen(point)
        if (i == selected) {
            drawCircle(accent.copy(alpha = .25f), ringRadius, center, style = Stroke(1.6.dp.toPx()))
            drawCircle(accent.copy(alpha = .85f), ringRadius, center, style = Stroke(1.dp.toPx()))
            val arm = Offset(cos(pin.rotationRad), sin(pin.rotationRad)) * (ringRadius / frame.fit)
            val knob = frame.screen(point + arm)
            val knobRadius = 4.5.dp.toPx()
            drawLine(accent.copy(alpha = .7f), center, knob, 1.dp.toPx())
            drawCircle(accent, knobRadius, knob)
            drawCircle(Color.White, knobRadius * .45f, knob)
        }
        val fill = when {
            pin.depth > 0 -> Color(0xFFDCE7DC)
            pin.depth < 0 -> Color(0xFFE8D8D8)
            else -> Color(0xFFD8DEE8)
        }
        drawCircle(Color(0x55181B22), radius, center, style = shadow)
        drawCircle(fill, radius, center)
        drawCircle(if (i == selected) accent else Color(0xFFE8ECF2), radius, center, style = rim)
        drawCircle(if (i == selected) accent else Color(0xFF2B313C), radius * .36f, center)
    }
}
