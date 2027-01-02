// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayPlayheadTest {
    @Test fun `seeking a two frame clip keeps the exact thumb position even on the last image`() {
        val playhead = ReplayPlayhead()
        playhead.seek(.91f, 2)
        assertEquals(1, playhead.frame)
        assertEquals(.91f, playhead.progress(2), 0f)
        assertFalse(playhead.atEnd(2))
        playhead.seek(.24f, 2)
        assertEquals(0, playhead.frame)
        assertEquals(.24f, playhead.progress(2), 0f)
    }

    @Test fun `a frame command replaces the fractional seek even if the image is unchanged`() {
        val playhead = ReplayPlayhead()
        playhead.seek(.91f, 5)
        assertEquals(4, playhead.frame)
        playhead.frame = 4
        assertTrue(playhead.atEnd(5))
        assertEquals(1f, playhead.progress(5), 0f)
        playhead.frame--
        assertEquals(.75f, playhead.progress(5), 0f)
        playhead.frame = 0
        assertEquals(0f, playhead.progress(5), 0f)
    }

    @Test fun `a two frame loop shows the last image before returning to the first`() {
        val playhead = ReplayPlayhead()
        playhead.advanceBy(1, 2, looping = true)
        assertEquals(1, playhead.frame)
        playhead.advanceBy(1, 2, looping = true)
        assertEquals(0, playhead.frame)
    }

    @Test fun `fast playback carries extra frames across loops and stops at the end otherwise`() {
        val playhead = ReplayPlayhead()
        playhead.frame = 3
        playhead.advanceBy(8, 5, looping = true)
        assertEquals(1, playhead.frame)
        playhead.advanceBy(Int.MAX_VALUE, 5, looping = false)
        assertEquals(4, playhead.frame)
        assertTrue(playhead.atEnd(5))
        playhead.advanceBy(1, 0, looping = true)
        assertEquals(0, playhead.frame)
        playhead.advanceBy(1, 1, looping = false)
        assertEquals(0, playhead.frame)
    }

    @Test fun `empty single frame and out of range seeks stay bounded`() {
        val playhead = ReplayPlayhead()
        for (count in listOf(0, 1)) {
            playhead.seek(.97f, count)
            assertEquals(0, playhead.frame)
            assertEquals(0f, playhead.progress(count), 0f)
        }
        playhead.seek(2f, 40)
        assertEquals(39, playhead.frame)
        assertTrue(playhead.atEnd(40))
        for (fraction in listOf(-1f, Float.NaN)) {
            playhead.seek(fraction, 40)
            assertEquals(0, playhead.frame)
            assertEquals(0f, playhead.progress(40), 0f)
        }
    }
}
