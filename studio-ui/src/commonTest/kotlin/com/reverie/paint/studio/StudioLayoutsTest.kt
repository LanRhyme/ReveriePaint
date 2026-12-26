// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.workspace.*
import com.reverie.paint.model.workspace.DockItem.*
import kotlin.test.*

class StudioLayoutsTest {
    @Test fun presetsKeepTheCanvasAndEverySupportedPanelExactlyOnce() {
        for ((w, h) in listOf(1280f to 830f, 700f to 550f, 280f to 200f, 0f to Float.NaN)) {
            for (preset in StudioLayoutPreset.entries) {
                val layout = preset.create(w, h)
                val all = layout.items + layout.hidden.map { it.item }
                assertEquals(Workspace.default().items.toSet(), all.toSet())
                assertEquals(all.size, all.distinct().size)
                assertTrue(layout.visible(CANVAS))
                assertFalse(layout.locked)
            }
        }
    }

    @Test fun adaptiveKeepsTheDefaultOnLargeScreensAndCombinesEditorsOnSmallScreens() {
        assertEquals(Workspace.default(), StudioLayoutPreset.Adaptive.create(1280f, 830f))
        val small = StudioLayoutPreset.Adaptive.create(700f, 530f)
        assertEquals(Tabs(listOf(LAYERS, BRUSH, COLOR)), small.find(LAYERS))
        assertTrue(small.focus(COLOR).visible(COLOR))
    }

    @Test fun canvasFirstKeepsTheToolbarAndRestorePositions() {
        val layout = StudioLayoutPreset.CanvasFirst.create(1100f, 750f)
        assertEquals(setOf(TOP, TOOLS, SLIDERS, CANVAS), layout.items.toSet())
        assertEquals(setOf(COLOR, LAYERS, BRUSH), layout.hidden.map { it.item }.toSet())
        assertEquals(Workspace.default(), layout.focus(COLOR).focus(LAYERS).focus(BRUSH).focus(LAYERS))
    }

    @Test fun leftHandedMirrorsColumnsWithoutInvertingTopAndBottom() {
        for ((w, h) in listOf(1200f to 820f, 720f to 520f)) {
            val layout = DockGeometry(StudioLayoutPreset.LeftHanded.create(w, h), w, h)
            fun rect(item: DockItem) = layout.cells.single { item in it.node.items }.bounds
            assertTrue(rect(LAYERS).x < rect(CANVAS).x)
            assertTrue(rect(TOOLS).x > rect(CANVAS).x)
            assertTrue(rect(TOOLS).y < rect(SLIDERS).y)
            assertEquals(0f, rect(TOP).y)
        }
    }

    @Test fun floatingPanelsFitInsideTheWindowAndLeaveTheCanvasFullWidth() {
        val layout = StudioLayoutPreset.Floating.create(1280f, 830f)
        assertEquals(3, layout.windows.size)
        assertEquals(listOf(TOP, CANVAS), layout.main.items)
        for ((w, h) in listOf(1280f to 830f, 760f to 510f)) {
            val geometry = DockGeometry(layout, w, h)
            assertEquals(w, geometry.viewport.bounds.w)
            for ((_, box) in geometry.floating) {
                assertTrue(box.x >= 0 && box.y >= 0)
                assertTrue(box.x + box.w <= w && box.y + box.h <= h)
            }
        }
    }
}
