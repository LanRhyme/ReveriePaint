// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition

/** A secondary panel follows its owning rail, including other bars stacked in the same slot. */
fun paintingPopupPlacement(
    position: PanelPosition, inward: Dp, edgeInset: Dp = 16.dp,
): Pair<Alignment, Modifier> {
    val start = position.alignment == PanelAlignment.START
    val end = position.alignment == PanelAlignment.END
    val leading = if (start) edgeInset else 0.dp
    val trailing = if (end) edgeInset else 0.dp
    val alignment = when (position.edge) {
        PanelEdge.TOP -> if (start) Alignment.TopStart else if (end) Alignment.TopEnd else Alignment.TopCenter
        PanelEdge.BOTTOM -> if (start) Alignment.BottomStart else if (end) Alignment.BottomEnd else Alignment.BottomCenter
        PanelEdge.LEFT -> if (start) Alignment.TopStart else if (end) Alignment.BottomStart else Alignment.CenterStart
        PanelEdge.RIGHT -> if (start) Alignment.TopEnd else if (end) Alignment.BottomEnd else Alignment.CenterEnd
    }
    val margin = when (position.edge) {
        PanelEdge.TOP -> Modifier.padding(start = leading, top = inward, end = trailing)
        PanelEdge.BOTTOM -> Modifier.padding(start = leading, bottom = inward, end = trailing)
        PanelEdge.LEFT -> Modifier.padding(start = inward, top = leading, bottom = trailing)
        PanelEdge.RIGHT -> Modifier.padding(end = inward, top = leading, bottom = trailing)
    }
    return alignment to margin
}

enum class PaintingPopup(val width: Dp) {
    Color(280.dp), Layers(300.dp), Brush(320.dp);

    fun placement(floating: FloatingUiConfig?, leftHand: Boolean): Pair<Alignment, Modifier> {
        if (floating != null) {
            val host = when (this) {
                Color -> floating.sliderRailPosition
                Layers -> floating.topBarPosition
                Brush -> floating.toolRailPosition
            }
            return paintingPopupPlacement(host, floating.popupInwardMarginDp(host).dp)
        }
        return when (this) {
            Color -> if (leftHand) Alignment.BottomEnd to Modifier.padding(end = 44.dp, bottom = 16.dp)
                else Alignment.BottomStart to Modifier.padding(start = 44.dp, bottom = 16.dp)
            Layers -> if (leftHand) Alignment.TopStart to Modifier.padding(start = 8.dp, top = 44.dp)
                else Alignment.TopEnd to Modifier.padding(end = 8.dp, top = 44.dp)
            Brush -> if (leftHand) Alignment.CenterEnd to Modifier.padding(end = 48.dp)
                else Alignment.CenterStart to Modifier.padding(start = 48.dp)
        }
    }
}
