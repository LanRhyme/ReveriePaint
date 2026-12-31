// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.test.*

class StudioAbrSelectionTest {
    private val fern = StudioAbrChoice("Fern", "Forest", 1, 100, true)
    private val choices = listOf(
        fern,
        StudioAbrChoice("Line", "Ink", 1, 2, false),
        fern.copy(ordinal = 3),
        fern,
        StudioAbrChoice("Ink Wash", "Water", 2, 44, true),
    )

    @Test fun searchCombinesPackAndNameAndPreservesSourceIndicesForDuplicates() {
        val picker = StudioAbrSelection(choices, 3)
        assertTrue(picker.selected.isEmpty())
        assertEquals(3, picker.remaining)
        picker.query = "  iNK "
        assertEquals(listOf(1, 4), picker.matches)
        picker.toggle(4)
        picker.query = "FOREST"
        assertEquals(listOf(0, 2, 3), picker.matches)
        picker.toggle(3)
        picker.toggle(0)
        assertEquals(listOf(0, 3, 4), picker.result().toList())
        picker.query = "  "
        assertEquals(choices.indices.toList(), picker.matches)
        assertEquals(0, picker.remaining)
    }

    @Test fun selectMatchesSkipsAlreadyChosenBrushesAndStopsAtTheRemainingQuota() {
        val picker = StudioAbrSelection(choices, 3)
        picker.toggle(1)
        picker.toggle(0)
        picker.query = "fern"
        assertEquals(listOf(2), picker.next)
        picker.selectMatches()
        assertEquals(setOf(0, 1, 2), picker.selected)
        assertTrue(picker.next.isEmpty())
        picker.toggle(3)
        assertEquals(0, picker.remaining)
        assertFalse(3 in picker.selected)
        picker.toggle(2)
        picker.toggle(3)
        val snapshot = picker.result()
        picker.clear()
        assertEquals(setOf(0, 1, 3), snapshot)
        assertTrue(picker.selected.isEmpty())
        assertEquals("fern", picker.query)
        assertEquals(listOf(0, 2, 3), picker.next)
    }

    @Test fun emptySearchResultsAndOutOfRangeIndicesCannotChangeTheSelection() {
        val picker = StudioAbrSelection(choices, 2)
        picker.toggle(-1)
        picker.toggle(choices.size)
        assertTrue(picker.selected.isEmpty())
        picker.selectMatches()
        assertEquals(setOf(0, 1), picker.selected)
        picker.toggle(1)
        picker.query = "nothing here"
        picker.selectMatches()
        assertTrue(picker.matches.isEmpty())
        assertEquals(setOf(0), picker.result())
        assertEquals(1, picker.remaining)
    }

    @Test fun exhaustedOrEmptyLibrariesHaveNoCandidates() {
        for (capacity in listOf(-1, 0)) {
            val picker = StudioAbrSelection(choices, capacity)
            picker.toggle(0)
            picker.selectMatches()
            assertEquals(0, picker.remaining)
            assertTrue(picker.result().isEmpty())
        }
        val empty = StudioAbrSelection(emptyList(), 3)
        empty.selectMatches()
        assertTrue(empty.next.isEmpty())
        assertTrue(empty.result().isEmpty())
    }
}
