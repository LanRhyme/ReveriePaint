// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.valid
import com.reverie.paint.document.kpp.KppSensors
import com.reverie.paint.studio.HatchStyle
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampHatching

internal fun readKppHatching(xml: String) = with(KppControls(xml, "Hatching")) {
    val styles = HatchStyle.entries.filter { flag("bool_${it.kppKey}") }
    val intervals = number("separationintervals", 2.0)
    valid(styles.size <= 1 && intervals in 2.0..7.0 && intervals % 1.0 == 0.0)
    val cross = strength(StampChannel.Crosshatching, -1f)
    val key = StampChannel.Crosshatching.kppKey
    val random = cross >= 0f && KppSensors.useCurve(xml, key) &&
        "fuzzy" in KppSensors.sensorIds(KppSensors.sensorXml(xml, key))
    StampHatching(
        angle = number("angle", -60.0).toFloat(),
        separation = number("separation", 6.0).toFloat(),
        thickness = number("thickness", 1.0).toFloat(),
        originX = number("origin_x", 50.0).toFloat(),
        originY = number("origin_y", 50.0).toFloat(),
        style = styles.firstOrNull() ?: HatchStyle.Parallel,
        intervals = intervals.toInt(),
        antialias = flag("bool_antialias"),
        subpixel = flag("bool_subpixelprecision"),
        background = flag("bool_opaquebackground"),
        randomCross = random,
        angleScale = strength(StampChannel.HatchAngle, -1f),
        separationScale = strength(StampChannel.Separation, -1f),
        thicknessScale = strength(StampChannel.Thickness, -1f),
        crossScale = cross,
    ).also { valid(it.valid) }
}

internal fun StampHatching.writeKpp(set: (String, Any) -> Unit) {
    set("Hatching/Version", 2)
    set("Hatching/angle", angle)
    set("Hatching/separation", separation)
    set("Hatching/thickness", thickness)
    set("Hatching/origin_x", originX)
    set("Hatching/origin_y", originY)
    set("Hatching/separationintervals", intervals)
    set("Hatching/bool_antialias", antialias)
    set("Hatching/bool_subpixelprecision", subpixel)
    set("Hatching/bool_opaquebackground", background)
    for (option in HatchStyle.entries) set("Hatching/bool_${option.kppKey}", option == style)
}
