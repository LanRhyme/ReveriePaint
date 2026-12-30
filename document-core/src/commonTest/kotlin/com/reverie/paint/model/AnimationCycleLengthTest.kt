// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class AnimationCycleLengthTest {
    @Test fun countAgreesWithExpansionAcrossAdjacentClippedAndDisjointRanges() {
        val cycles = listOf(AnimationCycle(0, 1, 3), AnimationCycle(2, 2, 2), AnimationCycle(5, 7, 4))
        for (first in 0..9) for (last in 0..9) {
            val frames = AnimationCycleModel.expand(first, last, cycles)
            assertEquals(frames.size.toLong(), AnimationCycleModel.expandedLength(first, last, cycles))
        }
        assertContentEquals(intArrayOf(1, 1, 1, 2, 2, 3, 4, 5, 5, 5, 5), AnimationCycleModel.expand(1, 5, cycles))
    }

    @Test fun countCannotWrapOrAllocateAnOversizedArray() {
        val min = Int.MIN_VALUE
        val max = Int.MAX_VALUE
        val huge = AnimationCycle(min, max, max)
        assertEquals(4_294_967_296L, AnimationCycleModel.expandedLength(min, max, emptyList()))
        assertEquals(Long.MAX_VALUE, AnimationCycleModel.expandedLength(min, max, listOf(huge, huge)))
        assertFailsWith<IllegalArgumentException> { AnimationCycleModel.expand(min, max, emptyList()) }
        assertContentEquals(intArrayOf(max), AnimationCycleModel.expand(max, max, emptyList()))
        val last = listOf(AnimationCycle(max, max, 2))
        assertContentEquals(intArrayOf(max, max), AnimationCycleModel.expand(max, max, last))
    }
}
