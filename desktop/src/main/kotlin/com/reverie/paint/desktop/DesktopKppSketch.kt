// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.valid
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampSketch

internal fun readKppSketch(xml: String) = with(KppControls(xml, "Sketch")) {
    val width = number("lineWidth", 1.0)
    val density = number("probability", .5)
    val offset = number("offset", 30.0)
    valid(width in 1.0..100.0 && width % 1.0 == 0.0 && density in 0.0..1.0 && offset in 0.0..200.0)
    StampSketch(
        lineWidth = width.toInt(), probability = density.toFloat(), offset = (offset / 100.0).toFloat(),
        simpleMode = flag("simpleMode"), makeConnection = flag("makeConnection", true),
        magnetify = flag("magnetify", true), randomRGB = flag("randomRGB"), randomOpacity = flag("randomOpacity"),
        distanceOpacity = flag("distanceOpacity"), distanceDensity = flag("distanceDensity", true),
        antiAliasing = flag("antiAliasing"), widthScale = strength(StampChannel.LineWidth),
        densityScale = strength(StampChannel.Density), offsetScale = strength(StampChannel.OffsetScale),
    )
}

internal fun StampSketch.writeKpp(set: (String, Any) -> Unit) {
    set("Sketch/lineWidth", lineWidth)
    set("Sketch/probability", probability.toDouble())
    set("Sketch/offset", offset * 100.0)
    set("Sketch/simpleMode", simpleMode)
    set("Sketch/makeConnection", makeConnection)
    set("Sketch/magnetify", magnetify)
    set("Sketch/randomRGB", randomRGB)
    set("Sketch/randomOpacity", randomOpacity)
    set("Sketch/distanceOpacity", distanceOpacity)
    set("Sketch/distanceDensity", distanceDensity)
    set("Sketch/antiAliasing", antiAliasing)
}
