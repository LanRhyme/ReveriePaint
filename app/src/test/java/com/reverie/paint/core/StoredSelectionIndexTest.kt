// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoredSelectionIndexTest {
    @Test
    fun `hidden transform slots and intervening deletes do not change the target`() {
        val slots = mutableListOf("first", "hidden", "target", "last")
        fun target() = resolveStoredSelectionIndex("target", slots.size, slots::get)
        assertEquals(2, target())
        slots.removeAt(0)
        assertEquals(1, target())
        slots.removeAt(1)
        assertNull(target())
    }

    @Test
    fun `duplicate identities cannot accidentally address the first entry`() {
        val slots = listOf("target", "other", "target")
        assertNull(resolveStoredSelectionIndex("target", slots.size, slots::get))
        assertEquals(1, resolveStoredSelectionIndex("other", slots.size, slots::get))
    }

    @Test
    fun `a blank identity or missing list never indexes a native slot`() {
        assertNull(resolveStoredSelectionIndex(" ", 1) { error("blank id") })
        assertNull(resolveStoredSelectionIndex("gone", 0) { error("empty list") })
    }
}
