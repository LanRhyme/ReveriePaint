// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import org.junit.Assert.*
import org.junit.Test

class DocumentTasksTest {
    @Test fun `retiring a document releases the bitmap only after encoding finishes`() {
        val released = mutableListOf<String>()
        val buffer = CaptureBuffer<String> { released.add(it) }
        assertTrue(buffer.begin())
        buffer.acquire({ false }) { "frame" }
        assertFalse(buffer.begin())
        buffer.retire()
        assertTrue(released.isEmpty())
        buffer.finish()
        buffer.retire()
        assertEquals(listOf("frame"), released)
        assertFalse(buffer.begin())
    }

    @Test fun `reuse and resize release each cached frame once`() {
        val released = mutableListOf<Int>()
        val buffer = CaptureBuffer<Int> { released.add(it) }
        for (size in listOf(1, 1, 2)) {
            assertTrue(buffer.begin())
            assertEquals(size, buffer.acquire({ it == size }) { size })
            buffer.finish()
        }
        assertEquals(listOf(1), released)
        buffer.retire()
        assertEquals(listOf(1, 2), released)
    }

    @Test fun `skipped and rejected saves keep strokes and acceptance keeps later edits`() {
        assertEquals(62, AutoSaveOutcome.SKIPPED.remainingStrokes(62, 60))
        assertEquals(62, AutoSaveOutcome.REJECTED.remainingStrokes(62, 60))
        assertEquals(2, AutoSaveOutcome.ACCEPTED.remainingStrokes(62, 60))
        assertEquals(0, AutoSaveOutcome.ACCEPTED.remainingStrokes(0, 60))
        val session = AutoSaveSession()
        for (flag in listOf(session.majorOperation, session.selection)) {
            flag.dirty = true
            val submitted = flag.version
            flag.dirty = true
            flag.acknowledge(submitted)
            assertTrue(flag.dirty)
            flag.acknowledge(flag.version)
            assertFalse(flag.dirty)
        }
    }

    @Test fun `old document failures and disk throttling cannot affect a reopened project`() {
        val old = AutoSaveSession()
        val fresh = AutoSaveSession()
        assertFalse(old.noteFailure())
        assertFalse(old.noteFailure())
        assertTrue(old.noteFailure())
        assertFalse(old.noteFailure())
        assertFalse(fresh.noteFailure())
        old.resetFailures()
        assertFalse(old.noteFailure())
        assertTrue(old.shouldRecordDiskFailure(1))
        assertFalse(old.shouldRecordDiskFailure(2))
        assertTrue(fresh.shouldRecordDiskFailure(2))
        assertTrue(old.shouldRecordDiskFailure(300001))
    }
}
