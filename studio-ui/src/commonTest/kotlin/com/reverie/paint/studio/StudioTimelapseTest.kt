// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.studio.home.HomeArtwork
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioTimelapseTest {
    @Test fun recordingIsOptInAndImportedPreferencesUseTheAndroidBounds() {
        val state = StudioState()
        assertEquals(TimelapseSettings(false, 200, 3000, 1080, 85), state.timelapse.settings)
        assertEquals(TimelapseStats(), state.timelapse.stats)
        val low = TimelapseSettings(true, -1, -5, 0, 22)
        assertEquals(TimelapseSettings(true, 100, 100, 480, 50), low.normalized())
        val high = TimelapseSettings(true, Long.MAX_VALUE, 50_000, 50_000, 405)
        assertEquals(TimelapseSettings(true, 5000, 20_000, 3840, 100), high.normalized())
        val imported = TimelapseSettings(false, 750, 451, 800, 93)
        assertEquals(imported, imported.normalized())
        state.timelapseRecordingFailed()
        assertEquals(Res.string.lapse_record_failed, state.actions.message)
        assertFalse(state.busy)
        assertEquals(TimelapseSettings(), state.timelapse.settings)
    }

    @Test fun galleryOnlyOffersOneArtworkAndDoesNotAssumeMissingMetadataMeansEmpty() {
        val timeline = StudioTimelapseState()
        val item = HomeArtwork("project", "Clouds", 1L)
        assertNull(timeline.replay(item, false))
        var selected: HomeArtwork? = null
        timeline.onOpen = { selected = it }
        assertNull(timeline.replay(item, true))
        assertNotNull(timeline.replay(item, false)).invoke()
        assertSame(item, selected)
        timeline.hasReplay = { it.key == "saved" }
        assertNull(timeline.replay(item, false))
        assertNotNull(timeline.replay(item.copy(key = "saved"), false))
        assertEquals(TimelapseStats(), timeline.stats)
    }

    @Test fun exportUsesInclusiveZeroBasedFramesAndAccountsForTheOneSecondHold() {
        val settings = TimelapseExportOptions(start = 4, end = 11)
        assertTrue(settings.valid(12))
        assertFalse(settings.valid(11))
        assertEquals(20, settings.outputFrames)
        assertEquals(8, settings.copy(holdEndFrames = false).outputFrames)
        assertEquals(1, settings.copy(end = 4, holdEndFrames = false).outputFrames)
        val movie = settings.copy(fps = 60, durationSec = 30, showWatermark = true)
        assertTrue(movie.valid(12))
        assertEquals(1860, movie.outputFrames)
        assertFalse(settings.copy(fps = 11).valid(12))
        assertFalse(settings.copy(fps = 61).valid(12))
        val gif = settings.copy(format = TimelapseFormat.GIF, fps = 24, durationSec = 15)
        assertEquals(384, gif.outputFrames)
        assertTrue(gif.valid(12))
        assertTrue(gif.copy(fps = 8).valid(12))
        assertFalse(gif.copy(fps = 25).valid(12))
        assertFalse(gif.copy(fps = 7).valid(12))
    }

    @Test fun invalidAndEmptyRangesAreRejectedAndZipUsesEveryFrameExactlyOnce() {
        val zip = TimelapseExportOptions(format = TimelapseFormat.ZIP, start = 1, end = 8, scale = .25f)
        assertTrue(zip.valid(9))
        assertEquals(8, zip.outputFrames)
        assertFalse(zip.copy(holdEndFrames = true).valid(9))
        assertFalse(zip.copy(durationSec = 15).valid(9))
        assertFalse(zip.copy(start = 9).valid(9))
        assertFalse(zip.copy(end = 0).valid(9))
        assertFalse(zip.copy(start = -1).valid(9))
        assertFalse(zip.copy(scale = Float.NaN).valid(9))
        assertFalse(zip.copy(scale = 2f).valid(9))
        assertFalse(zip.valid(0))
    }

    @Test fun anEmptySourceNeverRequestsAFrameAndReadErrorsCanBeRetried() {
        val empty = TimelapsePlayback(0) { _, _ -> fail("Read on empty recording") }
        empty.start(false)
        empty.seek(0)
        empty.toggle()
        assertFalse(empty.playing)
        var requests = 0
        val missing = TimelapsePlayback(2) { _, deliver ->
            requests++
            if (requests == 1) error("Unreadable frame") else deliver(null)
        }
        missing.start(true)
        missing.seek(1)
        assertEquals(0, requests)
        missing.block(false)
        assertTrue(missing.failed)
        assertFalse(missing.playing)
        missing.seek(0)
        assertEquals(2, requests)
        assertTrue(missing.failed)
        missing.close()
        missing.seek(1)
        assertEquals(2, requests)
    }
}
