// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.UndoLimits
import kotlin.test.*

class DesktopUndoLimitTest {
    @AfterTest fun close() {
        Core.setUndoLimit(UndoLimits.DEFAULT)
        Core.closeDocument()
    }

    @Test fun keepsTheNewestChangesAndPreservesPendingRedosWhenTheLimitChanges() {
        assertTrue(Core.newDocument(16, 16, 0))
        Core.setUndoLimit(200)
        repeat(210) { assertTrue(Core.renameLayer(0, "step ${it + 1}")) }
        assertEquals(200, Core.info().undoCount)
        repeat(35) { assertTrue(Core.undo()) }
        val previous = Core.info()
        Core.setUndoLimit(30)
        assertEquals(previous.copy(undoCount = 30), Core.info())
        repeat(35) { assertTrue(Core.redo()) }
        assertEquals(30, Core.info().undoCount)
        assertEquals("step 210", Core.info().layers.single().name)
        repeat(30) { assertTrue(Core.undo()) }
        assertFalse(Core.undo())
        assertEquals("step 180", Core.info().layers.single().name)
        assertTrue(Core.renameLayer(0, "fork"))
        assertFalse(Core.redo())
    }

    @Test fun usesTheAndroidBoundsForCorruptSettingsAndAllFourPresets() {
        for ((raw, expected) in listOf(-1 to 10, 30 to 30, 50 to 50, 100 to 100, 200 to 200, 999 to 200)) {
            assertEquals(expected, UndoLimits.normalize(raw))
            assertTrue(Core.newDocument(16, 16, 0))
            Core.setUndoLimit(raw)
            repeat(expected + 3) { assertTrue(Core.renameLayer(0, "edit $it")) }
            assertEquals(expected, Core.info().undoCount)
        }
        assertEquals(50, UndoLimits.normalize(null))
    }
}
