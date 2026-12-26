/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZuiPenHapticClientTest {

    class FakeZuiService {
        var ready = true
        var failNext = false
        var continuousArgs: Triple<Int, Int, Int>? = null
        var impactArgs: List<Int>? = null
        var stopArg: Int? = null
        var useHapticArg: Boolean? = null

        private fun maybeFail() {
            if (failNext) {
                failNext = false
                throw RuntimeException("binder failure")
            }
        }

        fun isHapticReady(): Boolean {
            maybeFail()
            return ready
        }

        fun setHapticContinuousParams(type: Int, level: Int, friction: Int): Boolean {
            maybeFail()
            continuousArgs = Triple(type, level, friction)
            return true
        }

        fun setHapticImpactParams(impact: Int, level: Int, times: Int, cutoff: Int): Boolean {
            maybeFail()
            impactArgs = listOf(impact, level, times, cutoff)
            return true
        }

        fun stopHaptic(delay: Int): Boolean {
            maybeFail()
            stopArg = delay
            return true
        }

        fun setUseHaptic(enabled: Boolean) {
            maybeFail()
            useHapticArg = enabled
        }
    }

    private class PackagePrivateZuiService {
        fun isHapticReady(): Boolean = true
        fun setHapticContinuousParams(type: Int, level: Int, friction: Int): Boolean = true
        fun stopHaptic(delay: Int): Boolean = true
    }

    @Test
    fun `non-public service implementation still resolves methods`() {
        val client = ZuiPenHapticClient.forTestService(PackagePrivateZuiService())
        assertTrue(client.isAvailable)
        assertTrue(client.isHapticReady())
        assertTrue(client.startContinuous(LenovoPenHapticType.PENCIL.id))
        assertTrue(client.stopContinuous())
    }

    @Test
    fun `absent service degrades to no-op`() {
        val client = ZuiPenHapticClient.forTestService(null)
        assertFalse(client.isAvailable)
        assertFalse(client.isHapticReady())
        assertFalse(client.startContinuous(LenovoPenHapticType.PENCIL.id))
        assertFalse(client.stopContinuous())
        assertFalse(client.triggerImpact(ZuiPenHapticClient.IMPACT_CLICK))
        client.setUseHaptic(true)
        client.setEraserRect(emptyList(), emptyList())
    }

    @Test
    fun `available service invokes continuous and stop with validated params`() {
        val service = FakeZuiService()
        val client = ZuiPenHapticClient.forTestService(service)
        assertTrue(client.isAvailable)
        assertTrue(client.isHapticReady())
        assertTrue(client.startContinuous(LenovoPenHapticType.CHISEL_MARKER.id, levelId = 4, friction = true))
        assertEquals(Triple(34, 4, 1), service.continuousArgs)
        assertTrue(client.startContinuous(LenovoPenHapticType.ERASER.id, levelId = 99, friction = false))
        assertEquals(Triple(35, 5, 0), service.continuousArgs)
        assertTrue(client.stopContinuous())
        assertEquals(0, service.stopArg)
    }

    @Test
    fun `impact validates times and cutoff bounds`() {
        val service = FakeZuiService()
        val client = ZuiPenHapticClient.forTestService(service)
        assertFalse(client.triggerImpact(ZuiPenHapticClient.IMPACT_CLICK, times = 0))
        assertFalse(client.triggerImpact(ZuiPenHapticClient.IMPACT_CLICK, times = 11))
        assertFalse(client.triggerImpact(ZuiPenHapticClient.IMPACT_CLICK, cutoffMs = 301))
        assertNull(service.impactArgs)
        assertTrue(client.triggerImpact(ZuiPenHapticClient.IMPACT_BRUSH_CHANGE, levelId = 3, times = 2, cutoffMs = 20))
        assertEquals(listOf(4, 3, 2, 20), service.impactArgs)
    }

    @Test
    fun `binder exception is swallowed and reports failure`() {
        val service = FakeZuiService().apply { failNext = true }
        val client = ZuiPenHapticClient.forTestService(service)
        assertFalse(client.isHapticReady())
        service.failNext = true
        assertFalse(client.startContinuous(LenovoPenHapticType.PENCIL.id))
        service.failNext = true
        assertFalse(client.triggerImpact(ZuiPenHapticClient.IMPACT_CLICK))
    }

    @Test
    fun `setUseHaptic forwards boolean`() {
        val service = FakeZuiService()
        val client = ZuiPenHapticClient.forTestService(service)
        client.setUseHaptic(true)
        assertEquals(true, service.useHapticArg)
        client.setUseHaptic(false)
        assertEquals(false, service.useHapticArg)
    }

    @Test
    fun `system level falls back to firmly outside range`() {
        assertEquals(1, ZuiPenHapticClient.levelFromSystemSetting(1))
        assertEquals(5, ZuiPenHapticClient.levelFromSystemSetting(5))
        assertEquals(3, ZuiPenHapticClient.levelFromSystemSetting(0))
        assertEquals(3, ZuiPenHapticClient.levelFromSystemSetting(6))
    }
}
