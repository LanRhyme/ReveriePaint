// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class BrushColorSlotsTest {
    private val slots = BrushColorSlots(Color.Red, Color.Blue)

    private fun display(front: Color, back: Color): Boolean {
        val key = slots.frontKey(front, back)
        slots.commit(front, back, key)
        return key
    }

    @Test
    fun `exchange moves both identities and an immediate reverse restores them`() {
        val original = display(Color.Red, Color.Blue)
        val swapped = display(Color.Blue, Color.Red)
        assertNotEquals(original, swapped)
        assertEquals(swapped, display(Color.Blue, Color.Red))
        assertEquals(original, display(Color.Red, Color.Blue))
    }

    @Test
    fun `picker edits and identical colors never start a transfer`() {
        val original = display(Color.Red, Color.Blue)
        assertEquals(original, display(Color.Green, Color.Blue))
        assertEquals(original, display(Color.Blue, Color.Blue))
        assertEquals(original, display(Color.Blue, Color.Blue))
        assertEquals(original, display(Color.Blue, Color.Transparent))
        assertNotEquals(original, display(Color.Transparent, Color.Blue))
    }

    @Test
    fun `abandoned composition cannot become the source of a transfer`() {
        val first = display(Color.Red, Color.Blue)
        slots.frontKey(Color.Green, Color.Yellow)
        assertEquals(first, display(Color.Yellow, Color.Green))
    }
}
