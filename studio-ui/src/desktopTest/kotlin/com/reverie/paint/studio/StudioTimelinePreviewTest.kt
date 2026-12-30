// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AnimationPlaybackMode.*
import com.reverie.paint.model.CameraKey
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class StudioTimelinePreviewTest {
    private val timeline = RasterTimeline(
        fps = 120, first = 7, last = 9, current = 8,
        tracks = listOf(RasterTrack(0, listOf(RasterKeyframe(6, "a.png"), RasterKeyframe(9, "b.png")))),
    )
    private val state = StudioState().apply {
        shortcuts = StudioShortcuts.decode("anim_first\tF2\nanim_last\tF3\nanim_play_pause\tF4\nanim_loop\tF5")
        flipbook.display = FrameDisplay(pin = true)
        flipbook.mode = ONCE
        flipbook.setSpeed(17)
    }
    private val original = state.document

    private fun verifyDrawing() {
        assertSame(original, state.document)
        assertEquals(FrameDisplay(pin = true), state.flipbook.display)
        assertEquals(ONCE, state.flipbook.mode)
        assertEquals(17, state.flipbook.fps)
    }

    @Test fun rejectsMissingExposuresButReusesTheBitmapOfAHold() {
        val a = ImageBitmap(3, 2)
        val b = ImageBitmap(3, 2)
        assertFailsWith<IllegalArgumentException> { TimelinePreview(timeline, listOf(a, b)) }
        assertFailsWith<IllegalArgumentException> {
            TimelinePreview(timeline.copy(first = 0, last = Int.MAX_VALUE), emptyList())
        }
        val preview = TimelinePreview(timeline, listOf(a, a, b))
        assertSame(preview.frames[0], preview.frames[1])
        assertSame(b, preview.frames[2])
    }

    @Test fun keyboardUsesPreviewOptionsAndNeverSeeksTheActiveDrawing() {
        val playback = TimelinePlayback(timeline)
        val cursor = playback.cursor
        val keys = PlaybackKeys(state, cursor, playback.options)
        fun press(key: Key) {
            assertTrue(keys.handle(KeyEvent(key, KeyEventType.KeyDown)))
            assertTrue(keys.handle(KeyEvent(key, KeyEventType.KeyUp)))
        }
        press(Key.F3)
        press(Key.F4)
        assertTrue(cursor.playing)
        assertEquals(2, cursor.position)
        press(Key.F5)
        assertEquals(PING_PONG, playback.options.mode)
        press(Key.Comma)
        assertFalse(cursor.playing)
        assertEquals(1, cursor.position)
        press(Key.F2)
        assertEquals(0, cursor.position)
        assertFalse(keys.handle(KeyEvent(Key.Z, KeyEventType.KeyDown, isCtrlPressed = true)))
        verifyDrawing()
    }

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    private fun Panel.activate(id: StringResource) {
        val button = generateSequence(text(label(id))) { it.parent }.first { SemanticsActions.OnClick in it.config }
        assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true)
        settleDialog()
    }

    private fun Panel.adjust(range: ClosedFloatingPointRange<Float>, value: Float) {
        val slider = control { it.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.range == range }
        assertTrue(slider.config[SemanticsActions.SetProgress].action?.invoke(value) == true)
        settleDialog()
    }

    @Test fun exportAndDismissStayVisibleWhenTheWindowIsShort() {
        val frame = ImageBitmap(3, 2)
        val preview = TimelinePreview(timeline.copy(ignoredAnnotations = true), List(3) { frame })
        var saved = false
        Panel(760, 480) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                TimelinePreviewDialog(state, preview, onDismiss = {}) { _, _ -> saved = true }
            }
        }.use { panel ->
            panel.settleDialog()
            for (id in listOf(Res.string.confirm, Res.string.flipbook_export)) {
                val bounds = panel.text(label(id)).boundsInRoot
                assertTrue(bounds.height > 10f && bounds.top > 0 && bounds.bottom < 480, bounds.toString())
            }
            panel.activate(Res.string.flipbook_export)
            assertTrue(saved)
        }
    }

    @Test fun dialogSeeksAbsoluteFramesAndExportsLocalSpeedAndMode() {
        val a = ImageBitmap(3, 2)
        val preview = TimelinePreview(timeline, listOf(a, a, ImageBitmap(3, 2)))
        var saved: Pair<AnimationPlaybackMode, Int>? = null
        var dismissed = false
        var settled = 0
        Panel(840, 750) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                TimelinePreviewDialog(
                    state, preview, onDismiss = { dismissed = true }, onFrameSettled = { settled++ },
                ) { mode, fps -> saved = mode to fps }
            }
        }.use { panel ->
            panel.settleDialog()
            panel.text(label(Res.string.timeline_preview_position, 9L, 8L, 10L))
            panel.text(label(Res.string.timeline_preview_info, 1))
            panel.text(label(Res.string.flipbook_fps, 120))
            val opening = settled
            panel.adjust(0f..2f, 2f)
            panel.text(label(Res.string.timeline_preview_position, 10L, 8L, 10L))
            assertTrue(settled > opening)
            panel.adjust(1f..240f, 48f)
            panel.text(label(Res.string.flipbook_fps, 48))
            panel.activate(Res.string.flipbook_pingpong)
            panel.activate(Res.string.flipbook_export)
            assertEquals(PING_PONG to 48, saved)
            panel.activate(Res.string.confirm)
            assertTrue(dismissed)
            verifyDrawing()
        }
    }

    @Test fun previewSliderSeeksAcrossCyclesWithoutDuplicatingTheSourceImages() {
        val source = timeline.copy(cycles = listOf(AnimationCycle(7, 8, 2)))
        val a = ImageBitmap(3, 2)
        val b = ImageBitmap(3, 2)
        val preview = TimelinePreview(source, listOf(a, a, b))
        assertFailsWith<IllegalArgumentException> { TimelinePreview(source, listOf(a, a, a, a, b)) }
        Panel(840, 750) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                TimelinePreviewDialog(state, preview, onDismiss = {}) { _, _ -> fail("Unexpected export") }
            }
        }.use { panel ->
            panel.settleDialog()
            panel.text(label(Res.string.timeline_cycle_position, 2, 5, "0.042"))
            panel.adjust(0f..4f, 2f)
            panel.text(label(Res.string.timeline_preview_position, 8L, 8L, 10L))
            panel.text(label(Res.string.timeline_cycle_position, 3, 5, "0.042"))
            panel.adjust(1f..240f, 50f)
            panel.adjust(0f..4f, 4f)
            panel.text(label(Res.string.timeline_preview_position, 10L, 8L, 10L))
            panel.text(label(Res.string.timeline_cycle_position, 5, 5, "0.1"))
            verifyDrawing()
        }
    }

    @Test fun navigationShortcutsSeekExpandedOccurrencesInsideThePreview() {
        val source = timeline.copy(cycles = listOf(AnimationCycle(7, 8, 2)))
        val playback = TimelinePlayback(source)
        val keys = PlaybackKeys(state, playback.cursor, playback.options)
        fun press(key: Key) {
            assertTrue(keys.handle(KeyEvent(key, KeyEventType.KeyDown)))
            assertTrue(keys.handle(KeyEvent(key, KeyEventType.KeyUp)))
        }
        press(Key.F3)
        assertEquals(4, playback.cursor.position)
        assertEquals(9, playback.time)
        press(Key.Comma)
        assertEquals(8, playback.time)
        press(Key.Comma)
        assertEquals(7, playback.time)
        assertEquals(2, playback.cursor.position)
        press(Key.F2)
        assertEquals(0, playback.cursor.position)
        verifyDrawing()
    }

    @Test fun cameraUsesOriginalDocumentPixelsOnRepeatedHoldsWithoutRewritingTheProxy() {
        val proxy = ImageBitmap(20, 10)
        val canvas = Canvas(proxy)
        canvas.drawRect(0f, 0f, 10f, 10f, Paint().apply { color = Color.Red })
        canvas.drawRect(10f, 0f, 20f, 10f, Paint().apply { color = Color.Blue })
        val source = timeline.copy(
            current = 7, cycles = listOf(AnimationCycle(7, 8, 2)),
            camera = listOf(CameraKey(7), CameraKey(9, tx = 100f)),
        )
        val held = List(3) { proxy }
        val preview = TimelinePreview(source, held, sourceWidth = 200, sourceHeight = 100)
        val playback = TimelinePlayback(source)
        Panel(240, 100) {
            Box(Modifier.fillMaxSize().background(Color.Green)) { TimelinePreviewFrame(preview, playback.time) }
        }.use { panel ->
            for ((index, time) in listOf(7, 8, 7, 8, 9).withIndex()) {
                playback.cursor.jump(index)
                panel.settleDialog()
                val image = panel.pixels()
                assertEquals(time, playback.time)
                assertEquals(Color.Green, image[10, 50], "The camera must clip to the document rectangle")
                assertEquals(if (time == 9) Color.Blue else Color.Red, image[45, 50])
                assertEquals(if (time == 7) Color.Red else Color.Blue, image[95, 50])
                if (time != 7) {
                    val checker = image[180, 50]
                    assertEquals(checker.red, checker.blue, .005f)
                }
            }
        }
        assertEquals(Color.Red, proxy.toPixelMap()[7, 5])
        assertTrue(preview.frames.all { it === proxy })
        val disabled = TimelinePreview(source, held, 200, 100, cameraEnabled = false)
        Panel(200, 100) { TimelinePreviewFrame(disabled, 9) }.use { panel ->
            assertEquals(Color.Red, panel.pixels()[75, 50])
        }
        assertFailsWith<IllegalArgumentException> { TimelinePreview(source, held, 0, 100) }
        assertFailsWith<IllegalArgumentException> { TimelinePreview(source, held, 200, -1) }
    }

    @Test fun cameraRotatesAndScalesAboutTheCenterBeforeApplyingPan() {
        val proxy = ImageBitmap(50, 40)
        val canvas = Canvas(proxy)
        canvas.drawRect(0f, 0f, 50f, 40f, Paint().apply { color = Color.Blue })
        canvas.drawRect(28f, 13f, 32f, 17f, Paint().apply { color = Color.Red })
        val source = timeline.copy(camera = listOf(CameraKey(7, tx = 5f, ty = 10f, scale = 2f, rotDeg = 90f)))
        val preview = TimelinePreview(source, List(3) { proxy }, 100, 80)
        Panel(100, 80) { TimelinePreviewFrame(preview, 8) }.use { panel ->
            val image = panel.pixels()
            // The source patch is centered at (60, 30) in the document, (10, -10) from the center.
            assertEquals(Color.Red, image[65, 50])
            assertEquals(Color.Red, image[69, 54])
            assertEquals(Color.Blue, image[60, 30])
            assertEquals(Color.Blue, image[90, 50])
        }
    }

    @Test fun playbackShowsTheCapturedCameraSettingInsteadOfReadingTheCurrentDocument() {
        val source = timeline.copy(camera = listOf(CameraKey(7, scale = 1.2f)))
        val proxy = ImageBitmap(10, 10)
        for (enabled in listOf(true, false)) {
            state.animation.cameraEnabled = !enabled
            val preview = TimelinePreview(source, List(3) { proxy }, cameraEnabled = enabled)
            Panel(760, 480) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    TimelinePreviewDialog(state, preview, onDismiss = {}) { _, _ -> fail() }
                }
            }.use { panel ->
                panel.settleDialog()
                panel.text(label(if (enabled) Res.string.timeline_camera_on else Res.string.timeline_camera_off))
                assertEquals(!enabled, state.animation.cameraEnabled)
                verifyDrawing()
            }
        }
    }
}
