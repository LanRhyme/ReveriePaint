// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import kotlin.test.*

class RevpPatternBudgetTest {
    @Test fun perTileLimitsAndIndividualBase64PaddingShareTheExactWriterBudget() {
        val mib = 1024 * 1024
        val budget = RevpPatternBudget()
        for (bytes in listOf(-1, 16 * mib + 1, Int.MAX_VALUE)) assertFalse(budget.tryAdd(bytes))
        assertEquals(0, budget.encodedBytes)
        assertTrue(budget.tryAdd(16 * mib))
        // The first attribute needed two padding characters. They cannot store a second tile.
        assertFalse(budget.tryAdd(2 * mib - 1))
        assertTrue(budget.tryAdd(2 * mib - 2))
        assertEquals(24 * mib, budget.encodedBytes)
        assertFalse(budget.tryAdd(1))
        assertEquals(24 * mib, budget.encodedBytes)
    }
}
