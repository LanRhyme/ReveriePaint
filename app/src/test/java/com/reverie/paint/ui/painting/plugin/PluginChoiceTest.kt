// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginChoiceTest {
    @Test fun `a slow tab response never displays the previous tab between drag and confirmation`() {
        val choice = PluginChoice(0)
        val actions = mutableListOf<Int>()
        choice.request(1, enabled = true) { actions.add(it) }
        assertEquals(1, choice.value)
        choice.settle(0, busy = true)
        choice.request(2, enabled = false) { actions.add(it) }
        assertEquals(listOf(1), actions)
        assertEquals(1, choice.value)
        choice.settle(1, busy = false)
        assertEquals(1, choice.value)
    }

    @Test fun `a rejected switch returns only when settled and never resurfaces on the next request`() {
        val choice = PluginChoice(true)
        choice.request(false, enabled = true) { assertFalse(it) }
        choice.settle(true, busy = true)
        assertFalse(choice.value)
        choice.settle(true, busy = false)
        assertTrue(choice.value)
        choice.settle(true, busy = true)
        assertTrue(choice.value)
    }
}
