/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import org.junit.Assert.*
import org.junit.Test

class HistorySessionStateTest {
    private fun open() = HistorySessionState().apply {
        recordAction(10, fromPanel = true)
        align(4, 2, 12)
        assertTrue(visible)
    }

    @Test fun `only consecutive actions within one second open the bar`() {
        val history = HistorySessionState()
        history.recordAction(10, false)
        history.align(3, 1, 11)
        assertFalse(history.visible)
        history.recordAction(1011, false)
        assertFalse(history.needsCounts)
        history.recordAction(2011, false)
        history.align(1, 3, 2020)
        assertTrue(history.visible)
        assertEquals(2020L, history.lastActivityAt)
        history.align(1, 0, 2030)
        assertFalse(history.visible)
        history.recordAction(2040, false)
        assertFalse(history.needsCounts)
    }

    @Test fun `drag waits for an ordinary undo and follows the latest target`() {
        val history = open()
        history.beginOperation(-1)
        history.dragTo(0)
        assertEquals(0, history.nextStep())
        history.finishOperation(true, 3, 3, 20)
        assertEquals(0, history.sliderPosition)
        assertEquals(-1, history.nextStep())
        history.beginOperation(-1)
        history.dragTo(99)
        assertEquals(6, history.sliderPosition)
        assertEquals(0, history.nextStep())
        history.finishOperation(true, 2, 4, 21)
        assertEquals(6, history.sliderPosition)
        assertEquals(1, history.nextStep())
        history.beginOperation(1)
        history.finishOperation(false, 2, 4, 22)
        assertEquals(2, history.sliderPosition)
        assertEquals(0, history.nextStep())
        assertFalse(history.busy)
    }

    @Test fun `the thumb stays at the released mark until the engine catches up`() {
        val history = open()
        assertEquals(4, history.sliderPosition)
        history.dragTo(1)
        assertEquals(1, history.sliderPosition)
        for (remaining in 3 downTo 1) {
            assertEquals(-1, history.nextStep())
            history.beginOperation(-1)
            history.finishOperation(true, remaining, 6 - remaining, 30L - remaining)
            assertEquals(remaining, history.position)
            assertEquals(1, history.sliderPosition)
        }
        assertEquals(0, history.nextStep())
        history.beginOperation(1)
        history.finishOperation(true, 2, 4, 31L)
        assertEquals(2, history.sliderPosition)
    }

    @Test fun `a shorter history clamps the target and hiding cancels it`() {
        val history = open()
        history.dragTo(6)
        history.beginOperation(1)
        history.finishOperation(true, 2, 1, 20L)
        assertEquals(3, history.sliderPosition)
        history.hide()
        assertEquals(2, history.sliderPosition)
        history.dragTo(0)
        assertEquals(2, history.sliderPosition)
    }

    @Test fun `hiding mid step cancels old target even if reopened before completion`() {
        val history = open()
        history.dragTo(0)
        history.beginOperation(-1)
        history.hide()
        history.recordAction(30, true)
        history.finishOperation(true, 3, 3, 31)
        assertTrue(history.visible)
        assertEquals(0, history.nextStep())
        assertEquals(3, history.position)
    }

    @Test fun `drag at current position cannot reverse the next button action`() {
        val history = open()
        history.dragTo(history.position)
        history.beginOperation(-1)
        history.finishOperation(true, 3, 3, 30)
        assertEquals(0, history.nextStep())
    }

    @Test fun `new document does not inherit target counts or consecutive actions`() {
        val old = open()
        old.dragTo(0)
        old.beginOperation(-1)
        old.hide()
        val next = HistorySessionState()
        old.finishOperation(true, 3, 3, 30)
        assertEquals(0, old.nextStep())
        next.recordAction(31, false)
        assertFalse(next.needsCounts)
        assertFalse(next.busy)
        assertEquals(0, next.max)
    }

    @Test fun `returning to origin while undo is in flight redoes exactly one step`() {
        val history = open()
        history.dragTo(0)
        history.beginOperation(-1)
        history.dragTo(4)
        history.finishOperation(true, 3, 3, 30)
        assertEquals(4, history.sliderPosition)
        assertEquals(1, history.nextStep())
        history.beginOperation(1)
        history.finishOperation(true, 4, 2, 31)
        assertEquals(0, history.nextStep())
    }
}
