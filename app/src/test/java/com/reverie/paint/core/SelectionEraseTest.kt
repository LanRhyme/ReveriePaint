/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionEraseTest {
    @Test
    fun `missing selection never falls back to clearing layer bounds`() {
        assertFalse(
            eraseSelectionInBounds(false, { error("no selection") }, { error("no bounds") }) { _, _, _ ->
                error("must not erase")
            },
        )
    }

    @Test
    fun `copy only or paste permissions cannot authorize erase`() {
        for (caps in listOf(0, 1, 4, 5)) {
            assertFalse(
                eraseSelectionInBounds(true, { caps }, { error("not editable") }) { _, _, _ ->
                    error("must not erase")
                },
            )
        }
    }

    @Test
    fun `null truncated and empty pixel bounds do not start an edit`() {
        for (rect in listOf(null, intArrayOf(0), intArrayOf(0, 0, 1, 0), intArrayOf(0, 0, -1, 1))) {
            assertFalse(
                eraseSelectionInBounds(true, { 3 }, { rect }) { _, _, _ -> error("must not erase") },
            )
        }
    }

    @Test
    fun `single pixel at document edge is completely covered with one masked operation`() {
        var calls = 0
        val result = eraseSelectionInBounds(true, { 7 }, { intArrayOf(0, 9, 1, 1) }) { x, y, count ->
            calls++
            assertEquals(4, count)
            assertArrayEquals(intArrayOf(-1, 2, 2, -1), x)
            assertArrayEquals(intArrayOf(8, 8, 11, 11), y)
        }
        assertTrue(result)
        assertEquals(1, calls)
    }
}
