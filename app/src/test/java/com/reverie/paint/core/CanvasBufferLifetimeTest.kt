// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasBufferLifetimeTest {
    @Test
    fun `painting and replay retain the display while home and creation need no canvas`() {
        assertTrue(Page.PAINTING.needsCanvasBuffers)
        assertTrue(Page.REPLAY.needsCanvasBuffers)
        assertFalse(Page.HOME.needsCanvasBuffers)
        assertFalse(Page.CREATE.needsCanvasBuffers)
    }
}
