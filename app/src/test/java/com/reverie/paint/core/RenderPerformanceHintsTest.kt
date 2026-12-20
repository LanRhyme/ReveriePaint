/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import org.junit.Assert.assertEquals
import org.junit.Test

class RenderPerformanceHintsTest {
    private val failures = mutableListOf<Throwable>()
    private val hints = RenderPerformanceHints { failures.add(it) }

    private class FakeSession : RenderPerformanceHints.Session {
        val durations = mutableListOf<Long>()
        var closes = 0
        var reportFailure: Throwable? = null
        var closeFailure: Throwable? = null

        override fun reportActualWorkDuration(durationNanos: Long) {
            durations.add(durationNanos)
            reportFailure?.let { throw it }
        }

        override fun close() {
            closes++
            closeFailure?.let { throw it }
        }
    }

    @Test
    fun `unsupported session is attempted once across strokes and activity recreation`() {
        var attempts = 0
        repeat(3) {
            hints.start {
                attempts++
                null
            }
            repeat(10_000) { hints.report(8_333_333L) }
        }
        assertEquals(1, attempts)
        assertEquals(RenderPerformanceHints.Status.UNAVAILABLE, hints.status)
        assertEquals(0, failures.size)
    }

    @Test
    fun `successful session is reused for positive durations and closed once`() {
        val session = FakeSession()
        hints.report(1)
        hints.start { session }
        assertEquals(RenderPerformanceHints.Status.ACTIVE, hints.status)
        hints.report(0)
        hints.report(-1)
        hints.report(42)
        hints.start { error("Unexpected second initialization") }
        hints.report(93)
        hints.close()
        hints.close()
        hints.report(101)
        assertEquals(RenderPerformanceHints.Status.CLOSED, hints.status)
        assertEquals(listOf(42L, 93L), session.durations)
        assertEquals(1, session.closes)
        assertEquals(0, failures.size)
    }

    @Test
    fun `creation failure does not restart the session`() {
        val failure = IllegalStateException()
        hints.start { throw failure }
        assertEquals(RenderPerformanceHints.Status.INIT_FAILED, hints.status)
        hints.report(42)
        hints.start { error("Unexpected retry") }
        hints.close()
        assertEquals(listOf(failure), failures)
    }

    @Test
    fun `report failure detaches the session even if close also fails`() {
        val reportFailure = IllegalStateException()
        val closeFailure = UnsupportedOperationException()
        val session = FakeSession()
        session.reportFailure = reportFailure
        session.closeFailure = closeFailure
        hints.start { session }
        hints.report(42)
        hints.report(93)
        assertEquals(RenderPerformanceHints.Status.REPORT_FAILED, hints.status)
        hints.start { error("Unexpected retry") }
        hints.close()
        assertEquals(listOf(42L), session.durations)
        assertEquals(1, session.closes)
        assertEquals(setOf(reportFailure, closeFailure), failures.toSet())
    }

    @Test
    fun `late initialization after teardown cannot open a session`() {
        hints.close()
        hints.start { error("Unexpected initialization after teardown") }
        assertEquals(0, failures.size)
    }
}
