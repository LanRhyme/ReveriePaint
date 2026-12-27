// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition

/** Positions use the same IDs as Android's persisted stacking order. All distances are unscaled dp. */
class FloatingRailSlots(config: FloatingUiConfig) {
    val positions = mapOf(
        "TOPBAR" to config.topBarPosition,
        "TOOLRAIL" to config.toolRailPosition,
        "SLIDERRAIL" to config.sliderRailPosition,
    )
    private val groups = positions.keys.sortedBy { id -> config.panelOrder.indexOf(id).let { if (it < 0) 99 else it } }
        .groupBy(positions::getValue)

    fun layer(id: String) = groups.getValue(positions.getValue(id)).indexOf(id)

    fun inwardOffset(id: String) = layer(id) * if (positions.getValue(id).edge.isHorizontal) 46 else 48

    /** Vertical rails keep their corner. An adjoining horizontal rail yields by one capsule and a gap. */
    fun cornerOffset(pos: PanelPosition): Int {
        if (pos.edge.isVertical || pos.alignment == PanelAlignment.CENTER) return 0
        val side = if (pos.alignment == PanelAlignment.START) PanelEdge.LEFT else PanelEdge.RIGHT
        val end = if (pos.edge == PanelEdge.TOP) PanelAlignment.START else PanelAlignment.END
        return if (PanelPosition(side, end) in groups) 44 else 0
    }
}
