/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransformHistoryTest {
    @Test
    fun `snapshot retains coordinates and selected puppet pin when source lists change`() {
        val history = TransformHistory<Int>()
        val points = mutableListOf(2, 3)
        val pin = PuppetPin(1f, 2f, 3f, 4f)
        val pins = mutableListOf(pin)
        history.push(TransformGestureSnapshot(1f, 1f, 0f, 0f, 0f, points, points, pins, 0))
        points.clear()
        pins.clear()

        val saved = requireNotNull(history.pop())
        assertEquals(listOf(2, 3), saved.quadCorners)
        assertEquals(listOf(2, 3), saved.meshPoints)
        assertEquals(listOf(pin), saved.puppetPins)
        assertEquals(0, saved.selectedPuppetPin)
        assertNull(history.pop())
    }
}
