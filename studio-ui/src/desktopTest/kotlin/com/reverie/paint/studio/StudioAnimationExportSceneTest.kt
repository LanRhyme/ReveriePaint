// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.document.RasterAudioSource
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AudioClip
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class StudioAnimationExportSceneTest {
    private val state = StudioState()
    private val frames = List(3) { ImageBitmap(8, 6) }
    private val track = RasterTrack(0, listOf(RasterKeyframe(0), RasterKeyframe(6)))
    private val voice = RasterAudioClip(AudioClip("test.wav", 1, 7), RasterAudioSource(byteArrayOf(1)))
    private val timeline = RasterTimeline(12, 3, 5, 4, listOf(track), audio = listOf(voice))
    private val preview = TimelinePreview(timeline, frames, 960, 540)
    private val requests = mutableListOf<AnimationExportRequest>()

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }
    private fun Panel.activate(id: StringResource) = activate(label(id))
    private fun Panel.activate(value: String) {
        val button = generateSequence(text(value)) { it.parent }.first { SemanticsActions.OnClick in it.config }
        assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true, value)
        settleDialog()
    }

    private fun Panel.adjust(range: ClosedFloatingPointRange<Float>, value: Float) {
        val slider = control { it.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.range == range }
        assertTrue(slider.config[SemanticsActions.SetProgress].action?.invoke(value) == true)
        settleDialog()
    }

    @Test fun shortWindowKeepsSaveAndCancelVisibleAndStopsSoundWhenConfiguring() {
        var playing = false
        val audio = object : TimelinePreviewAudio {
            override val missingSource = false
            override val deviceUnavailable = false
            override fun play(startIndex: Int, direction: Int, fps: Int, mode: AnimationPlaybackMode) {
                playing = true
            }
            override fun stop() { playing = false }
            override fun elapsedNanos() = 0L
        }
        Panel(336, 384) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                TimelinePreviewDialog(
                    state, preview, onDismiss = { fail("Dismissed preview") }, autoPlay = true, audio = audio,
                    onExportOptions = requests::add,
                )
            }
        }.use { panel ->
            panel.settleDialog()
            assertTrue(playing)
            panel.text(label(Res.string.anim_out_sound_hint))
            panel.activate(Res.string.flipbook_export)
            assertFalse(playing)
            for (id in listOf(Res.string.cancel, Res.string.lapse_save)) {
                val bounds = panel.text(label(id)).boundsInRoot
                assertTrue(bounds.width > 12 && bounds.height > 10 && bounds.bottom < 384, bounds.toString())
            }
            panel.activate("MP4")
            panel.text(label(Res.string.anim_out_mp4))
            panel.activate("WAV")
            panel.text(label(Res.string.anim_out_wav))
            panel.text(label(Res.string.anim_out_seconds, "0.25"))
            panel.activate("MOV")
            panel.text(label(Res.string.anim_out_mov))
            panel.activate(Res.string.lapse_save)
            assertEquals("mov", requests.single().format)
            assertNull(requests.single().options.range)
            assertFalse(playing)
            assertEquals(0, state.inputDialogCount)
        }
    }

    @Test fun timelineConfirmsOneBasedInputWithLocalPlaybackRateAndRequestedTransparency() {
        val original = state.document
        Panel(720, 890) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                TimelinePreviewDialog(
                    state, preview, onDismiss = {}, onExportOptions = requests::add,
                    onExport = { _, _ -> fail("Skipped the settings") },
                )
            }
        }.use { panel ->
            panel.settleDialog()
            panel.adjust(1f..240f, 19f)
            panel.activate(Res.string.flipbook_pingpong)
            panel.activate(Res.string.flipbook_export)
            panel.activate(label(Res.string.theme_value_percent, 50))
            panel.text(label(Res.string.export_dimensions_pixels_format, 480, 270))
            panel.activate(Res.string.export_anim_range_custom)
            panel.type("8")
            panel.text(label(Res.string.lapse_bad_range, MAX_TIMELINE_TIME + 1))
            assertTrue(requests.isEmpty())
            panel.type("5")
            panel.activate(Res.string.transparent)
            panel.activate(Res.string.export_anim_gif_dither)
            panel.activate(Res.string.lapse_save)
            val request = requests.single()
            assertEquals(19, request.fps)
            assertEquals(AnimationPlaybackMode.PING_PONG, request.mode)
            assertEquals(4..5, request.options.range)
            assertEquals(.5f, request.options.scale)
            assertTrue(request.options.transparentBg)
            assertTrue(request.options.gifDither)
            assertSame(original, state.document)
        }
    }

    @Test fun layerAnimationUsesDocumentSizeAndRetainsItsDraftWhenReturningToPreview() {
        val book = Flipbook(FrameSequence(listOf(0, 1, 2), -1), frames)
        state.document = StudioDocument(
            800, 600, List(3) { StudioLayer(it + 1L, "Ink $it", true, false, 255) }, 0, false, false, false,
        )
        state.flipbook.mode = AnimationPlaybackMode.ONCE
        state.flipbook.setSpeed(10)
        Panel(540, 760) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                FlipbookDialog(
                    state, book, reload = {}, dismiss = { fail("Closed preview") },
                    onExportOptions = requests::add,
                )
            }
        }.use { panel ->
            panel.settleDialog()
            panel.activate(Res.string.flipbook_export)
            panel.text(label(Res.string.export_dimensions_pixels_format, 800, 600))
            panel.activate("WebP")
            panel.activate(Res.string.anim_out_lossless)
            panel.adjust(0f..100f, 73f)
            panel.activate(Res.string.cancel)
            assertTrue(requests.isEmpty())
            assertEquals(0, state.inputDialogCount)
            panel.activate(Res.string.flipbook_export)
            panel.text(label(Res.string.anim_out_webp))
            panel.activate(Res.string.lapse_save)
            val request = requests.single()
            assertEquals("webp", request.format)
            assertEquals(10, request.fps)
            assertEquals(AnimationPlaybackMode.ONCE, request.mode)
            assertEquals(0..2, request.options.range)
            assertFalse(request.options.webpLossless)
            assertEquals(73, request.options.webpQuality)
        }
    }

    @Test fun colorDialogKeepsBrushColorIsolatedAndCanRestoreAutomaticBackground() {
        val original = state.color
        val draft = AnimationExportDraft(960, 540, 3, timeline, AnimationPlaybackMode.ONCE, 12)
        Panel(640, 860) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                AnimationExportDialog(state, draft, dismiss = { fail("Closed settings") }, export = requests::add)
            }
        }.use { panel ->
            panel.settleDialog()
            panel.activate(Res.string.export_anim_bg_default)
            panel.activate(Res.string.common_cancel)
            assertNull(draft.background)
            panel.activate(Res.string.export_anim_bg_default)
            panel.activate(Res.string.common_confirm)
            assertEquals(-1, draft.plan().request?.options?.backgroundColor)
            panel.activate(Res.string.export_anim_bg_reset)
            assertNull(draft.background)
            panel.activate(Res.string.lapse_save)
            assertNull(requests.single().options.backgroundColor)
            assertEquals(original, state.color)
        }
    }

    @Test fun oldPositionalHandlersStillExportWithoutOpeningSettings() {
        var saves = 0
        Panel(650, 760) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                val save = { _: AnimationPlaybackMode, _: Int -> saves += 1 }
                TimelinePreviewDialog(state, preview, {}, null, false, false, null, null, save)
            }
        }.use {
            it.settleDialog()
            it.activate(Res.string.flipbook_export)
            assertEquals(1, saves)
        }
        val book = Flipbook(FrameSequence(listOf(0, 1, 2), -1), frames)
        Panel(650, 760) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                FlipbookDialog(state, book, {}, { saves += 1 }, null, {})
            }
        }.use {
            it.settleDialog()
            it.activate(Res.string.flipbook_export)
            assertEquals(2, saves)
        }
    }
}
