// SPDX-License-Identifier: GPL-3.0-or-later

package com.reverie.paint.ui.painting.canvas

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasBitmapFilterTest {
    @Test
    fun `downscaling filters even when magnification interpolation is off`() {
        assertTrue(shouldFilterCanvasBitmap(0.25f, false))
        assertTrue(shouldFilterCanvasBitmap(0.999f, false))
        assertTrue(shouldFilterCanvasBitmap(0.5f, true))
    }

    @Test
    fun `native size and magnification respect the interpolation setting`() {
        for (scale in listOf(1f, 2f)) {
            assertFalse(shouldFilterCanvasBitmap(scale, false))
            assertTrue(shouldFilterCanvasBitmap(scale, true))
        }
    }
}
