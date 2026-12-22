// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspacePreviewTest {
    private val defaults = FloatingUiConfig()

    @Test
    fun `attached rails have a gap and mirror for left handed use`() {
        val right = WorkspacePreview.bars(WorkspaceMode.ATTACHED, defaults, false, 5)
        val left = WorkspacePreview.bars(WorkspaceMode.ATTACHED, defaults, true, 5)
        val tools = right.getValue(DockItem.TOOLS)
        val sliders = right.getValue(DockItem.SLIDERS)
        assertTrue(tools.y > 0 && tools.y + tools.h < sliders.y)
        assertEquals(WorkspacePreview.HEIGHT, sliders.y + sliders.h, .01f)
        for ((item, rect) in right) {
            assertEquals(WorkspacePreview.WIDTH - rect.w - rect.x, left.getValue(item).x, .01f)
        }
    }

    @Test
    fun `same slot follows saved stacking order on each edge`() {
        for (edge in PanelEdge.entries) {
            val pos = PanelPosition(edge, PanelAlignment.CENTER)
            val config = defaults.copy(
                toolRailPosition = pos, sliderRailPosition = pos, topBarPosition = pos,
                panelOrder = listOf("SLIDERRAIL", "TOPBAR", "TOOLRAIL"),
            )
            val bars = WorkspacePreview.bars(WorkspaceMode.FLOATING, config, false, 5)
            fun depth(item: DockItem): Float = with(bars.getValue(item)) {
                when (edge) {
                    PanelEdge.TOP -> y
                    PanelEdge.BOTTOM -> WorkspacePreview.HEIGHT - y - h
                    PanelEdge.LEFT -> x
                    PanelEdge.RIGHT -> WorkspacePreview.WIDTH - x - w
                }
            }
            assertTrue(depth(DockItem.SLIDERS) < depth(DockItem.TOP))
            assertTrue(depth(DockItem.TOP) < depth(DockItem.TOOLS))
        }
    }

    @Test
    fun `custom bar moves clear of corner tools and remains in view at maximum size`() {
        val config = defaults.copy(
            topBarPosition = PanelPosition(PanelEdge.TOP, PanelAlignment.START),
            scale = 1.4f, marginDp = 48,
        )
        val bars = WorkspacePreview.bars(WorkspaceMode.FLOATING, config, false, 8)
        val top = bars.getValue(DockItem.TOP)
        val tools = bars.getValue(DockItem.TOOLS)
        assertTrue(top.x > tools.x + tools.w)
        assertTrue(top.w > WorkspacePreview.bars(WorkspaceMode.FLOATING, config, false, 5).getValue(DockItem.TOP).w)
        for (edge in PanelEdge.entries) {
            val vertical = config.copy(topBarPosition = PanelPosition(edge, PanelAlignment.END))
            for (rect in WorkspacePreview.bars(WorkspaceMode.FLOATING, vertical, false, 200).values) {
                assertTrue(rect.x >= 0 && rect.y >= 0)
                assertTrue(rect.x + rect.w <= WorkspacePreview.WIDTH && rect.y + rect.h <= WorkspacePreview.HEIGHT)
            }
        }
    }

    @Test
    fun `studio shows the canvas next to color and layers independently of floating preferences`() {
        val layout = WorkspacePreview.bars(WorkspaceMode.STUDIO, defaults.copy(scale = .7f), true, 6)
        val color = layout.getValue(DockItem.COLOR)
        val layers = layout.getValue(DockItem.LAYERS)
        val canvas = layout.getValue(DockItem.CANVAS)
        assertTrue(color.x > canvas.x + canvas.w)
        assertTrue(layers.y > color.y + color.h)
        assertEquals(color.x, layers.x, .01f)
    }
}
