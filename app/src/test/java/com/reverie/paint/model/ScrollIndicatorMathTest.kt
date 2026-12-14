/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollIndicatorMathTest {

    @Test
    fun `track length adapts to container height and clamps cleanly`() {
        assertEquals(240f, ScrollIndicatorMath.computeTrackLengthDp(1000f), 0.01f)
        assertEquals(152f, ScrollIndicatorMath.computeTrackLengthDp(400f), 0.01f)
        assertEquals(96f, ScrollIndicatorMath.computeTrackLengthDp(200f), 0.01f)
        // Very short panel avoids overflow
        assertEquals(84f, ScrollIndicatorMath.computeTrackLengthDp(100f), 0.01f)
    }

    @Test
    fun `compact thumb length preserves 32dp pill unless track is very short`() {
        assertEquals(64f, ScrollIndicatorMath.computeCompactThumbLengthPx(400f, 64f), 0.01f)
        assertEquals(45f, ScrollIndicatorMath.computeCompactThumbLengthPx(100f, 64f), 0.01f)
    }

    @Test
    fun `thumb length scales proportionally and respects min and max bounds`() {
        // 1:4 viewport to content ratio -> 25% of 200px = 50px
        assertEquals(50f, ScrollIndicatorMath.computeThumbLengthPx(500f, 2000f, 200f, minThumbPx = 24f), 0.01f)
        // Very long list clamps to minThumbPx
        assertEquals(24f, ScrollIndicatorMath.computeThumbLengthPx(500f, 50000f, 200f, minThumbPx = 24f), 0.01f)
        // Short list clamps to 55% of track
        assertEquals(110f, ScrollIndicatorMath.computeThumbLengthPx(900f, 1000f, 200f, minThumbPx = 24f), 0.01f)
    }

    @Test
    fun `pointer to progress maps thumb center across travel span`() {
        // track = 200, thumb = 40 -> travel = 160, centers in [20, 180]
        assertEquals(0f, ScrollIndicatorMath.pointerToProgress(0f, 200f, 40f), 0.001f)
        assertEquals(0f, ScrollIndicatorMath.pointerToProgress(20f, 200f, 40f), 0.001f)
        assertEquals(0.5f, ScrollIndicatorMath.pointerToProgress(100f, 200f, 40f), 0.001f)
        assertEquals(1f, ScrollIndicatorMath.pointerToProgress(180f, 200f, 40f), 0.001f)
        assertEquals(1f, ScrollIndicatorMath.pointerToProgress(200f, 200f, 40f), 0.001f)
    }

    @Test
    fun `scroll state progress handles empty and exact boundaries`() {
        assertEquals(0f, ScrollIndicatorMath.computeScrollProgress(0, 0), 0.001f)
        assertEquals(0f, ScrollIndicatorMath.computeScrollProgress(0, 1000), 0.001f)
        assertEquals(0.25f, ScrollIndicatorMath.computeScrollProgress(250, 1000), 0.001f)
        assertEquals(1f, ScrollIndicatorMath.computeScrollProgress(1200, 1000), 0.001f)
    }

    @Test
    fun `lazy progress pins top and bottom boundaries regardless of item height variance`() {
        assertEquals(
            0f,
            ScrollIndicatorMath.computeLazyProgress(
                firstVisibleLineIndex = 0,
                firstVisibleLineOffsetPx = 10,
                avgLineSizePx = 100f,
                totalLines = 20,
                viewportPx = 500f,
                canScrollBackward = false,
                canScrollForward = true,
            ),
            0.001f,
        )
        assertEquals(
            1f,
            ScrollIndicatorMath.computeLazyProgress(
                firstVisibleLineIndex = 13,
                firstVisibleLineOffsetPx = 50,
                avgLineSizePx = 100f,
                totalLines = 20,
                viewportPx = 500f,
                canScrollBackward = true,
                canScrollForward = false,
            ),
            0.001f,
        )
        assertEquals(
            0.5f,
            ScrollIndicatorMath.computeLazyProgress(
                firstVisibleLineIndex = 7,
                firstVisibleLineOffsetPx = 50,
                avgLineSizePx = 100f,
                totalLines = 20,
                viewportPx = 500f,
                canScrollBackward = true,
                canScrollForward = true,
            ),
            0.001f,
        )
    }

    @Test
    fun `progress to lazy target computes item index and in-item offset for list and grid`() {
        assertEquals(0 to 0, ScrollIndicatorMath.progressToLazyTarget(0f, 40, 2, 100f, 500f))
        assertEquals(39 to 100, ScrollIndicatorMath.progressToLazyTarget(1f, 40, 2, 100f, 500f))
        // 40 items / 2 cols = 20 lines * 100px = 2000px; viewport 500 -> scrollable = 1500
        // 50% -> offset 750px -> line 7, offset 50 -> itemIndex 14, offset 50
        assertEquals(14 to 50, ScrollIndicatorMath.progressToLazyTarget(0.5f, 40, 2, 100f, 500f))
    }

    @Test
    fun `lazy progress and target account for content padding and spacing on short gallery`() {
        // 3 rows * 260px + 2 * 50px spacing + 240px top + 320px bottom = 1440px total
        // viewport = 1000px -> scrollable = 440px (previously clamped to 0 when padding/spacing were ignored)
        val progress = ScrollIndicatorMath.computeLazyProgress(
            firstVisibleLineIndex = 0,
            firstVisibleLineOffsetPx = 220,
            avgLineSizePx = 260f,
            totalLines = 3,
            viewportPx = 1000f,
            canScrollBackward = true,
            canScrollForward = true,
            mainAxisSpacingPx = 50f,
            beforeContentPaddingPx = 240f,
            afterContentPaddingPx = 320f,
        )
        assertEquals(0.5f, progress, 0.001f)

        val target = ScrollIndicatorMath.progressToLazyTarget(
            progress = 0.5f,
            totalItems = 12,
            itemsPerLine = 4,
            avgLineSizePx = 260f,
            viewportPx = 1000f,
            mainAxisSpacingPx = 50f,
            beforeContentPaddingPx = 240f,
            afterContentPaddingPx = 320f,
        )
        assertEquals(0 to 220, target)
    }

    @Test
    fun `overflow threshold hides short scroll and allows long scroll`() {
        // Default (0, 0) shows whenever canScroll is true
        assertTrue(ScrollIndicatorMath.meetsScrollOverflowThreshold(canScroll = true, viewportPx = 500f, scrollablePx = 20f))
        assertFalse(ScrollIndicatorMath.meetsScrollOverflowThreshold(canScroll = false, viewportPx = 500f, scrollablePx = 200f))

        // Long-scroll gate: requires max(0.75 * 500 = 375, 180) = 375px
        assertFalse(
            ScrollIndicatorMath.meetsScrollOverflowThreshold(
                canScroll = true,
                viewportPx = 500f,
                scrollablePx = 220f,
                minOverflowRatio = 0.75f,
                minOverflowPx = 180f,
            ),
        )
        assertTrue(
            ScrollIndicatorMath.meetsScrollOverflowThreshold(
                canScroll = true,
                viewportPx = 500f,
                scrollablePx = 400f,
                minOverflowRatio = 0.75f,
                minOverflowPx = 180f,
            ),
        )
        // Short container still enforces minOverflowPx floor
        assertFalse(
            ScrollIndicatorMath.meetsScrollOverflowThreshold(
                canScroll = true,
                viewportPx = 120f,
                scrollablePx = 120f,
                minOverflowRatio = 0.75f,
                minOverflowPx = 180f,
            ),
        )
    }
}
