// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import kotlin.test.Test
import kotlin.test.assertEquals

class MaskCoverageTest {
    @Test fun roundsLuminanceBeforeApplyingAlpha() {
        assertEquals(77, maskCoverage(255, 0, 0, 255))
        assertEquals(150, maskCoverage(0, 255, 0, 255))
        assertEquals(28, maskCoverage(0, 0, 255, 255))
        assertEquals(0, maskCoverage(255, 255, 255, 0))
        assertEquals(64, maskCoverage(128, 128, 128, 128))
        assertEquals(1, maskCoverage(0, 1, 0, 128))
    }
}
