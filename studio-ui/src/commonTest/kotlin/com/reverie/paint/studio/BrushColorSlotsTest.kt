// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Color
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.Test

class BrushColorSlotsTest {
    private val slots = BrushColorSlots(Color.Red, Color.Blue)

    private fun display(front: Color, back: Color): Boolean {
        val key = slots.frontKey(front, back)
        slots.commit(front, back, key)
        return key
    }

    @Test
    fun exchangeMovesBothIdentitiesAndAnImmediateReverseRestoresThem() {
        val original = display(Color.Red, Color.Blue)
        val swapped = display(Color.Blue, Color.Red)
        assertNotEquals(original, swapped)
        assertEquals(swapped, display(Color.Blue, Color.Red))
        assertEquals(original, display(Color.Red, Color.Blue))
    }

    @Test
    fun pickerEditsAndIdenticalColorsNeverStartATransfer() {
        val original = display(Color.Red, Color.Blue)
        assertEquals(original, display(Color.Green, Color.Blue))
        assertEquals(original, display(Color.Blue, Color.Blue))
        assertEquals(original, display(Color.Blue, Color.Blue))
        assertEquals(original, display(Color.Blue, Color.Transparent))
        assertNotEquals(original, display(Color.Transparent, Color.Blue))
    }

    @Test
    fun abandonedCompositionCannotBecomeTheSourceOfATransfer() {
        val first = display(Color.Red, Color.Blue)
        slots.frontKey(Color.Green, Color.Yellow)
        assertEquals(first, display(Color.Yellow, Color.Green))
    }
}
