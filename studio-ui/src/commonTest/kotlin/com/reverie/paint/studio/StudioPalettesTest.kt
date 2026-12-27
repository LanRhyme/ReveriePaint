// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Color
import com.reverie.paint.model.PaintingColorDefaults
import kotlin.test.*

class StudioPalettesTest {
    private val library = StudioPalettes()

    @Test fun defaultHistoryCanBeClearedWithoutReseedingAfterRestore() {
        assertEquals(PaintingColorDefaults.recent, library.quickRecent)
        library.addRecent(Color.Red)
        assertEquals("#FF0000", library.quickRecent.first())
        assertEquals(16, library.quickRecent.size)
        library.clearRecent()
        assertFalse(library.showDefaultRecent)
        assertTrue(library.quickRecent.isEmpty())
        val restored = StudioPalettes()
        restored.restore(library.users, library.selectedId, library.recent)
        restored.showDefaultRecent = library.showDefaultRecent
        assertTrue(restored.quickRecent.isEmpty())
        restored.addRecent(Color.Blue)
        assertEquals(listOf("#0000FF"), restored.quickRecent)
    }

    @Test fun defaultSwatchesStayReadOnlyAndCanSeedAnIndependentEditableCopy() {
        val original = palette.map(Color::paletteHex)
        assertEquals(original, library.colors)
        assertNull(library.current)
        assertTrue(library.users.isEmpty())
        assertTrue(library.recent.isEmpty())
        assertFalse(library.rename("Frozen"))
        assertFalse(library.add(Color.Blue))
        assertFalse(library.remove(0))
        assertFalse(library.delete())
        assertTrue(library.duplicate("Warm"))
        assertEquals(original, library.colors)
        assertTrue(library.remove(1))
        assertTrue(library.add(Color.Blue.copy(alpha = .3f)))
        assertEquals("#0000FF", library.colors.last())
        assertTrue(library.select(null))
        assertEquals(original, library.colors)
    }

    @Test fun anIndexDistinguishesRepeatedColorsAndAnEmptyPaletteSurvivesRestore() {
        val source = mutableListOf("#123456", "#abcdef", "#123456")
        assertTrue(library.create("  色板 🌱  ", source))
        val savedId = assertNotNull(library.selectedId)
        source.clear()
        assertEquals("色板 🌱", library.current?.name)
        assertEquals(listOf("#123456", "#ABCDEF", "#123456"), library.colors)
        assertTrue(library.remove(2))
        assertEquals(listOf("#123456", "#ABCDEF"), library.colors)
        assertFalse(library.remove(2))
        assertFalse(library.remove(-1))
        assertTrue(library.remove(1))
        assertTrue(library.remove(0))
        val restored = StudioPalettes()
        restored.restore(library.users, savedId, emptyList())
        assertEquals(savedId, restored.selectedId)
        assertEquals(emptyList(), restored.colors)
        assertTrue(restored.add(Color.Black))
        assertEquals(listOf("#000000"), restored.colors)
        assertTrue(library.colors.isEmpty())
    }

    @Test fun restoreSkipsInvalidAndConflictingIdsAndNewNamesNeverReplaceAnotherCollection() {
        val first = StudioPalette("palette_1", "Paint", listOf("ABCDEF"))
        val second = StudioPalette("palette_2", "Paint", emptyList())
        library.restore(
            listOf(
                first, first.copy(name = "Collision"), second, first.copy(id = ""),
                first.copy(id = "x".repeat(StudioPalettes.MAX_ID_LENGTH + 1)),
                first.copy(id = "malformed", colors = listOf("#000000", "#FF00ZZ")),
            ),
            "missing", listOf("bad", "ff0011", "#FF0011", "#00ff11"),
        )
        assertEquals(2, library.users.size)
        assertNull(library.current)
        assertEquals(listOf("#FF0011", "#00FF11"), library.recent)
        assertTrue(library.create("Paint"))
        assertEquals(3, library.users.map { it.id }.distinct().size)
        assertTrue(library.rename("Night"))
        assertFalse(library.select("bogus"))
        assertEquals("Night", library.current?.name)
        assertTrue(library.delete())
        assertNull(library.selectedId)
        assertTrue(library.select(first.id))
        assertEquals("Paint", library.current?.name)
        assertEquals(listOf("#ABCDEF"), library.colors)
        assertTrue(library.select(second.id))
        assertEquals(second, library.current)
    }

    @Test fun invalidAndOversizedEditsDoNotPartiallyMutateTheLibrary() {
        val colors = List(StudioPalettes.MAX_COLORS) { "#123456" }
        assertTrue(library.create("A", colors))
        val before = library.users
        assertFalse(library.add(Color.Red))
        assertFalse(library.rename("   "))
        assertFalse(library.create("A\nB"))
        assertFalse(library.create("A".repeat(StudioPalettes.MAX_NAME_LENGTH + 1)))
        assertFalse(library.create("B", colors + "#FFFFFF"))
        assertFalse(library.create("C", listOf("#FFFFFF", "00000+")))
        assertEquals(before, library.users)
        assertEquals(before.first(), library.current)
        repeat(StudioPalettes.MAX_PALETTES - 1) { assertTrue(library.create("P$it")) }
        assertFalse(library.create("Full"))
        assertFalse(library.duplicate("Extra"))
        assertFalse(library.add(Color.Unspecified))
        assertEquals(StudioPalettes.MAX_PALETTES, library.users.size)
    }

    @Test fun recentTracksSixteenDistinctOpaqueColorsMostRecentFirst() {
        repeat(18) { library.addRecent(Color(0xFF000000.toInt() or it)) }
        assertEquals(16, library.recent.size)
        assertEquals("#000011", library.recent.first())
        assertEquals("#000002", library.recent.last())
        library.addRecent(Color(0x11000003))
        library.addRecent(Color(0xCC000003))
        library.addRecent(Color.Unspecified)
        assertEquals(listOf("#000003", "#000011"), library.recent.take(2))
        assertEquals(16, library.recent.distinct().size)
        library.clearRecent()
        assertTrue(library.recent.isEmpty())
    }

    @Test fun inlineEditsTargetTheDisplayedCardWithoutSwitchingTheDefault() {
        assertTrue(library.create("Main", listOf("#000000")))
        val main = library.current
        assertTrue(library.create("Other", select = false))
        val id = library.users.last().id
        assertTrue(library.add(Color.Blue, id))
        assertTrue(library.add(Color.Red, id))
        assertTrue(library.rename("Ink", id))
        assertTrue(library.remove(0, id))
        assertEquals(StudioPalette(id, "Ink", listOf("#FF0000")), library.users.last())
        assertEquals(main, library.current)
        assertTrue(library.delete(id))
        assertFalse(library.delete(id))
        assertFalse(library.rename("Missing", id))
        assertFalse(library.add(Color.White, id))
        assertFalse(library.remove(0, id))
        assertEquals(main, library.current)
    }
}
