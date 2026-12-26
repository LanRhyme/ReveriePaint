// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import kotlin.test.*

class ToolRailFitTest {
    @Test fun shortWindowCanWrapToolsAboveSlidersWithoutMutatingLayout() {
        val workspace = Workspace.default()
        val metrics = RailMetrics(toolCount = 13, wrapTools = true)
        val geometry = DockGeometry(workspace, 800f, 504f, rails = metrics)
        val tools = geometry.cells.single { DockItem.TOOLS in it.node.items }
        val sliders = geometry.cells.single { DockItem.SLIDERS in it.node.items }
        val flow = metrics.flow(tools.node as Rail, tools.bounds)
        assertTrue(flow.vertical)
        assertEquals(2, flow.lanes)
        assertTrue(tools.bounds.h >= TAB_GRIP + 7 * 32f)
        assertTrue(sliders.bounds.h >= 196f)
        assertEquals(Workspace.default(), workspace)
        val wide = DockGeometry(workspace, 1280f, 764f, rails = metrics)
        assertEquals(BAR_SIZE, wide.cells.single { DockItem.TOOLS in it.node.items }.bounds.w)
        val phone = DockGeometry(workspace, 800f, 504f, rails = RailMetrics(13))
        assertEquals(BAR_SIZE, phone.cells.single { DockItem.TOOLS in it.node.items }.bounds.w)
    }
}
