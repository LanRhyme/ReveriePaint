// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge
import com.reverie.paint.model.PenTilt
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
                user.tablet.pressureStats.packets.record(.625f)
                user.tablet.pressureStats.matched.record(.625f)
                user.save(state)
                val restored = DesktopPreferences(directory, windows = true).also { it.restore(StudioState()) }
                assertEquals(protocol, restored.tablet.protocol)
                assertEquals(TabletSignal.Waiting, restored.tablet.signal)
                assertEquals(0L, restored.tablet.pressureStats.packets.count)
                assertEquals(0L, restored.tablet.pressureStats.matched.count)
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

    @Test fun autoDiscoversWinTabEvenAfterInkHasAlreadyDeliveredPressure() {
        val settings = TabletSettings(true).apply { readers = 2 }
        var available = 2
        var calls = 0
        val status = TabletReaderStatus(settings) { calls++; available }
        val stats = settings.pressureStats
        stats.packets.record(.5f)
        status.onPackets()
        assertEquals(TabletSignal.Unmatched, settings.signal)
        status.onMatch(.5f)
        status.onDrain()
        assertEquals(2, settings.readers)
        assertEquals(1, calls)
        available = 3
        repeat(64) { status.onDrain() }
        assertEquals(3, settings.readers)
        assertEquals(2, calls)
        assertEquals(TabletSignal.Received, settings.signal)
        assertSame(stats, settings.pressureStats)
        assertEquals(1L, stats.matched.count)
    }

    @Test fun onlyPendingWinTabReadersArePolledAndRetriesAreThrottled() {
        val ink = TabletSettings(true).apply { select(TabletProtocol.WindowsInk) }
        val ready = TabletSettings(true).apply { readers = 3 }
        for (settings in listOf(ink, ready, TabletSettings(false))) {
            val status = TabletReaderStatus(settings) { error("Reader cannot change asynchronously") }
            repeat(64) { status.onDrain() }
        }
        val settings = TabletSettings(true).apply { select(TabletProtocol.WinTab) }
        var calls = 0
        var available = 0
        val status = TabletReaderStatus(settings) { calls++; available }
        repeat(32) { status.onDrain() }
        assertEquals(2, calls)
        available = 1
        repeat(32) { status.onDrain() }
        assertEquals(1, settings.readers)
        assertEquals(3, calls)
        assertEquals(TabletSignal.Waiting, settings.signal)
        status.unavailable()
        status.close()
        assertEquals(0, settings.readers)
        assertEquals(TabletSignal.Unavailable, settings.signal)
    }

    @Test fun closingOrReplacingTheProtocolRetiresPendingReaderChecks() {
        val settings = TabletSettings(true).apply { readers = 2 }
        val first = TabletReaderStatus(settings) { error("Closed reader") }
        first.close()
        repeat(32) { first.onDrain() }
        val reconnected = TabletReaderStatus(settings) { 3 }
        settings.signal = TabletSignal.Unmatched
        reconnected.onDrain()
        first.onMatch(.6f)
        first.unavailable()
        assertEquals(3, settings.readers)
        assertEquals(TabletSignal.Unmatched, settings.signal)
        assertEquals(0L, settings.pressureStats.matched.count)
        val previous = TabletReaderStatus(settings) { error("Previous protocol") }
        settings.select(TabletProtocol.WinTab)
        previous.onDrain()
        previous.onPackets()
        previous.onMatch(.75f)
        previous.unavailable()
        assertEquals(0, settings.readers)
        assertEquals(TabletSignal.Waiting, settings.signal)
        assertEquals(0L, settings.pressureStats.matched.count)
    }

    @Test fun pressureReportSeparatesIncomingPacketsFromPressureDeliveredBeforeTheCurve() {
        val state = StudioState()
        val settings = TabletSettings(true)
        val environment = desktopEnvironment(state, settings) {}
        val stats = settings.pressureStats
        val input = TabletSamples(1000L, stats)
        floatArrayOf(
            4837.25f, 921.75f, .125f, 65f, // Arrived too late for an AWT match.
            140.0f, 50.0f, .875f, 0f,
            781.0f, 90.0f, .5f, 0f,
        ).copyInto(input.buffer)
        input.accept(3, 1010L)
        assertNull(input.match(4837.25f, 921.75f, 945L, 1010L))
        assertContains(diagnosticReport(state, environment), "Tablet matched events = 0\n")
        stats.matched.record(assertNotNull(input.match(140f, 50f, 1010L, 1010L)))
        val report = diagnosticReport(state, environment)
        assertContains(report, "Tablet positive packets = 3 (0.125..0.875)")
        assertContains(report, "Tablet matched events = 1 (0.875..0.875)")
        assertFalse("4837.25" in report)
        assertFalse("921.75" in report)
    }

    @Test fun pressureReportIgnoresLiftsCancellationsAndInvalidValuesAcrossProtocolChanges() {
        val settings = TabletSettings(true)
        val stats = settings.pressureStats
        val input = TabletSamples(1000L, stats)
        floatArrayOf(
            1f, 2f, 0f, 0f,
            1f, 2f, 0f, -1f,
            1f, 2f, -1f, 0f,
            1f, 2f, Float.NaN, 0f,
            1f, 2f, Float.POSITIVE_INFINITY, 0f,
            1f, 2f, 1.25f, 0f,
            1f, 2f, 1f, 0f,
        ).copyInto(input.buffer)
        input.accept(7, 1005L)
        settings.select(TabletProtocol.Auto)
        assertSame(stats, settings.pressureStats)
        assertEquals(1L, stats.packets.count)
        assertEquals(1f, stats.packets.minimum)
        assertEquals(1f, stats.packets.maximum)
        settings.select(TabletProtocol.WindowsInk)
        input.accept(7, 1010L)
        stats.matched.record(1f)
        assertEquals(0L, settings.pressureStats.packets.count)
        assertEquals(0L, settings.pressureStats.matched.count)
    }

    @Test fun linuxPressSnapshotsMayBeMatchedWithoutAPacketAndSurviveNoOpSelection() {
        val state = StudioState()
        val settings = TabletSettings(false)
        val environment = desktopEnvironment(state, settings) {}
        val stats = settings.pressureStats
        stats.matched.record(.75f)
        stats.matched.record(.25f)
        settings.select(TabletProtocol.WindowsInk)
        val report = diagnosticReport(state, environment)
        assertContains(report, "Tablet positive packets = 0\n")
        assertContains(report, "Tablet matched events = 2 (0.25..0.75)")
        assertFalse("Tablet API" in report)
    }

    private val samples = TabletSamples(1000L)

    private fun packet(x: Float, pressure: Float, index: Int = 0, y: Float = 25f, age: Float = -1f) {
        val at = TabletSamples.STRIDE * index
        samples.buffer[at] = x
        samples.buffer[at + 1] = y
        samples.buffer[at + 2] = pressure
        samples.buffer[at + 3] = age
    }

    private fun reader(settings: TabletSettings = TabletSettings(true).apply { readers = 1 }) =
        TabletReaderStatus(settings) { error("Matching must not query native readers") }

    private fun axes(x: Float, y: Float, index: Int = 0) {
        val offset = TabletSamples.TILT_OFFSET + index * 2
        samples.buffer[offset] = x
        samples.buffer[offset + 1] = y
    }

    @Test fun aPressSnapshotIncludesBothAxesWithoutConsumingALaterMotion() {
        packet(40f, .65f, age = 2f)
        axes(27f, -8f)
        samples.accept(1, 1010L)
        assertNull(samples.match(20f, 25f, 1000L, 1010L))
        samples.pressAxes[0] = -33.5f
        samples.pressAxes[1] = 47f
        samples.pressAxes[2] = 1f
        assertEquals(.39f, samples.matchPress(.39f))
        assertTrue(samples.matchedEraser)
        assertEquals(PenTilt.of(-33.5f, 47f), samples.matchedTilt)
        assertEquals(.65f, samples.match(40f, 25f, 1008L, 1011L))
        assertFalse(samples.matchedEraser)
        assertEquals(PenTilt.of(27f, -8f), samples.matchedTilt)
        for (pressure in listOf(0f, Float.NaN, -1f, 2f)) {
            assertNull(samples.matchPress(pressure))
            assertFalse(samples.matchedEraser)
            assertEquals(PenTilt.Upright, samples.matchedTilt)
        }
    }

    @Test fun tiltAndPressureAreMatchedAsOnePacketAcrossPollingTheSamePixelTwice() {
        packet(40f, .2f, age = 8f)
        axes(-32f, 74f)
        packet(40f, .4f, 1, age = 2f)
        axes(3.25f, -6f, 1)
        samples.buffer[TabletSamples.ROTATION_OFFSET] = 315f
        samples.buffer[TabletSamples.ROTATION_OFFSET + 1] = 23.5f
        samples.accept(2, 1010L)
        packet(50f, .75f, age = 0f)
        axes(Float.NaN, -90f)
        samples.buffer[TabletSamples.ROTATION_OFFSET] = Float.NaN
        samples.accept(1, 1012L)
        assertEquals(.2f, samples.match(40f, 25f, 1002L, 1012L))
        assertEquals(PenTilt.of(-32f, 60f, -45f), samples.matchedTilt)
        assertEquals(.4f, samples.match(40f, 25f, 1008L, 1012L))
        assertEquals(PenTilt.of(3.25f, -6f, 23.5f), samples.matchedTilt)
        assertEquals(.75f, samples.match(50f, 25f, 1012L, 1012L))
        assertEquals(0f, samples.matchedTilt.x)
        assertEquals(-60f, samples.matchedTilt.y)
        assertEquals(0f, samples.matchedTilt.rotation)
        assertNull(samples.match(50f, 25f, 1012L, 1012L))
        assertEquals(PenTilt.Upright, samples.matchedTilt)
    }

    @Test fun ringWrapDropsEraserTiltAndPressureTogetherAndHandlesTheLastNativeSlot() {
        for (index in 0 until 64) {
            packet(index * 10f, .75f, index)
            axes(-15f, index * .5f, index)
            samples.buffer[TabletSamples.ERASER_OFFSET + index] = 1f
        }
        samples.accept(64, 1005L)
        packet(640f, .5f)
        samples.buffer[TabletSamples.ERASER_OFFSET] = Float.NaN
        axes(42f, 29.5f)
        samples.accept(1, 1006L)
        assertNull(samples.match(0f, 25f, 1005L, 1006L))
        assertEquals(.75f, samples.match(630f, 25f, 1005L, 1006L))
        assertTrue(samples.matchedEraser)
        assertEquals(PenTilt.of(-15f, 31.5f), samples.matchedTilt)
        assertEquals(.5f, samples.match(640f, 25f, 1006L, 1006L))
        assertFalse(samples.matchedEraser)
        assertEquals(PenTilt.of(42f, 29.5f), samples.matchedTilt)
    }

    @Test fun aFourTimesWinTabDragCanLandJustOutsideTheNormalRadius() {
        // The virtual 800 x 600 tablet at (20226, 16917) maps to (247, 155).
        // Windows promotes (246, 154), which JDK 17 rounds down to (61, 38).
        for (protocol in listOf(TabletProtocol.Auto, TabletProtocol.WinTab)) {
            val status = reader(TabletSettings(true).apply { select(protocol); readers = 1 })
            packet(247f, .498f, y = 155f, age = 1f)
            samples.buffer[TabletSamples.ERASER_OFFSET] = 1f
            axes(-2.25f, 20f)
            samples.accept(1, 1010L)
            assertNull(samples.match(244f, 152f, 1009L, 1010L))
            assertFalse(samples.matchedEraser)
            assertEquals(.498f, samples.matchAwt(61, 38, 4.0, 4.0, 1009L, 1010L, status))
            assertTrue(samples.matchedEraser)
            assertEquals(PenTilt.of(-2.25f, 20f), samples.matchedTilt)
            assertNull(samples.matchAwt(61, 38, 4.0, 4.0, 1009L, 1010L, status))
            assertEquals(PenTilt.Upright, samples.matchedTilt)
        }
    }

    @Test fun highDpiRecoveryNeedsAnUnambiguousLiveWinTabReader() {
        packet(247f, .498f, y = 155f, age = 1f)
        samples.accept(1, 1010L)
        fun recover(status: TabletReaderStatus?) = samples.matchAwt(61, 38, 4.0, 4.0, 1009L, 1010L, status)
        assertNull(recover(null))
        for (mask in listOf(0, 2, 3, 4, 5)) {
            assertNull(recover(reader(TabletSettings(true).apply { readers = mask })))
        }
        assertNull(recover(reader(TabletSettings(false).apply { readers = 1 })))
        assertNull(recover(reader(TabletSettings(true).apply { select(TabletProtocol.WindowsInk); readers = 1 })))
        assertNull(recover(reader().apply { close() }))
        val changed = TabletSettings(true)
        val previous = reader(changed)
        changed.select(TabletProtocol.WinTab)
        changed.readers = 1
        assertNull(recover(previous))
        assertEquals(.498f, recover(reader(changed)))
    }

    @Test fun highDpiRecoveryChecksBothJdkRoundingBoundariesWithoutExpandingTheRadius() {
        val status = reader()
        for ((x, y) in listOf(
            241f to 155f, 247f to 149f, // Opposite half-pixel ties round to the previous logical point.
            248f to 152f, 244f to 156f, 246.75f to 155f, 247f to Float.NaN,
        )) {
            packet(0f, 0f)
            packet(x, .7f, 1, y, 0f)
            samples.accept(2, 1010L)
            assertNull(samples.matchAwt(61, 38, 4.0, 4.0, 1010L, 1010L, status))
        }
        packet(3f, .7f, y = 3f, age = 0f)
        samples.accept(1, 1010L)
        for (scale in listOf(1.0, 2.5, 3.0, 3.75, 6.0)) {
            assertNull(samples.matchAwt(0, 0, scale, scale, 1010L, 1010L, status))
        }
        assertNull(samples.matchAwt(0, 0, 4.0, 4.5, 1010L, 1010L, status))
        assertEquals(.7f, samples.matchAwt(0, 0, 4.5, 4.5, 1010L, 1010L, status))
    }

    @Test fun ordinaryMatchesTakePriorityAndAmbiguousWinTabPacketsAreNotConsumed() {
        val status = reader()
        packet(246f, .3f, y = 154f, age = 5f)
        packet(247f, .7f, 1, 155f, 1f)
        samples.accept(2, 1010L)
        assertEquals(.3f, samples.matchAwt(61, 38, 4.0, 4.0, 1009L, 1010L, status))
        assertEquals(.7f, samples.matchAwt(61, 38, 4.0, 4.0, 1009L, 1010L, status))
        packet(247f, .4f, y = 152f, age = 2f)
        packet(253f, .9f, 1, 158f, 1f)
        samples.accept(2, 1010L)
        assertNull(samples.matchAwt(50, 31, 5.0, 5.0, 1009L, 1010L, status))
        assertEquals(.4f, samples.match(247f, 152f, 1008L, 1010L))
        assertEquals(.9f, samples.match(253f, 158f, 1009L, 1010L))
    }

    @Test fun highDpiRecoveryRejectsUncertainTimesAndCannotCrossAnUp() {
        val status = reader()
        fun recover(time: Long) = samples.matchAwt(61, 38, 4.0, 4.0, time, 1020L, status)
        for (age in listOf(-1f, 9f, 65f)) {
            packet(0f, 0f)
            packet(247f, .7f, 1, 155f, age)
            samples.accept(2, 1020L)
            assertNull(recover(1020L))
        }
        packet(247f, .7f, y = 155f, age = 10f)
        packet(247f, 0f, 1, 155f, 5f)
        samples.accept(2, 1020L)
        assertNull(recover(1001L))
        assertNull(recover(1015L))
        assertNull(recover(1019L))
        assertEquals(.7f, recover(1010L))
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

    @Test fun stalledLinuxDragsRetainFreshPacketsAndRetireCoalescedMovesAtDoubleScale() {
        // XI2 and AWT in the 200% scale replay. The 76 ms poll gap exceeds the age of each packet.
        packet(153f, .24f, y = 355f, age = 54f)
        packet(179f, .30f, 1, y = 362f, age = 32f)
        packet(204f, .36f, 2, y = 369f, age = 13f)
        samples.accept(3, 1076L)
        assertEquals(.24f, samples.match(152f, 354f, 1022L, 1076L))
        assertEquals(.36f, samples.match(204f, 368f, 1063L, 1076L))
        assertNull(samples.match(178f, 362f, 1044L, 1076L))
        packet(459f, .96f, y = 437f, age = 89f)
        samples.accept(1, 1174L)
        assertNull(samples.match(458f, 436f, 1085L, 1174L))
        assertNull(samples.match(458f, 436f, 1174L, 1174L))
    }

    @Test fun theFirstTimedLiftCannotLeaveAnUntimedPenSampleForAMouseClick() {
        packet(40f, .6f)
        samples.accept(1, 1002L)
        packet(40f, 0f, age = 2f)
        samples.accept(1, 1012L)
        assertNull(samples.match(40f, 25f, 1011L, 1012L))
        assertNull(samples.match(40f, 25f, 1001L, 1012L))
    }

    @Test fun switchingToTimedReportsRetainsOnlyTheOrderedPartOfTheStroke() {
        packet(40f, .2f)
        samples.accept(1, 1002L)
        packet(60f, .8f, age = 9f)
        packet(60f, 0f, 1, age = 4f)
        samples.accept(2, 1020L)
        assertNull(samples.match(40f, 25f, 1003L, 1020L))
        assertNull(samples.match(60f, 25f, 1016L, 1020L))
        assertEquals(.8f, samples.match(60f, 25f, 1011L, 1020L))
    }

    @Test fun aConsumedUntimedPressStillRequiresAFenceForTheNextTimedContact() {
        packet(40f, .2f)
        samples.accept(1, 1002L)
        assertEquals(.2f, samples.match(40f, 25f, 1002L, 1002L))
        packet(40f, 0f, age = 3f)
        packet(40f, .8f, 1, age = 0f)
        samples.accept(2, 1012L)
        assertNull(samples.match(40f, 25f, 1008L, 1012L))
        assertEquals(.8f, samples.match(40f, 25f, 1012L, 1012L))
    }

    @Test fun expiringSamplesDuringAStallDoesNotLoseTheNextLiftBoundary() {
        packet(40f, .2f, age = 0f)
        samples.accept(1, 1000L)
        assertEquals(.2f, samples.match(40f, 25f, 1000L, 1000L))
        packet(40f, 0f, age = 4f)
        packet(40f, .8f, 1, age = 0f)
        samples.accept(2, 1080L)
        assertNull(samples.match(40f, 25f, 1073L, 1080L))
        assertEquals(.8f, samples.match(40f, 25f, 1080L, 1080L))
    }

    @Test fun aStalePacketBeforeAFreshLiftCannotMakeTheNextPressAvailableEarlier() {
        packet(40f, .2f, age = 80f)
        packet(40f, 0f, 1, age = 4f)
        packet(40f, .8f, 2, age = 0f)
        samples.accept(3, 1080L)
        assertNull(samples.match(40f, 25f, 1073L, 1080L))
        assertEquals(.8f, samples.match(40f, 25f, 1080L, 1080L))
    }

    @Test fun untimedPacketsFromASecondDeviceCannotStealAnEarlierTimedTap() {
        packet(40f, .2f, age = 9f)
        packet(40f, 0f, 1, age = 5f)
        packet(40f, .8f, 2)
        samples.accept(3, 1010L)
        assertEquals(.2f, samples.match(40f, 25f, 1001L, 1010L))
        assertEquals(.8f, samples.match(40f, 25f, 1010L, 1010L))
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

    @Test fun delayedTapOnlyMatchesTheOriginalPenEventAndKeepsTheMouseAtTheSamePixelDry() {
        for (lag in listOf(69, 85, 128)) {
            val down = 1000L + lag * 10
            val now = down + lag
            packet(482f, .405f, y = 256f, age = lag.toFloat())
            axes(-24f, 11f)
            samples.buffer[TabletSamples.ERASER_OFFSET] = 1f
            samples.buffer[TabletSamples.ROTATION_OFFSET] = 90f
            packet(482f, 0f, 1, 256f, lag - 14f)
            samples.accept(2, now)
            // The entry is neither a fallback snapshot for a fresh event nor a current contact.
            assertFalse(samples.timely(down, now))
            for (time in listOf(down - 9, down + 9, down + 14, down + 25, now)) {
                assertNull(samples.match(482f, 256f, time, now))
            }
            assertNull(samples.match(486f, 256f, down, now))
            assertEquals(.405f, samples.matchAwt(241, 128, 2.0, 2.0, down, now, reader()))
            assertTrue(samples.matchedEraser)
            assertEquals(PenTilt.of(-24f, 11f, 90f), samples.matchedTilt)
            assertNull(samples.match(482f, 256f, down + 25, now))
            assertFalse(samples.matchedEraser)
            assertEquals(PenTilt.Upright, samples.matchedTilt)
        }
    }

    @Test fun timerBeforeAnEdtStallKeepsTheEraserForOnlyTheOriginalTap() {
        packet(482f, .405f, y = 256f, age = 3f)
        samples.buffer[TabletSamples.ERASER_OFFSET] = 1f
        samples.accept(1, 1023L)
        samples.accept(0, 1026L)
        packet(482f, 0f, y = 256f, age = 82f)
        samples.accept(1, 1116L)
        assertNull(samples.match(482f, 256f, 1055L, 1116L))
        assertEquals(.405f, samples.matchAwt(482, 256, 1.0, 1.0, 1022L, 1116L, reader()))
        assertTrue(samples.matchedEraser)
        assertNull(samples.matchAwt(482, 256, 1.0, 1.0, 1055L, 1120L, reader()))
        assertFalse(samples.matchedEraser)
    }

    @Test fun aLateWinTabPromotionRequiresOnePrimaryPressInTheOriginalPixelAndBeforeLift() {
        val status = reader()
        packet(482f, .405f, y = 256f, age = 109f)
        samples.buffer[TabletSamples.ERASER_OFFSET] = 1f
        packet(482f, 0f, 1, 256f, 96f)
        samples.accept(2, 1109L)
        fun recover(
            time: Long, x: Int = 482, primary: Boolean = true, source: TabletReaderStatus? = status,
        ) = samples.matchAwt(x, 256, 1.0, 1.0, time, 1109L, source, primary)
        assertNull(recover(1010L, primary = false))
        assertNull(recover(1010L, x = 483))
        assertNull(recover(1010L, source = null))
        assertNull(recover(1010L, source = reader(TabletSettings(true).apply { readers = 3 })))
        assertNull(recover(991L))
        assertNull(recover(1013L))
        assertNull(recover(1035L))
        // At 400% the original pixel 482 belongs to column 120, not 121. Do not also
        // borrow the one-pixel WinTab endpoint margin for late promotion.
        assertNull(samples.matchAwt(121, 64, 4.0, 4.0, 1010L, 1109L, status, true))
        assertEquals(.405f, recover(1010L))
        assertTrue(samples.matchedEraser)
        assertNull(recover(1010L))
        assertFalse(samples.matchedEraser)
    }

    @Test fun oneSystemTickOfWinTabPromotionNeverBridgesUnknownOrAmbiguousContacts() {
        val status = reader()
        fun recover(time: Long) = samples.matchAwt(386, 205, 1.25, 1.25, time, 1128L, status, true)
        packet(482f, .4f, y = 256f, age = 128f)
        samples.accept(1, 1128L)
        assertNull(recover(1010L))
        packet(482f, 0f, y = 256f, age = 108f)
        samples.accept(1, 1128L)
        assertNull(recover(1017L))
        assertEquals(.4f, recover(1016L))
        packet(482f, .5f, y = 256f, age = 103f)
        packet(482f, .7f, 1, 256f, 102f)
        packet(482f, 0f, 2, 256f, 90f)
        samples.accept(3, 1128L)
        assertNull(recover(1036L))
        assertEquals(.5f, recover(1025L))
        assertEquals(.7f, recover(1026L))
    }

    private data class Sample(val dx: Float, val dy: Float, val ms: Long, val pressure: Float, val tilt: PenTilt)

    private fun motion(): List<Sample> = buildList {
        samples.replayMotion { dx, dy, before, pressure, tilt -> add(Sample(dx, dy, before, pressure, tilt)) }
    }

    @Test fun mergedWinTabMotionRetainsTheOrderedIntermediatePressureTiltAndRotationExactlyOnce() {
        val pen = reader()
        packet(193f, .39f, y = 142f, age = 101f)
        packet(245f, .498f, 1, 142f, 30f)
        axes(0f, -35f, 1)
        samples.buffer[TabletSamples.ROTATION_OFFSET + 1] = 97f
        samples.accept(2, 1101L)
        assertEquals(.39f, samples.matchAwt(154, 113, 1.25, 1.25, 1002, 1101, pen, primaryPress = true))
        assertTrue(motion().isEmpty())
        packet(276f, .25f, y = 169f, age = 16f)
        packet(332f, .503f, 1, 196f, 1f)
        axes(0f, 0f, 1)
        samples.buffer[TabletSamples.ROTATION_OFFSET + 1] = 0f
        samples.accept(2, 1120L)
        assertEquals(.503f, samples.matchAwt(266, 157, 1.25, 1.25, 1119, 1120, pen, dragging = true))
        assertEquals(
            listOf(
                Sample(-87f, -54f, 48, .498f, PenTilt.of(0f, -35f, 97f)),
                Sample(-56f, -27f, 15, .25f, PenTilt.Upright),
            ),
            motion(),
        )
        assertEquals(PenTilt.Upright, samples.matchedTilt)
        assertTrue(motion().isEmpty())
        assertNull(samples.match(245f, 142f, 1072, 1121))
    }

    @Test fun aConfirmedPressCanAnchorALaterDragWhileTheIntermediateSampleIsStillRecent() {
        val pen = reader()
        packet(193f, .390f, y = 142f, age = 97f)
        packet(245f, .498f, 1, 142f, 26f)
        samples.accept(2, 1097L)
        assertEquals(.39f, samples.matchAwt(128, 94, 1.5, 1.5, 1000, 1097, pen, primaryPress = true))
        packet(276f, .25f, y = 169f, age = 2f)
        samples.accept(1, 1143L)
        assertEquals(.25f, samples.matchAwt(183, 113, 1.5, 1.5, 1141, 1143, pen, dragging = true))
        assertEquals(listOf(Sample(-31f, -27f, 70, .498f, PenTilt.Upright)), motion())
    }

    @Test fun renderingTheFirstPointCanDelayAnAlreadyBufferedDragPastTheNormalMatchWindow() {
        val pen = reader()
        packet(193f, .39f, y = 141f, age = 88f)
        packet(245f, .498f, 1, 141f, 17f)
        axes(-35f, 0f, 1)
        samples.accept(2, 1088L)
        assertEquals(.39f, samples.matchAwt(96, 70, 2.0, 2.0, 1000, 1088, pen, primaryPress = true))
        samples.accept(0, 1136L)
        assertEquals(.498f, samples.matchAwt(122, 70, 2.0, 2.0, 1071, 1136, pen, dragging = true))
        assertEquals(PenTilt.of(-35f, 0f), samples.matchedTilt)
        assertTrue(motion().isEmpty())
        assertNull(samples.matchAwt(122, 70, 2.0, 2.0, 1071, 1137, pen, dragging = true))
    }

    @Test fun aLateDragRequiresAnUnbrokenWinTabStrokeAndOneMatchingEventInTimeAndSpace() {
        val pen = reader()
        for (variant in 0..9) {
            samples.accept(-1, 1000)
            packet(10f, .39f, age = 0f)
            samples.buffer[TabletSamples.ERASER_OFFSET] = 0f
            samples.accept(1, 1000)
            assertEquals(.39f, samples.matchAwt(10, 25, 1.0, 1.0, 1000, 1000, pen, primaryPress = variant != 0))
            if (variant == 1) {
                packet(10f, 0f, age = 0f)
                samples.accept(1, 1020)
            }
            packet(20f, .498f, age = if (variant == 2) -1f else 0f)
            samples.buffer[TabletSamples.ERASER_OFFSET] = if (variant == 3) 1f else 0f
            samples.accept(1, 1040)
            if (variant == 4) samples.accept(1, 1041)
            val source = if (variant == 5) null else pen
            val x = if (variant == 6) 22 else 20
            val time = if (variant == 7) 1049L else 1040L
            val now = if (variant == 8) 1169L else 1120L
            assertNull(samples.matchAwt(x, 25, 1.0, 1.0, time, now, source, dragging = variant != 9), "case $variant")
            assertTrue(motion().isEmpty())
        }
    }

    @Test fun aTimerCannotRefreshIntermediateMotionOrConnectWidelySeparatedPoints() {
        val pen = reader()
        for (middle in listOf(1006L, 1150L)) {
            samples.accept(-1, 1000L)
            packet(10f, .1f, age = 0f)
            samples.accept(1, 1000L)
            assertEquals(.1f, samples.matchAwt(10, 25, 1.0, 1.0, 1000, 1000, pen, primaryPress = true))
            samples.accept(0, minOf(middle, 1070L))
            packet(20f, .2f, age = 0f)
            samples.accept(1, middle)
            samples.accept(0, maxOf(middle, 1110L))
            packet(30f, .3f, age = 0f)
            samples.accept(1, 1170L)
            assertEquals(.3f, samples.matchAwt(30, 25, 1.0, 1.0, 1170, 1170, pen, dragging = true))
            assertTrue(motion().isEmpty())
        }
    }

    @Test fun aConsumedDownStillStopsMotionAtTheFirstLiftEvenIfANewContactArrivesBeforeTheDrag() {
        val pen = reader()
        packet(10f, .1f, age = 0f)
        samples.accept(1, 1000L)
        assertEquals(.1f, samples.matchAwt(10, 25, 1.0, 1.0, 1000, 1000, pen, primaryPress = true))
        packet(10f, 0f, age = 25f)
        packet(20f, .2f, 1, age = 10f)
        packet(30f, .3f, 2, age = 1f)
        samples.accept(3, 1030L)
        assertEquals(.3f, samples.matchAwt(30, 25, 1.0, 1.0, 1029, 1030, pen, dragging = true))
        assertTrue(motion().isEmpty())
    }

    @Test fun theLastTimedDragBeforeALiftCanStillRecoverMotionAcrossTheRingBoundary() {
        val pen = reader()
        repeat(63) { packet(0f, .9f, it, age = 0f) }
        samples.accept(63, 1000L)
        samples.accept(-1, 1000L)
        packet(10f, .1f, age = 0f)
        samples.accept(1, 1002L)
        assertEquals(.1f, samples.matchAwt(10, 25, 1.0, 1.0, 1002, 1002, pen, primaryPress = true))
        packet(20f, .2f, age = 20f)
        packet(30f, .3f, 1, age = 10f)
        packet(30f, 0f, 2, age = 1f)
        samples.accept(3, 1030L)
        assertEquals(.3f, samples.matchAwt(30, 25, 1.0, 1.0, 1020, 1030, pen, dragging = true))
        assertEquals(listOf(Sample(-10f, 0f, 10, .2f, PenTilt.Upright)), motion())
    }

    @Test fun motionOnlyCountsAcceptedSamplesInThePressureReportAndCannotBeReadTwice() {
        val settings = TabletSettings(true).apply { readers = 1 }
        val queue = TabletSamples(1000L, settings.pressureStats)
        val pen = reader(settings)
        val matched = settings.pressureStats.matched
        for (index in 0..3) {
            val offset = TabletSamples.STRIDE * index
            queue.buffer[offset] = 10f * index
            queue.buffer[offset + 1] = 50f
            queue.buffer[offset + 2] = .1f * (index + 1)
            queue.buffer[offset + 3] = 30f - 10f * index
        }
        queue.accept(4, 1030)
        pen.onMatch(assertNotNull(queue.matchAwt(0, 50, 1.0, 1.0, 1000, 1030, pen, primaryPress = true)))
        pen.onMatch(assertNotNull(queue.matchAwt(30, 50, 1.0, 1.0, 1030, 1030, pen, dragging = true)))
        assertEquals(2L, matched.count)
        queue.replayMotion { dx, _, _, _, _ -> dx == -10f }
        queue.replayMotion { _, _, _, _, _ -> fail("Replayed twice") }
        assertEquals(3L, matched.count)
        assertEquals(4L, settings.pressureStats.packets.count)
    }

    @Test fun aSingleMovementNeverBridgesADiscontinuityOrReportsAnUnconfirmedDevice() {
        val pen = reader()
        for (variant in 0..8) {
            samples.accept(-1, 1000)
            packet(20f, .35f, age = 1f)
            samples.buffer[TabletSamples.ERASER_OFFSET] = 0f
            samples.accept(1, 1001)
            assertEquals(.35f, samples.matchAwt(20, 25, 1.0, 1.0, 1000, 1001, pen, primaryPress = variant != 0))
            if (variant == 1) samples.accept(-1, 1004)
            if (variant == 2) assertNull(samples.matchAwt(30, 25, 1.0, 1.0, 1005, 1006, pen, dragging = true))
            packet(35f, .4f, age = when (variant) {
                3 -> -1f
                4 -> 22f
                5 -> 0f
                else -> 11f
            })
            if (variant == 6) samples.buffer[TabletSamples.ERASER_OFFSET] = 1f
            packet(45f, .7f, 1, age = 1f)
            samples.accept(2, 1020)
            val source = if (variant == 7) reader(TabletSettings(true).apply { readers = 3 }) else pen
            assertEquals(.7f, samples.matchAwt(45, 25, 1.0, 1.0, 1019, 1020, source, dragging = variant != 8))
            assertTrue(motion().isEmpty(), variant.toString())
        }
    }

    @Test fun stalledWinTabPressKeepsItsOwnPressureAndAxesBeforeTheFirstFreshDrag() {
        val status = reader()
        fun down(time: Long = 1020L, x: Int = 154, primary: Boolean = true, source: TabletReaderStatus? = status) =
            samples.matchAwt(x, 113, 1.25, 1.25, time, 1098L, source, primary)
        packet(192f, .390f, y = 142f, age = 78f)
        axes(15f, 20f)
        samples.buffer[TabletSamples.ERASER_OFFSET] = 1f
        samples.buffer[TabletSamples.ERASER_OFFSET + 1] = 1f
        packet(245f, .498f, 1, 142f, 2f)
        axes(0f, -35f, 1)
        samples.accept(2, 1098L)
        assertNull(down(primary = false))
        assertNull(down(source = null))
        assertNull(down(source = reader(TabletSettings(true).apply { readers = 3 })))
        assertNull(down(x = 156))
        assertNull(down(time = 1011L))
        assertNull(down(time = 1029L))
        assertEquals(.390f, down())
        assertTrue(samples.matchedEraser)
        assertEquals(PenTilt.of(15f, 20f), samples.matchedTilt)
        assertNull(down())
        assertEquals(.498f, samples.matchAwt(196, 113, 1.25, 1.25, 1096L, 1101L, status))
        assertEquals(PenTilt.of(0f, -35f), samples.matchedTilt)
    }

    @Test fun timerAndEventPollsCanSplitTheBeginningOfAWinTabStroke() {
        packet(192f, .39f, age = 1f)
        samples.accept(1, 1021L)
        val status = reader()
        fun down() = samples.matchAwt(192, 25, 1.0, 1.0, 1021L, 1102L, status, true)
        assertNull(down())
        packet(245f, .498f, age = 6f)
        samples.accept(1, 1102L)
        assertEquals(.39f, down())
        assertEquals(.498f, samples.match(245f, 25f, 1096L, 1102L))
    }

    @Test fun fastPenMayHaveIntermediateMovesInTheQueueWhenThePressIsDispatched() {
        packet(192f, .39f, age = 100f)
        packet(202f, .41f, 1, age = 92f)
        packet(210f, .44f, 2, age = 83f)
        samples.accept(3, 1100L)
        packet(245f, .498f, age = 5f)
        samples.accept(1, 1110L)
        val status = reader()
        assertEquals(.39f, samples.matchAwt(192, 25, 1.0, 1.0, 1002L, 1110L, status, true))
        assertNull(samples.matchAwt(202, 25, 1.0, 1.0, 1008L, 1110L, status))
        assertEquals(.498f, samples.matchAwt(245, 25, 1.0, 1.0, 1105L, 1110L, status))
    }

    @Test fun staleWinTabMovesCannotBecomePressesOrBridgeUnknownContacts() {
        val status = reader()
        fun down(time: Long = 1020L) = samples.matchAwt(192, 25, 1.0, 1.0, time, 1150L, status, true)
        for (next in listOf(0f, 1f, 2f, 80f, 130f, -1f)) {
            packet(192f, .39f, age = 130f)
            packet(245f, .498f, 1, age = next)
            samples.accept(2, 1150L)
            assertNull(down(1025L))
            samples.accept(-1, 1150L)
        }
        for (next in listOf(70f, 100f, 101f, -1f)) {
            packet(192f, .39f, age = 100f)
            packet(245f, .498f, 1, age = next)
            samples.accept(2, 1150L)
            assertNull(down(1050L))
            samples.accept(-1, 1150L)
        }
        packet(80f, .2f, age = 120f)
        packet(192f, .39f, 1, age = 100f)
        packet(245f, .498f, 2, age = 10f)
        samples.accept(3, 1150L)
        assertNull(down(1050L))
        samples.accept(-1, 1150L)
        packet(192f, .39f, age = 100f)
        packet(245f, .498f, 1, age = 10f)
        samples.buffer[TabletSamples.ERASER_OFFSET + 1] = 1f
        samples.accept(2, 1150L)
        assertNull(down(1050L))
    }

    @Test fun delayedPressRequiresAnOrderedLiftAndExpiresEvenAfterAPreviousPoll() {
        packet(18f, .4f, age = 4f)
        samples.accept(1, 1004L)
        assertNull(samples.match(18f, 25f, 1000L, 1084L))
        packet(18f, 0f, age = 70f)
        samples.accept(1, 1084L)
        assertEquals(.4f, samples.match(18f, 25f, 1000L, 1084L))
        for (release in listOf(-1f, 85f, 86f, 10f, Float.NaN)) {
            packet(18f, .4f, age = 85f)
            packet(18f, 0f, 1, age = release)
            samples.accept(2, 1185L)
            assertNull(samples.match(18f, 25f, 1100L, 1185L))
        }
        packet(18f, .4f, age = 85f)
        packet(18f, 0f, 1, age = 71f)
        samples.accept(2, 1285L)
        assertNull(samples.match(18f, 25f, 1200L, 1329L))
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
