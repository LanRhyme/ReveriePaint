// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.AutoSaveTrigger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopAutoSaveTest {
    private var now = -100_000L
    private val timer = DesktopAutoSave { now }

    @Test
    fun lastStrokePostponesTheEarlyCheckpointAndResetForgetsPreviousWork() {
        repeat(59) { timer.changed(stroke = true) }
        now += 61_000
        assertNull(timer.due(5))
        timer.changed(stroke = true)
        now += 14_999
        assertNull(timer.due(5))
        now++
        assertEquals(AutoSaveTrigger.Idle, timer.due(5))
        timer.reset()
        now += 60_000
        assertNull(timer.due(5))
        timer.changed(stroke = false)
        assertEquals(AutoSaveTrigger.Idle, timer.due(5))
    }

    @Test
    fun failedCheckpointPreservesActivityButRetriesAtMostOnceAMinute() {
        timer.changed(stroke = false)
        now += 60_000
        assertEquals(AutoSaveTrigger.Idle, timer.due(5))
        timer.failed()
        now += 59_999
        assertNull(timer.due(5))
        now++
        assertEquals(AutoSaveTrigger.Idle, timer.due(5))
        timer.reset()
        now += 299_999
        assertNull(timer.due(5))
        now++
        assertEquals(AutoSaveTrigger.Periodic, timer.due(5))
    }
}
