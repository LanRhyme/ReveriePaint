// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.valid
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampCurveBrush
import kotlin.math.roundToInt

internal fun readKppCurveBrush(xml: String) = with(KppControls(xml, "Curve")) {
    val history = number("strokeHistorySize", 30.0)
    valid(history % 1.0 == 0.0)
    StampCurveBrush(
        history = history.toInt(),
        makeConnection = flag("makeConnection"),
        smoothing = flag("smoothing"),
        curvesOpacity = number("curvesOpacity", 1.0).toFloat(),
        widthScale = strength(StampChannel.LineWidth),
        opacityScale = strength(StampChannel.CurvesOpacity),
    ).also { valid(it.valid) }
}

internal fun StampCurveBrush.writeKpp(diameter: Float, set: (String, Any) -> Unit) {
    set("Curve/lineWidth", diameter.roundToInt().coerceAtLeast(1))
    set("Curve/strokeHistorySize", history)
    set("Curve/makeConnection", makeConnection)
    set("Curve/smoothing", smoothing)
    set("Curve/curvesOpacity", curvesOpacity)
}
