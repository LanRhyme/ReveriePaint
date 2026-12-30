// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.*
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class StudioTimelapseSceneTest {
    private val bitmap = ImageBitmap(8, 6)
    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }
    private fun Panel.activate(id: StringResource) = activate(label(id))
    private fun Panel.activate(value: String) {
        val target = control {
            it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == value } == true ||
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
        }
        val button = generateSequence(target) { it.parent }.first { SemanticsActions.OnClick in it.config }
        assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true, value)
        settleDialog()
    }

    private fun Panel.adjust(range: ClosedFloatingPointRange<Float>, value: Float) {
        val slider = control { it.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.range == range }
        assertTrue(slider.config[SemanticsActions.SetProgress].action?.invoke(value) == true)
        settleDialog()
    }

    private fun panel(width: Int = 840, height: Int = 760, content: @Composable () -> Unit): Panel =
        Panel(width, height) { RevoTheme(RevoStyle(motion = RevoMotion.Off)) { content() } }

    @Test fun seekCoalescesReadsAndLateDeliveriesCannotResurrectAClosedPlayer() {
        val jobs = mutableListOf<Pair<Int, (ImageBitmap?) -> Unit>>()
        val player = TimelapsePlayback(200) { i, show -> jobs.add(i to show) }
        player.start(false)
        for (i in 1..140) player.seek(i)
        assertEquals(0, jobs.single().first)
        jobs[0].second(bitmap)
        assertEquals(listOf(0, 140), jobs.map { it.first })
        assertNull(player.visible)
        jobs[0].second(null)
        assertFalse(player.failed)
        jobs[1].second(bitmap)
        assertSame(bitmap, player.visible)
        player.seek(154)
        assertNull(player.visible)
        player.close()
        jobs[2].second(bitmap)
        assertNull(player.frame)
        assertEquals(-1, player.displayed)
    }

    @Test fun elapsedTimeControlsSpeedLoopingAndTheLastFrame() {
        val player = TimelapsePlayback(12) { _, show -> show(bitmap) }
        player.start(false)
        player.tick(250_000_000L)
        assertEquals(3, player.position)
        player.setMultiplier(2f)
        player.tick(250_000_000L)
        assertEquals(9, player.position)
        player.tick(250_000_000L)
        assertFalse(player.playing)
        assertEquals(11, player.position)
        player.toggle()
        assertEquals(0, player.position)
        player.looping = true
        player.setMultiplier(512f)
        assertEquals(128f, player.speed)
        player.tick(125_000_000L)
        assertEquals(0, player.position)
        assertTrue(player.playing)
        player.setMultiplier(0f)
        assertEquals(.25f, player.speed)
        repeat(2) { player.tick(250_000_000L) }
        assertEquals(1, player.position)
        player.close()
    }

    @Test fun preferencesUseHostUpdatesAndTheCanvasEntryOpensOnlyTheCurrentArtwork() {
        val state = StudioState()
        val recording = state.timelapse
        recording.onSettings = { recording.settings = it }
        panel(height = 1050) { TimelapsePreferences(recording) }.use {
            it.activate(Res.string.lapse_record)
            assertTrue(recording.settings.enabled)
            it.activate(label(Res.string.lapse_pixels, 1440))
            assertEquals(1440, recording.settings.resolution)
            it.activate("5000")
            assertEquals(5000, recording.settings.maxFrames)
            it.activate(Res.string.lapse_record)
            assertFalse(recording.settings.enabled)
        }
        var dismissed = false
        var opened = false
        recording.onOpen = { assertNull(it); opened = true }
        panel { TimelapseExportEntry(state) { dismissed = true } }.use {
            it.activate(Res.string.gallery_action_replay)
            assertTrue(dismissed && opened)
        }
    }

    @Test fun galleryDetailsForwardTheSpecificArtworkAndCloseBeforeOpeningReplay() {
        val artwork = HomeArtwork("doc", "Sea", 1L, 12, 9)
        val lapse = StudioTimelapseState()
        var closed = false
        var selected: HomeArtwork? = null
        lapse.onOpen = { assertTrue(closed); selected = it }
        panel {
            GalleryItemDialogContent(
                GalleryItemDialog.Info(artwork.key), GalleryEntry(artwork), remember { GalleryFolders() },
                homePalette(), { null }, null, { _, _ -> }, lapse,
            ) { closed = true }
        }.use {
            it.settleDialog()
            it.activate(Res.string.gallery_action_replay)
            assertEquals(artwork, selected)
        }
    }

    @Test fun compactAndClearBothRequireExplicitConfirmation() {
        var compacted = 0
        var cleared = 0
        panel(760, 480) {
            TimelapseDialog(
                "Sea", TimelapseStats(120, 2048), { _, show -> show(bitmap) },
                {}, { compacted++ }, { cleared++ }, {},
            )
        }.use { ui ->
            ui.settleDialog()
            ui.activate(Res.string.flipbook_pause)
            ui.adjust(0f..119f, 73f)
            ui.text(label(Res.string.lapse_position, 74, 120))
            ui.activate(Res.string.lapse_faster)
            ui.text(label(Res.string.lapse_multiplier, "2"))
            val bounds = ui.text(label(Res.string.lapse_export)).boundsInRoot
            assertTrue(bounds.height > 10f && bounds.bottom < 480, bounds.toString())
            ui.activate(Res.string.lapse_compact)
            ui.activate(Res.string.cancel)
            ui.activate(Res.string.lapse_clear)
            ui.activate(Res.string.cancel)
            assertEquals(0, compacted + cleared)
            ui.activate(Res.string.lapse_compact)
            ui.activate(Res.string.confirm)
            ui.activate(Res.string.lapse_clear)
            ui.activate(Res.string.common_delete)
            assertEquals(1, compacted)
            assertEquals(1, cleared)
        }
    }

    @Test fun exportOptionsConvertUserFrameNumbersAndResetMovieOnlyFieldsForZip() {
        val saved = mutableListOf<TimelapseExportOptions>()
        panel {
            TimelapseDialog(
                "Sea", TimelapseStats(42), { _, show -> show(bitmap) }, { saved.add(it) }, {}, {}, {},
                mp4Available = false,
            )
        }.use { ui ->
            ui.settleDialog()
            ui.activate(Res.string.lapse_export)
            ui.text(label(Res.string.lapse_no_video))
            ui.activate(label(Res.string.duration_secs, 15))
            ui.adjust(8f..24f, 20f)
            ui.activate(Res.string.lapse_watermark)
            ui.type("45")
            ui.text(label(Res.string.lapse_bad_range, 42))
            ui.type("3")
            ui.activate(Res.string.lapse_save)
            assertEquals(
                TimelapseExportOptions(
                    TimelapseFormat.GIF, 15, 20, start = 2, end = 41, showWatermark = true,
                ),
                saved.single(),
            )
            ui.activate(Res.string.lapse_export)
            ui.activate(Res.string.lapse_zip)
            ui.activate(label(Res.string.theme_value_percent, 25))
            ui.activate(Res.string.lapse_save)
            assertEquals(TimelapseExportOptions(TimelapseFormat.ZIP, scale = .25f, end = 41), saved.last())
        }
    }

    @Test fun failedReadsRetryAndBusyExportCanOnlyBeCancelledOnce() {
        var busy by mutableStateOf(false)
        var attempts = 0
        var cancels = 0
        panel {
            TimelapseDialog(
                "Sea", TimelapseStats(1), { _, show -> show(if (++attempts == 1) null else bitmap) },
                {}, {}, {}, {}, busy = busy, onCancel = { cancels++ },
            )
        }.use { ui ->
            ui.settleDialog()
            ui.text(label(Res.string.lapse_read_failed, 1))
            ui.activate(Res.string.lapse_retry)
            assertEquals(2, attempts)
            busy = true
            ui.settleDialog()
            ui.activate(Res.string.cancel)
            assertEquals(1, cancels)
            val cancel = generateSequence(ui.text(label(Res.string.cancel))) { it.parent }
            assertTrue(cancel.any { SemanticsProperties.Disabled in it.config })
        }
    }

    @Test fun emptyRecordingsAndHostErrorsStayDismissible() {
        var dismissed = false
        var error by mutableStateOf<String?>(null)
        panel {
            TimelapseDialog(
                "Sea", TimelapseStats(), { _, _ -> fail("Empty recording must not be read") },
                {}, {}, {}, { dismissed = true }, error = error,
            )
        }.use { ui ->
            ui.settleDialog()
            ui.text(label(Res.string.lapse_empty))
            error = "Storage unavailable"
            ui.settleDialog()
            ui.text("Storage unavailable")
            ui.activate(Res.string.close)
            assertTrue(dismissed)
        }
    }
}
