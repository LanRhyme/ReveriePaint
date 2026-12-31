// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.test.*

class StudioStampBundleSelectionTest {
    private val ids = listOf("leaf", "ink", "rain")

    @Test fun partialSelectionsCanReturnToTheActiveTipWithoutChangingIt() {
        val selection = StampBundleSelection(ids, "ink")
        assertEquals(setOf("ink"), selection.selected)
        selection.selectAll(true)
        assertTrue(selection.allSelected)
        selection.toggle("ink")
        assertEquals(setOf("leaf", "rain"), selection.selected)
        assertFalse(selection.allSelected)
        selection.selectCurrent()
        assertEquals(setOf("ink"), selection.selected)
        selection.selectAll(false)
        assertTrue(selection.selected.isEmpty())
        assertEquals("ink", selection.current)
    }

    @Test fun builtInAndUnavailableTipsNeverEnterTheBundle() {
        for (current in listOf(null, "gone")) {
            val selection = StampBundleSelection(ids, current)
            assertNull(selection.current)
            assertTrue(selection.selected.isEmpty())
            selection.toggle("gone")
            selection.toggle("rain")
            selection.selectCurrent()
            assertEquals(setOf("rain"), selection.selected)
            selection.selectAll(true)
            assertEquals(ids.toSet(), selection.selected)
        }
        val empty = StampBundleSelection(emptyList(), "ink")
        empty.selectAll(true)
        assertFalse(empty.allSelected)
        assertTrue(empty.selected.isEmpty())
    }
}
