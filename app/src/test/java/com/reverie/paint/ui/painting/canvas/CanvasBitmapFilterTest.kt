// SPDX-License-Identifier: GPL-3.0-or-later

package com.reverie.paint.ui.painting.canvas

import com.reverie.paint.model.CanvasPose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasBitmapFilterTest {
    private val pose = CanvasPose(0f, 0f, 0.5f, 0f, 1f, 1f, 256f, 256f, 512, 512)

    @Test
    fun `steady drawing and smooth transforms keep high quality sampling`() {
        val motion = TileSamplingMotion()
        assertFalse(motion.defer(pose, 0L))
        assertFalse(motion.defer(pose.copy(), 64L))
        assertFalse(motion.defer(pose.copy(centerX = 1f), 500L))
        assertFalse(motion.defer(pose.copy(scale = 0.4f), 516L))
        assertFalse(motion.defer(pose.copy(rotation = 15f), 533L))
        assertEquals(0L, motion.redrawDelay)
    }

    @Test
    fun `slow viewport changes defer once then restore quality even without another gesture`() {
        val motion = TileSamplingMotion()
        val pan = pose.copy(centerX = 5f)
        val zoom = pan.copy(scale = 0.25f)
        assertFalse(motion.defer(pose, 0L))
        assertTrue(motion.defer(pan, 40L))
        assertEquals(120L, motion.redrawDelay)
        assertTrue(motion.defer(zoom, 56L))
        assertEquals(0L, motion.redrawDelay)
        assertTrue(motion.defer(zoom, 160L))
        assertEquals(16L, motion.redrawDelay)
        assertFalse(motion.defer(zoom, 176L))
        assertEquals(0L, motion.redrawDelay)
        assertFalse(motion.defer(zoom, 192L))
    }

    @Test
    fun `slow edits at a fixed zoom defer until the last revision has settled`() {
        val motion = TileSamplingMotion()
        assertFalse(motion.defer(pose, 0L, 1L))
        assertTrue(motion.defer(pose, 40L, 2L))
        assertEquals(240L, motion.redrawDelay)
        assertTrue(motion.defer(pose, 56L, 3L))
        assertEquals(0L, motion.redrawDelay)
        assertTrue(motion.defer(pose, 190L, 3L))
        assertTrue(motion.defer(pose, 215L, 4L))
        assertTrue(motion.defer(pose, 280L, 4L))
        assertEquals(175L, motion.redrawDelay)
        assertFalse(motion.defer(pose, 455L, 4L))
        assertEquals(0L, motion.redrawDelay)
        assertFalse(motion.defer(pose, 500L, 5L))
        assertFalse(motion.defer(pose, 675L, 6L))
    }

    @Test
    fun `a gesture after a slow edit can restore quality before the pending edit redraw`() {
        val motion = TileSamplingMotion()
        val pan = pose.copy(centerX = 5f)
        assertFalse(motion.defer(pose, 0L, 1L))
        assertTrue(motion.defer(pose, 40L, 2L))
        assertTrue(motion.defer(pan, 60L, 2L))
        assertEquals(120L, motion.redrawDelay)
        assertFalse(motion.defer(pan, 180L, 2L))
        assertFalse(motion.defer(pan, 280L, 2L))
        assertEquals(0L, motion.redrawDelay)
    }

    @Test
    fun `a gap between edits does not imply slow frames if the view is updating smoothly`() {
        val motion = TileSamplingMotion()
        assertFalse(motion.defer(pose, 0L, 1L))
        assertFalse(motion.defer(pose, 16L, 1L))
        assertFalse(motion.defer(pose, 32L, 2L))
        assertFalse(motion.defer(pose, 48L, 3L))
        assertFalse(motion.defer(pose, 64L, 3L))
        assertFalse(motion.defer(pose, 80L, 4L))
        assertEquals(0L, motion.redrawDelay)
    }

    @Test
    fun `sampling footprint is bounded by the gutter and accounts for infinite canvas subsampling`() {
        assertEquals(4f, tileSampleWidth(0.01f, 1, true), 0f)
        assertEquals(2f, tileSampleWidth(0.25f, 1, true, border = 1), 0f)
        assertEquals(4f, tileSampleWidth(0.25f, 1, true), 0f)
        assertEquals(2f, tileSampleWidth(0.25f, 2, true), 0f)
        assertEquals(1f, tileSampleWidth(0.25f, 4, true), 0f)
        assertEquals(1f, tileSampleWidth(1f, 1, true), 0f)
        assertEquals(0.25f, tileSampleWidth(4f, 1, true), 0f)
    }

    @Test
    fun `software rendering and invalid scales fall back to platform sampling`() {
        assertEquals(1f, tileSampleWidth(0.25f, 1, false), 0f)
        assertEquals(1f, tileSampleWidth(4f, 1, false), 0f)
        assertEquals(1f, tileSampleWidth(0.5f, 0, true), 0f)
        for (scale in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(1f, tileSampleWidth(scale, 1, true), 0f)
        }
    }

    @Test
    fun `downscaling filters even when magnification interpolation is off`() {
        assertTrue(shouldFilterCanvasBitmap(0.25f, false))
        assertTrue(shouldFilterCanvasBitmap(0.999f, false))
        assertTrue(shouldFilterCanvasBitmap(0.5f, true))
    }

    @Test
    fun `native size and magnification respect the interpolation setting`() {
        for (scale in listOf(1f, 2f)) {
            assertFalse(shouldFilterCanvasBitmap(scale, false))
            assertTrue(shouldFilterCanvasBitmap(scale, true))
        }
    }
}
