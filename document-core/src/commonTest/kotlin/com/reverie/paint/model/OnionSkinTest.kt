// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals

class OnionSkinTest {
    private fun neighbors(current: Int, previous: Int, next: Int, frames: List<Int> = listOf(0, 4, 11, 20)) =
        buildList {
            forEachOnionFrame(frames, current, previous, next, 201, OnionDecayMode.LINEAR) { frame, alpha ->
                add(frame to alpha)
            }
        }

    @Test fun drawingDistancesIgnoreHoldsAndUseTheAvailableCountOnEachSide() {
        assertEquals(listOf(0 to 101, 4 to 201, 20 to 201), neighbors(11, 10, 10))
        assertEquals(listOf(4 to 201, 11 to 201, 20 to 101), neighbors(6, 1, 2))
        assertEquals(listOf(4 to 201), neighbors(0, 3, 1))
        assertEquals(listOf(11 to 201), neighbors(20, 1, 3))
    }

    @Test fun neverWrapOrIncludeTheCurrentDrawing() {
        assertEquals(emptyList(), neighbors(4, -1, 0))
        assertEquals(emptyList(), neighbors(4, 1, 1, emptyList()))
        assertEquals(emptyList(), neighbors(4, 1, 1, listOf(4)))
    }

    @Test fun curvesUseAndroidRoundingAndClampToByteRange() {
        assertEquals(24, calcDecayOpacity(10, 10, 160, OnionDecayMode.LINEAR))
        assertEquals(99, calcDecayOpacity(2, 10, 160, OnionDecayMode.SMOOTH))
        assertEquals(160, calcDecayOpacity(10, 10, 160, OnionDecayMode.CONSTANT))
        for (mode in OnionDecayMode.entries) {
            assertEquals(0, calcDecayOpacity(0, 1, 160, mode))
            assertEquals(0, calcDecayOpacity(2, 1, 160, mode))
            assertEquals(0, calcDecayOpacity(1, 1, -1, mode))
            assertEquals(255, calcDecayOpacity(1, 1, 999, mode))
        }
    }
}
