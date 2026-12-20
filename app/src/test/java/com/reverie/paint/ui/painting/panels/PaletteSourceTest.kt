// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteSourceTest {
    @Test
    fun `denied source fails gracefully and the next attempt is still accepted`() {
        assertFalse(launchPaletteSource { throw SecurityException("camera disabled") })
        assertTrue(launchPaletteSource { })
    }

    @Test(expected = IllegalStateException::class)
    fun `unrelated bugs are not swallowed`() {
        launchPaletteSource { error("unexpected") }
    }
}
