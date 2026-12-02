/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquifySymmetryTest {

    @Test
    fun `symmetryBranchCount matches writeSymmetricPoints across all guide types`() {
        val outX = FloatArray(72)
        val outY = FloatArray(72)

        val off = DrawingGuideConfig(mode = GuideMode.OFF)
        assertEquals(0, off.symmetryBranchCount())

        val vertical = DrawingGuideConfig(mode = GuideMode.SYMMETRY, symmetryType = SymmetryType.VERTICAL)
        assertEquals(1, vertical.symmetryBranchCount())
        assertEquals(1, vertical.writeSymmetricPoints(300f, 400f, 1000, 1000, outX, outY))

        val horizontal = DrawingGuideConfig(mode = GuideMode.SYMMETRY, symmetryType = SymmetryType.HORIZONTAL)
        assertEquals(1, horizontal.symmetryBranchCount())
        assertEquals(1, horizontal.writeSymmetricPoints(300f, 400f, 1000, 1000, outX, outY))

        val rotational = DrawingGuideConfig(
            mode = GuideMode.SYMMETRY,
            symmetryType = SymmetryType.ROTATIONAL,
            symmetryRayCount = 5,
        )
        assertEquals(4, rotational.symmetryBranchCount())
        assertEquals(4, rotational.writeSymmetricPoints(300f, 400f, 1000, 1000, outX, outY))

        val kaleidoscope = DrawingGuideConfig(
            mode = GuideMode.SYMMETRY,
            symmetryType = SymmetryType.KALEIDOSCOPE,
            symmetryRayCount = 4,
        )
        assertEquals(7, kaleidoscope.symmetryBranchCount())
        assertEquals(7, kaleidoscope.writeSymmetricPoints(300f, 400f, 1000, 1000, outX, outY))
    }

    @Test
    fun `isSymmetricBranchReflected flags reflected vs pure rotational branches`() {
        val vertical = DrawingGuideConfig(mode = GuideMode.SYMMETRY, symmetryType = SymmetryType.VERTICAL)
        assertTrue(vertical.isSymmetricBranchReflected(0))
        assertFalse(vertical.isSymmetricBranchReflected(-1))

        val horizontal = DrawingGuideConfig(mode = GuideMode.SYMMETRY, symmetryType = SymmetryType.HORIZONTAL)
        assertTrue(horizontal.isSymmetricBranchReflected(0))

        val rotational = DrawingGuideConfig(
            mode = GuideMode.SYMMETRY,
            symmetryType = SymmetryType.ROTATIONAL,
            symmetryRayCount = 4,
        )
        for (i in 0 until 3) {
            assertFalse("rotational branch $i must not reflect", rotational.isSymmetricBranchReflected(i))
        }

        val kaleidoscope = DrawingGuideConfig(
            mode = GuideMode.SYMMETRY,
            symmetryType = SymmetryType.KALEIDOSCOPE,
            symmetryRayCount = 4,
        )
        for (i in 0 until 3) {
            assertFalse("kaleidoscope rotation branch $i must not reflect", kaleidoscope.isSymmetricBranchReflected(i))
        }
        for (i in 3 until 7) {
            assertTrue("kaleidoscope mirror branch $i must reflect", kaleidoscope.isSymmetricBranchReflected(i))
        }
    }

    @Test
    fun `mirroredMode preserves non-chiral modes and swaps chiral modes only under reflection`() {
        val allModes = listOf(
            LiquifyPath.MODE_PUSH,
            LiquifyPath.MODE_INFLATE,
            LiquifyPath.MODE_SHRINK,
            LiquifyPath.MODE_TWIRL_CW,
            LiquifyPath.MODE_TWIRL_CCW,
            LiquifyProfessional.PUSH_LEFT,
            LiquifyProfessional.PUSH_RIGHT,
        )
        for (m in allModes) {
            assertEquals("rotational branch keeps mode $m", m, LiquifyPath.mirroredMode(m, reflected = false))
        }

        assertEquals(LiquifyPath.MODE_PUSH, LiquifyPath.mirroredMode(LiquifyPath.MODE_PUSH, reflected = true))
        assertEquals(LiquifyPath.MODE_INFLATE, LiquifyPath.mirroredMode(LiquifyPath.MODE_INFLATE, reflected = true))
        assertEquals(LiquifyPath.MODE_SHRINK, LiquifyPath.mirroredMode(LiquifyPath.MODE_SHRINK, reflected = true))
        assertEquals(LiquifyPath.MODE_TWIRL_CCW, LiquifyPath.mirroredMode(LiquifyPath.MODE_TWIRL_CW, reflected = true))
        assertEquals(LiquifyPath.MODE_TWIRL_CW, LiquifyPath.mirroredMode(LiquifyPath.MODE_TWIRL_CCW, reflected = true))
        assertEquals(LiquifyProfessional.PUSH_RIGHT, LiquifyPath.mirroredMode(LiquifyProfessional.PUSH_LEFT, reflected = true))
        assertEquals(LiquifyProfessional.PUSH_LEFT, LiquifyPath.mirroredMode(LiquifyProfessional.PUSH_RIGHT, reflected = true))
    }
}
