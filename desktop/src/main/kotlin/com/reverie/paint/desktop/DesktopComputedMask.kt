// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.desktop.files.supported
import com.reverie.paint.desktop.files.valid
import com.reverie.paint.document.kpp.CurveValue
import com.reverie.paint.document.kpp.KppXml
import com.reverie.paint.model.PaintOpIds
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/** Approximate computed brushes with a solid centre and a smooth falloff to a one-pixel edge. */
internal fun computedMask(
    width: Int, height: Int, hardness: Double, rectangular: Boolean = false, profile: DoubleArray? = null,
): ByteArray {
    val fade = maxOf(1.0 - hardness, 2.0 / minOf(width, height))
    return ByteArray(width * height) { index ->
        val x = (index % width + .5) * 2.0 / width - 1.0
        val y = (index / width + .5) * 2.0 / height - 1.0
        val distance = if (rectangular) maxOf(abs(x), abs(y)) else sqrt(x * x + y * y)
        val coverage = ((1.0 - distance) / fade).coerceIn(0.0, 1.0)
        val value = if (profile == null) coverage * coverage * (3.0 - 2.0 * coverage)
            else if (distance >= 1) 0.0 else profile[(distance * profile.lastIndex).roundToInt()]
        (255 * value).roundToInt().toByte()
    }
}

internal fun DesktopKppPreset.computedTip(name: String): ImportedTip {
    val p = params
    // Path engines never sample a tip. Keep only a small opaque compatibility mask.
    if (p.paintOpId == PaintOpIds.CURVE) return ImportedTip(name, 1, 1, byteArrayOf(-1))
    if (p.paintOpId == PaintOpIds.ROUND_MARKER) return ImportedTip(name, 512, 512, computedMask(512, 512, 1.0))
    valid(p.ratio.isFinite() && p.fade.isFinite() && p.tipDensity.isFinite() && p.tipRandomness.isFinite())
    val width = 512
    val height = (width * p.ratio.coerceIn(.002, 1.0)).roundToInt()
    val profile = when (p.tipMaskType) {
        1 -> DoubleArray(1025) { index ->
            val radius = index / 1024.0
            exp(-4.0 * radius * radius) * (1.0 - radius * radius)
        }
        2 -> softnessProfile(KppXml.maskGenAttr(xml, "softness_curve"))
        else -> null
    }
    val mask = computedMask(width, height, p.fade, p.tipShape == 1, profile)
    // Portable tips persist one mask. Make the approximation repeatable across previews and imports.
    if (p.tipDensity < 1 || p.tipRandomness > 0) {
        val random = Random(0)
        val strength = p.tipRandomness.coerceIn(0.0, 1.0)
        for (index in mask.indices) {
            val coverage = mask[index].toInt() and 255
            if (coverage == 0) continue
            val noise = if (random.nextDouble() < p.tipDensity) 1.0 - random.nextDouble() * strength else 0.0
            mask[index] = (coverage * noise).roundToInt().toByte()
        }
    }
    supported(mask.any { it != 0.toByte() })
    return ImportedTip(name, width, height, mask)
}

private fun softnessProfile(curve: String?): DoubleArray? {
    if (curve == null || curve.length > 8192) return null
    val points = CurveValue.points(curve).filter { it.first in 0.0..1.0 && it.second in 0.0..1.0 }
        .sortedBy { it.first }.distinctBy { it.first }
    if (points.size < 2) return null
    var segment = 0
    return DoubleArray(1025) { index ->
        val radius = index / 1024.0
        while (segment + 2 < points.size && points[segment + 1].first < radius) segment++
        val (x0, y0) = points[segment]
        val (x1, y1) = points[segment + 1]
        y0 + (y1 - y0) * ((radius - x0) / (x1 - x0)).coerceIn(0.0, 1.0)
    }
}
