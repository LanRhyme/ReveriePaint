/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SelectionToolbarLayoutTest {
    @Test
    fun `phone keeps clipboard accessible and folds one more button below minimum width`() {
        val full = 398f
        // A 360dp phone leaves 296dp after floating-panel margins and padding.
        assertEquals(SelectionToolbarLayout.COMPACT, SelectionToolbarLayout.choose(296f, full, true))
        assertEquals(SelectionToolbarLayout.COMPACT, SelectionToolbarLayout.choose(284f, full, true))
        assertEquals(SelectionToolbarLayout.MINIMAL, SelectionToolbarLayout.choose(283f, full, true))
        assertEquals(SelectionToolbarLayout.MINIMAL, SelectionToolbarLayout.choose(256f, full, true))
        assertEquals(SelectionToolbarLayout.COMPACT, SelectionToolbarLayout.choose(256f, full, false))
    }

    @Test
    fun `wide layout requires all localized labels to fit including font scaling`() {
        assertEquals(SelectionToolbarLayout.FULL, SelectionToolbarLayout.choose(534f, 534f, true))
        assertEquals(SelectionToolbarLayout.COMPACT, SelectionToolbarLayout.choose(534f, 535f, true))
        assertEquals(SelectionToolbarLayout.FULL, SelectionToolbarLayout.choose(901f, 780f, true))
    }
}
