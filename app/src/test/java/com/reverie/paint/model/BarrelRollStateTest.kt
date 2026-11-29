/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarrelRollStateTest {
    private val deviceId = 42
    private val roll = BarrelRollState(deviceId)

    @Test
    fun `sensor samples keep their own time while tip updates are rate limited`() {
        roll.record(0.25f, 100)
        assertTrue(roll.applyPending(100))
        roll.record(-0.125f, 105)
        assertFalse(roll.applyPending(149))
        assertEquals(90.0, roll.appliedDegrees, 0.0)
        assertEquals(90.0, roll.sampleAt(deviceId, 104), 0.0)
        assertEquals(-45.0, roll.sampleAt(deviceId, 105), 0.0)
        assertTrue(roll.sampleAt(deviceId, 99).isNaN())
        assertTrue(roll.applyPending(150))
        assertEquals(-45.0, roll.appliedDegrees, 0.0)
    }

    @Test
    fun `small changes across the signed half turn do not invalidate the tip`() {
        roll.record(179f / 360f, 100)
        assertTrue(roll.applyPending(100))
        roll.record(-179f / 360f, 180)
        assertFalse(roll.applyPending(180))
        roll.record(-175f / 360f, 185)
        assertTrue(roll.applyPending(185))
    }

    @Test
    fun `isolated zero and invalid samples hold the last angle until neutral is confirmed`() {
        roll.record(-0.5f, 100)
        roll.applyPending(100)
        roll.record(0f, 110)
        roll.record(Float.NaN, 115)
        roll.record(1f, 120)
        assertEquals(-180.0, roll.sampleDegrees, 0.0)
        roll.record(0f, 160)
        assertTrue(roll.applyPending(160))
        assertEquals(0.0, roll.appliedDegrees, 0.0)
    }

    @Test
    fun `bounded history discards oldest changes`() {
        for (i in 1..90) roll.record(i / 360f, i.toLong())
        assertTrue(roll.sampleAt(deviceId, 26).isNaN())
        assertEquals(27.0, roll.sampleAt(deviceId, 27), 0.0001)
        roll.record(-0.25f, 25)
        assertEquals(90.0, roll.sampleAt(deviceId, 90), 0.0001)
    }

    @Test
    fun `another input device and a replacement session cannot inherit an old angle`() {
        roll.record(0.25f, 100)
        assertTrue(roll.applyPending(100))
        assertTrue(roll.sampleAt(deviceId + 1, 100).isNaN())

        val next = BarrelRollState(deviceId)
        assertTrue(next.sampleAt(deviceId, 100).isNaN())
        assertFalse(next.hasPendingChange)
        assertEquals(0.0, next.appliedDegrees, 0.0)
        next.record(0.125f, 101)
        assertTrue(next.applyPending(101))
    }
}
