// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.StudioLayoutStyle
import java.util.Properties
import kotlin.test.*

class DesktopToolPinsTest {
    @Test fun emptyAndReorderedRailsPersistWithoutAffectingLayout() {
        val properties = Properties()
        for (mode in WorkspaceMode.entries) {
            for (tools in listOf(emptyList(), listOf("quick_layer", "pan", "line", "eraser"))) {
                val style = StudioLayoutStyle(mode, leftHand = true, pinnedTools = tools)
                properties.storeLayoutStyle(style)
                assertEquals(style, properties.restoreLayoutStyle())
            }
        }
    }

    @Test fun unknownOrDamagedEntriesDoNotCreateDeadButtons() {
        val properties = Properties()
        val defaults = StudioLayoutStyle().pinnedTools
        assertEquals(defaults, properties.restoreLayoutStyle().pinnedTools)
        properties.setProperty("pinned_tools", "unknown,symmetry,plugin")
        assertEquals(defaults, properties.restoreLayoutStyle().pinnedTools)
        properties.setProperty("pinned_tools", "gradient,brush,plugin,quick_oklch,brush")
        assertEquals(listOf("gradient", "brush", "quick_oklch"), properties.restoreLayoutStyle().pinnedTools)
    }
}
