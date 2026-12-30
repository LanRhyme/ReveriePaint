// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.home.TabletProtocol
import com.reverie.paint.studio.home.TabletSettings
import com.reverie.paint.studio.home.TabletSignal
import java.nio.file.Files
import java.util.Properties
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

    @Test fun selectingAnApiReopensJustOneContextAndRespectsFocusAndActiveClients() {
        val attempts = mutableListOf<TabletProtocol>()
        val source = DesktopTabletSource { attempts.add(it); null }
        source.select(TabletProtocol.WinTab)
        source.acquire()
        source.acquire()
        source.focus(true)
        source.select(TabletProtocol.WinTab)
        source.select(TabletProtocol.WindowsInk)
        source.focus(false)
        source.select(TabletProtocol.Auto)
        source.focus(true)
        source.release()
        source.release()
        source.select(TabletProtocol.WindowsInk)
        assertEquals(listOf(TabletProtocol.WinTab, TabletProtocol.WindowsInk, TabletProtocol.Auto), attempts)
        assertEquals(listOf(0, 1, 2), TabletProtocol.entries.map { it.nativeCode })
    }

    @Test fun aSavedWindowsChoiceSurvivesRestartWithoutPersistingPressureOrAffectingLinux() {
        val directory = Files.createTempDirectory("tablet-configuration").toFile()
        try {
            val file = directory.resolve("settings.properties")
            val state = StudioState()
            val user = DesktopPreferences(directory, windows = true)
            user.restore(state)
            assertEquals(TabletProtocol.Auto, user.tablet.protocol)
            for (protocol in listOf(TabletProtocol.WindowsInk, TabletProtocol.WinTab, TabletProtocol.Auto)) {
                user.tablet.select(protocol)
                user.tablet.signal = TabletSignal.Received
                user.save(state)
                val restored = DesktopPreferences(directory, windows = true).also { it.restore(StudioState()) }
                assertEquals(protocol, restored.tablet.protocol)
                assertEquals(TabletSignal.Waiting, restored.tablet.signal)
                val linux = DesktopPreferences(directory, windows = false).also { it.restore(StudioState()) }
                assertFalse(linux.tablet.supportsProtocolChoice)
                assertEquals(TabletProtocol.Auto, linux.tablet.protocol)
            }
            val values = Properties()
            file.inputStream().use(values::load)
            values.setProperty("tablet_protocol", "future")
            file.outputStream().use { values.store(it, null) }
            val future = DesktopPreferences(directory, windows = true).also { it.restore(StudioState()) }
            assertEquals(TabletProtocol.Auto, future.tablet.protocol)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun diagnosticsSeparateAnInstalledReaderFromActualPressureAndResetAfterSwitching() {
        val state = StudioState()
        val settings = TabletSettings(true)
        settings.select(TabletProtocol.WindowsInk)
        val environment = desktopEnvironment(state, settings) {}
        settings.readers = 2
        settings.signal = TabletSignal.Unmatched
        val report = diagnosticReport(state, environment)
        assertContains(report, "Tablet API = windows_ink")
        assertContains(report, "Last tablet readers = Windows Ink")
        assertContains(report, "Last tablet signal = Unmatched")
        settings.signal = TabletSignal.Received
        settings.select(TabletProtocol.WinTab)
        assertEquals(TabletSignal.Waiting, settings.signal)
        assertEquals(0, settings.readers)
        val linux = TabletSettings(false)
        linux.select(TabletProtocol.WinTab)
        assertEquals(TabletProtocol.Auto, linux.protocol)
        assertFalse("Tablet API" in diagnosticReport(state, desktopEnvironment(state, linux) {}))
    }

    private val samples = TabletSamples(1000L)

    private fun packet(x: Float, pressure: Float, index: Int = 0, y: Float = 25f, age: Float = -1f) {
        val at = TabletSamples.STRIDE * index
        samples.buffer[at] = x
        samples.buffer[at + 1] = y
        samples.buffer[at + 2] = pressure
        samples.buffer[at + 3] = age
    }

    @Test fun aWholeTapBetweenTwoPollsBelongsOnlyToTheEarlierAwtEvent() {
        packet(30f, .405f, age = 31f)
        packet(30f, 0f, 1, age = 18f)
        samples.accept(2, 1040L)
        assertNull(samples.match(30f, 25f, 1022L, 1040L))
        assertNull(samples.match(30f, 25f, 1039L, 1040L))
        assertEquals(.405f, samples.match(30f, 25f, 1008L, 1040L))
        assertNull(samples.match(30f, 25f, 1008L, 1041L))
    }

    @Test fun cancellingATimerDrainedPressKeepsAFollowingInkContact() {
        packet(20f, .625f, y = 30f, age = 3f)
        samples.accept(1, 1003L)
        // WinTab cancellation and a fresh Ink press can arrive in the same JNI read.
        packet(0f, 0f, y = 0f, age = -1f)
        packet(260f, .75f, 1, y = 135f, age = 8f)
        samples.accept(2, 1017L)
        assertNull(samples.match(20f, 30f, 1011L, 1017L))
        assertNull(samples.match(20f, 30f, 1000L, 1017L))
        assertEquals(.75f, samples.match(260f, 135f, 1009L, 1017L))
    }

    @Test fun fastRepeatedTapsAndSubsequentHoverDoNotExchangeOrExtendPressure() {
        packet(30f, .2f, age = 38f)
        packet(30f, 0f, 1, age = 25f)
        packet(30f, .7f, 2, age = 21f)
        samples.accept(3, 1040L)
        assertEquals(.2f, samples.match(30f, 25f, 1013L, 1041L))
        packet(30f, 0f, age = 15f)
        packet(30f, 0f, 1, age = 1f)
        samples.accept(2, 1044L)
        assertNull(samples.match(30f, 25f, 1030L, 1044L))
        assertEquals(.7f, samples.match(30f, 25f, 1019L, 1044L))
    }

    @Test fun aConsumedPressStillFencesOffTheNextContactAtTheSamePixel() {
        packet(30f, .2f, age = 1f)
        samples.accept(1, 1001L)
        assertEquals(.2f, samples.match(30f, 25f, 1000L, 1001L))

        packet(30f, 0f, age = 4f)
        packet(30f, .8f, 1, age = 0f)
        samples.accept(2, 1014L)
        // A delayed drag from before the lift must not steal the next press through the 8 ms driver allowance.
        assertNull(samples.match(30f, 25f, 1009L, 1014L))
        assertEquals(.8f, samples.match(30f, 25f, 1014L, 1014L))
    }

    @Test fun hoverAfterAConsumedPressDoesNotBlockAnEarlyMousePromotion() {
        packet(30f, .2f, age = 0f)
        samples.accept(1, 1000L)
        assertEquals(.2f, samples.match(30f, 25f, 1000L, 1000L))
        packet(30f, 0f, age = 8f)
        packet(30f, 0f, 1, age = 1f)
        packet(30f, .7f, 2, age = 0f)
        samples.accept(3, 1018L)
        assertEquals(.7f, samples.match(30f, 25f, 1016L, 1018L))
    }

    @Test fun aStallCanOnlyRecoverFreshTimedInputAndNeverRefreshesItsExpiry() {
        packet(30f, .25f, age = 14f)
        samples.accept(1, 1100L)
        assertNull(samples.match(30f, 25f, 1050L, 1101L))
        assertEquals(.25f, samples.match(30f, 25f, 1083L, 1101L))
        packet(20f, .5f, age = 63f)
        samples.accept(1, 1112L)
        assertNull(samples.match(20f, 25f, 1109L, 1114L))
        packet(30f, .3f, age = 0f)
        samples.accept(1, 1100L)
        assertNull(samples.match(30f, 25f, 1100L, 1100L))
    }

    @Test fun onlyAnOrderedNormalUpCanRetainAQuickTap() {
        for (age in listOf(-1f, 10f, 14f, 65f, Float.NaN, Float.POSITIVE_INFINITY)) {
            packet(30f, .5f, age = 10f)
            packet(30f, 0f, 1, age = age)
            samples.accept(2, 1020L)
            assertNull(samples.match(30f, 25f, 1008L, 1021L))
        }
        packet(30f, .5f, age = 10f)
        packet(30f, Float.NaN, 1, age = 5f)
        samples.accept(2, 1020L)
        assertNull(samples.match(30f, 25f, 1010L, 1021L))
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

    private fun timedReversal() {
        packet(30f, .2f, age = 9f)
        packet(35f, .5f, 1, age = 5f)
        packet(30f, .8f, 2, age = 1f)
        samples.accept(3, 1009L)
    }

    @Test fun aFastReversalKeepsBothVisitsToTheSamePixel() {
        timedReversal()
        assertEquals(.2f, samples.match(30f, 25f, 1000L, 1009L))
        assertEquals(.5f, samples.match(35f, 25f, 1004L, 1009L))
        assertEquals(.8f, samples.match(30f, 25f, 1008L, 1009L))
    }

    @Test fun aCoalescedReversalStillConsumesAllEarlierPackets() {
        timedReversal()
        assertNull(samples.match(26f, 25f, 1000L, 1009L)) // Exactly four pixels away.
        assertEquals(.8f, samples.match(30f, 25f, 1008L, 1009L))
        assertNull(samples.match(30f, 25f, 1000L, 1009L))
        assertNull(samples.match(35f, 25f, 1004L, 1009L))
    }

    @Test fun equallyClosePacketsWithEqualPressureStillRepresentSeparateMoves() {
        packet(31f, .4f, age = 8f)
        packet(32f, .4f, 1, age = 2f)
        samples.accept(2, 1010L)
        assertEquals(.4f, samples.match(31.5f, 25f, 1002L, 1010L))
        assertEquals(.4f, samples.match(31.5f, 25f, 1008L, 1010L))
    }

    @Test fun equalOrMissingCaptureTimesKeepNewestFirstOrder() {
        packet(30f, .2f)
        samples.accept(1, 1002L)
        packet(30f, .8f)
        samples.accept(1, 1008L)
        assertEquals(.8f, samples.match(30f, 25f, 1002L, 1008L))

        packet(30f, .3f, age = 1f)
        packet(30f, .9f, 1, age = 1f)
        samples.accept(2, 1010L)
        assertEquals(.9f, samples.match(30f, 25f, 1009L, 1010L))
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
        assertEquals(0L, ReverieCoreBridge.openTablet(1L, -1))
        assertEquals(0L, ReverieCoreBridge.openTablet(1L, 3))
        assertEquals(0, ReverieCoreBridge.tabletBackends(0L))
        assertEquals(0, ReverieCoreBridge.tabletBackends(-1L))
        assertEquals(0f, ReverieCoreBridge.tabletPress(0L, true, 12, 45))
        assertEquals(0f, ReverieCoreBridge.tabletPress(-1L, false, 12, 45))
        assertEquals(-1, ReverieCoreBridge.readTablet(0L, samples.buffer))
        assertEquals(-1, ReverieCoreBridge.readTablet(-1L, samples.buffer))
        assertEquals(-1, ReverieCoreBridge.readTablet(1L, FloatArray(1)))
        ReverieCoreBridge.closeTablet(-1L)
    }
}
