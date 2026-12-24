/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import com.reverie.paint.model.ThreeFingerSlide.Adjustment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreeFingerSlideTest {
    @Test
    fun `first lift ends the adjustment once and later lifts cannot release another preview`() {
        val slide = ThreeFingerSlide()
        slide.begin(80f, 12f, false)
        assertEquals(Adjustment.OPACITY, slide.adjustment)
        slide.published(2L)
        slide.published(3L)
        assertTrue(slide.finish(3L))
        assertFalse(slide.active)
        assertFalse(slide.finish(3L))
    }

    @Test
    fun `interruption leaves a newer slider preview intact and resets the next gesture`() {
        val slide = ThreeFingerSlide()
        slide.begin(10f, -40f, false)
        assertEquals(Adjustment.SIZE, slide.adjustment)
        slide.published(7L)
        assertFalse(slide.ownsPreview(8L))
        assertFalse(slide.finish(8L))
        assertFalse(slide.active)
        slide.begin(0f, 50f, true)
        assertEquals(Adjustment.LIQUIFY_SIZE, slide.adjustment)
        assertFalse(slide.ownsPreview(7L))
        slide.published(9L)
        assertTrue(slide.finish(9L))
    }
}
