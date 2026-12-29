// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge
import kotlin.test.*

class DesktopTabletTest {
    @Test fun unavailableDeviceIsRetriedOnlyAfterFocusReturnsOrAllCanvasesClose() {
        var attempts = 0
        val source = DesktopTabletSource { attempts++; null }
        source.acquire()
        assertEquals(0, attempts)
        source.focus(true)
        source.acquire()
        source.focus(true)
        source.release()
        assertEquals(1, attempts)
        source.focus(false)
        source.focus(true)
        assertEquals(2, attempts)
        source.release()
        source.focus(false)
        source.focus(true)
        assertEquals(2, attempts)
        source.acquire()
        source.release()
        assertEquals(3, attempts)
        assertFailsWith<IllegalStateException> { source.release() }
    }

    private val samples = TabletSamples(1000L)

    private fun packet(x: Float, pressure: Float, index: Int = 0, y: Float = 25f) {
        samples.buffer[3 * index] = x
        samples.buffer[3 * index + 1] = y
        samples.buffer[3 * index + 2] = pressure
    }

    @Test fun closestPacketWinsAndCoalescingCannotReplayEarlierPressure() {
        packet(28f, .1f)
        packet(30f, .4f, 1)
        packet(33f, .8f, 2)
        samples.accept(3, 1015L)
        assertEquals(.4f, samples.match(30f, 25f, 1010L, 1016L))
        assertNull(samples.match(28f, 25f, 1010L, 1017L))
        assertEquals(.8f, samples.match(33f, 26f, 1010L, 1018L))
        assertNull(samples.match(33f, 26f, 1010L, 1018L))
    }

    @Test fun penLiftHoverAndInvalidPressureInvalidateAllEarlierPackets() {
        for (value in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, 1.01f)) {
            packet(30f, .6f)
            packet(30f, value, 1)
            samples.accept(2, 1002L)
            assertNull(samples.match(30f, 25f, 1000L, 1003L))
        }
    }

    @Test fun staleQueuesDistantCoordinatesAndOldMouseEventsNeverSupplyPressure() {
        packet(30f, .6f)
        samples.accept(1, 1020L)
        assertNull(samples.match(34f, 25f, 1020L, 1020L))
        assertNull(samples.match(30f, 25f, 950L, 1020L))
        assertNull(samples.match(30f, Float.NaN, 1020L, 1020L))
        assertNull(samples.match(30f, 25f, 1090L, 1090L))
        samples.accept(1, 1120L)
        assertNull(samples.match(30f, 25f, 1120L, 1120L))
        samples.accept(1, 1110L)
        assertNull(samples.match(30f, 25f, 1110L, 1110L))
    }

    @Test fun ringRetainsLatestSampleAtRepeatedPositionAndSuppressesOldest() {
        repeat(64) { packet(it * 10f, .2f, it) }
        samples.accept(64, 1001L)
        packet(630f, .9f)
        samples.accept(1, 1005L)
        assertNull(samples.match(0f, 25f, 1005L, 1005L))
        assertEquals(.9f, samples.match(630f, 25f, 1006L, 1006L))
        assertNull(samples.match(630f, 25f, 1006L, 1006L))
    }

    @Test fun missingWindowAndStaleTokensCannotReadOrCloseAnotherSurface() {
        assertEquals(0L, ReverieCoreBridge.openTablet(0L))
        assertEquals(-1, ReverieCoreBridge.readTablet(0L, samples.buffer))
        assertEquals(-1, ReverieCoreBridge.readTablet(-1L, samples.buffer))
        assertEquals(-1, ReverieCoreBridge.readTablet(1L, FloatArray(1)))
        ReverieCoreBridge.closeTablet(-1L)
    }
}
