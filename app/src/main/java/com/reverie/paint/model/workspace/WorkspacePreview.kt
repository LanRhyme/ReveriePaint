// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge

internal object WorkspacePreview {
    // A 1200 × 800 dp tablet with an empty portrait sheet. No document, engine or gesture handlers.
    const val WIDTH = 1200f
    const val HEIGHT = 800f
    val studio = DockGeometry(Workspace.default(), WIDTH, HEIGHT).cells.associate {
        it.node.items.first() to it.bounds
    }

    fun bars(
        mode: WorkspaceMode,
        config: FloatingUiConfig,
        leftHand: Boolean,
        buttons: Int,
    ): Map<DockItem, DockRect> =
        when (mode) {
            WorkspaceMode.STUDIO -> studio
            WorkspaceMode.FLOATING -> config.previewBars(buttons.coerceIn(5, 21))
            WorkspaceMode.ATTACHED -> {
                val x = if (leftHand) WIDTH - 38f else 0f
                mapOf(
                    DockItem.TOP to DockRect(if (leftHand) 0f else WIDTH - 176f, 0f, 176f, 38f),
                    DockItem.TOOLS to DockRect(x, 112f, 38f, 200f),
                    DockItem.SLIDERS to DockRect(x, 360f, 38f, 440f),
                )
            }
        }

    private fun FloatingUiConfig.previewBars(buttons: Int): Map<DockItem, DockRect> {
        val positions = mapOf(
            "TOPBAR" to topBarPosition, "TOOLRAIL" to toolRailPosition, "SLIDERRAIL" to sliderRailPosition,
        )
        val zoom = (if (scale.isFinite()) scale.coerceIn(.7f, 1.4f) else 1f) * 1.13f
        val margin = marginDp.coerceIn(8, 48) * zoom
        val thickness = 36f * zoom
        val order = (panelOrder + FloatingUiConfig.DEFAULT_PANEL_ORDER).distinct()
        fun bar(id: String, length: Float): DockRect {
            val pos = positions.getValue(id)
            val horizontal = pos.edge.isHorizontal
            val layer = order.takeWhile { it != id }.count { positions[it] == pos }
            val depth = margin + layer * (if (horizontal) 46f else 48f) * zoom
            val axis = if (horizontal) WIDTH else HEIGHT
            val span = minOf(length * zoom, axis - 2 * margin)
            val corner = if (horizontal && positions.values.any {
                it.edge.isVertical && it.alignment != PanelAlignment.CENTER &&
                    (it.edge == PanelEdge.LEFT) == (pos.alignment == PanelAlignment.START) &&
                    (it.alignment == PanelAlignment.START) == (pos.edge == PanelEdge.TOP)
            }) 44f * zoom else 0f
            val along = when (pos.alignment) {
                PanelAlignment.START -> margin + corner
                PanelAlignment.CENTER -> (axis - span) / 2
                PanelAlignment.END -> axis - margin - corner - span
            }.coerceIn(0f, axis - span)
            return when (pos.edge) {
                PanelEdge.TOP -> DockRect(along, depth, span, thickness)
                PanelEdge.BOTTOM -> DockRect(along, HEIGHT - depth - thickness, span, thickness)
                PanelEdge.LEFT -> DockRect(depth, along, thickness, span)
                PanelEdge.RIGHT -> DockRect(WIDTH - depth - thickness, along, thickness, span)
            }
        }
        return mapOf(
            DockItem.TOP to bar("TOPBAR", buttons * 34f + 6),
            DockItem.TOOLS to bar("TOOLRAIL", 200f),
            DockItem.SLIDERS to bar("SLIDERRAIL", 440f),
        )
    }
}
