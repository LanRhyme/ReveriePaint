// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.RenderScheduleMode
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopStrokePreviewTest {
    @Test fun eachModeAppliesItsOwnIntervalFromTheLastCompletedFrame() {
        for ((mode, interval) in listOf(
            RenderScheduleMode.PERFORMANCE to 0L,
            RenderScheduleMode.BALANCED to 11_000_000L,
            RenderScheduleMode.POWER_SAVER to 18_000_000L,
        )) {
            val preview = DesktopStrokePreview(mode)
            assertTrue(preview.take(changed = true, busy = false, now = 0L))
            val finish = 4_000_000L
            preview.rendered(finish)
            if (interval > 0) {
                assertFalse(preview.take(changed = true, busy = false, now = finish + interval - 1))
            }
            // Even if no more motion arrives, the first eligible tick must publish the pending ink.
            assertTrue(preview.take(changed = interval == 0L, busy = false, now = finish + interval))
            preview.rendered(finish + interval)
            assertFalse(preview.take(changed = false, busy = false, now = finish + 2 * interval))
        }
    }

    @Test fun emptyProbesAndABusyEventThreadDoNotLoseOrPostponeTheFirstVisibleFrame() {
        val preview = DesktopStrokePreview(RenderScheduleMode.POWER_SAVER)
        assertTrue(preview.take(changed = true, busy = false, now = 0L))
        // No dirty tiles yet. A move makes pixels visible while the previous stroke is on the EDT.
        assertFalse(preview.take(changed = true, busy = true, now = 1L))
        assertTrue(preview.take(changed = false, busy = false, now = 2L))
        preview.rendered(now = 3L)
        assertFalse(preview.take(changed = true, busy = false, now = 8_000_000L))
        assertFalse(preview.take(changed = true, busy = true, now = 24_000_000L))
        assertTrue(preview.take(changed = false, busy = false, now = 32_000_000L))
        preview.rendered(now = 33_000_000L)
        assertFalse(preview.take(changed = false, busy = false, now = 60_000_000L))
    }
}
