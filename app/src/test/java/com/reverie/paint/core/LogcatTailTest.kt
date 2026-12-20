/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogcatTailTest {
    private val first = "12-20 21:56:15.935 W/Render  ( 1234): slow"

    @Test
    fun `fallback matches only the pid in the log header`() {
        val another = "12-20 21:56:16.101 E/Other(11234): 1234 (1234): not ours"
        val lines = sequenceOf("--------- beginning of main", another, first, "text contains 1234")
        assertEquals(listOf(first), LogcatTail.collect(lines, 10, 1234))
    }

    @Test
    fun `adjacent repeats keep the earliest context inside the tail budget`() {
        val context = "12-20 21:56:15.100 I/Page(1234): painting"
        val last = first.replace("15.935", "17.099")
        val lines = sequenceOf("older", context, first, first, last)
        val result = LogcatTail.collect(lines, 2)
        assertEquals(context, result.first())
        assertEquals("$first [repeated 2 more times until 12-20 21:56:17.099]", result.last())
    }

    @Test
    fun `different tags and nonadjacent events are kept and empty limits stay empty`() {
        val other = first.replace("Render", "Other")
        val noise = first.replace("Render", "ReverieBrush").replace("slow", "materialize")
        assertEquals(listOf(first, other, first), LogcatTail.collect(sequenceOf(first, noise, other, first), 3))
        assertTrue(LogcatTail.collect(sequenceOf(first), 0).isEmpty())
        assertTrue(LogcatTail.collect(emptySequence(), 10).isEmpty())
    }
}
