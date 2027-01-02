// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceMemoryProfileTest {
    @Test
    fun `a four GiB device can be constrained without the Android low RAM flag`() {
        val note = DeviceMemoryProfile(totalMemoryMb = 3776536L / 1024, isLowRamDevice = false)
        assertTrue(note.constrained)
        assertEquals(RenderScheduleMode.BALANCED, note.defaultRenderSchedule)
        assertEquals(32, note.brushCacheMb)
        assertTrue(DeviceMemoryProfile(4096L, false).constrained)
        assertFalse(DeviceMemoryProfile(4097L, false).constrained)
    }

    @Test
    fun `an explicit low RAM signal wins even when total memory is unavailable`() {
        for (mb in listOf(-1L, 0L, 8192L)) {
            assertTrue(DeviceMemoryProfile(mb, true).constrained)
            assertEquals(32, DeviceMemoryProfile(mb, true).brushCacheMb)
        }
    }

    @Test
    fun `unknown and larger devices retain normal rendering and brush budgets`() {
        val budgets = mapOf(-1L to 48, 0L to 48, 4608L to 32, 4609L to 48, 8704L to 48, 8705L to 64)
        for ((mb, budget) in budgets) {
            val profile = DeviceMemoryProfile(mb, false)
            assertFalse(profile.constrained)
            assertEquals(RenderScheduleMode.PERFORMANCE, profile.defaultRenderSchedule)
            assertEquals(budget, profile.brushCacheMb)
        }
    }
}
