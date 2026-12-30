// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.MAX_AUDIO_CLIPS
import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class StudioTimelineAudioSceneTest {
    private val data = AudioTrackFixture()
    private val state = data.state
    private val voice = data.voice
    private val effect = data.effect

    private fun editor(width: Int = 910, height: Int = 610) = Panel(width, height) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioTimeline(state, { fail("Unexpected command") }, { fail("Changed active layer") }, null) {}
        }
    }

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    private fun Panel.activate(id: StringResource, vararg args: Any) = activate(label(id, *args))

    private fun Panel.activate(value: String) {
        val node = control {
            it.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == value } == true ||
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
        }
        press(node)
    }

    private fun Panel.press(node: SemanticsNode) {
        val button = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
        assertFalse(SemanticsProperties.Disabled in button.config)
        assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true)
        settleDialog()
    }

    @Test fun importingRequiresAnAnimationAndAnAvailableTrackSlot() {
        state.animation.timeline = null
        editor(580, 346).use { panel ->
            val title = label(Res.string.anim_audio_menu)
            assertNull(panel.findControl {
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(title) == true
            })
            state.animation.timeline = data.timeline.copy(audio = emptyList())
            panel.settleDialog()
            panel.activate(title)
            panel.activate(Res.string.anim_audio_file_open)
            assertEquals(1, data.imports)
            val full = List(MAX_AUDIO_CLIPS) { RasterAudioClip(voice.copy(name = "$it.wav"), data.source) }
            state.animation.timeline = data.timeline.copy(audio = full)
            panel.settleDialog()
            panel.activate(title)
            panel.text(label(Res.string.anim_audio_limit))
            val choose = panel.text(label(Res.string.anim_audio_file_open))
            assertTrue(generateSequence(choose) { it.parent }.any { SemanticsProperties.Disabled in it.config })
            val bounds = panel.text(label(Res.string.close)).boundsInRoot
            assertTrue(bounds.height > 8f && bounds.bottom <= 346f, bounds.toString())
            panel.activate(Res.string.close)
            assertEquals(1, data.imports)
            assertTrue(data.edits.isEmpty())
        }
    }

    @Test fun clipFieldsRestoreMuteAndVolumeAreDraftsUntilExplicitCommit() {
        state.animation.unsupportedAudioNames = setOf(effect.name)
        editor().use { panel ->
            panel.activate(Res.string.anim_audio_menu)
            panel.text(label(Res.string.anim_audio_unavailable))
            panel.activate(voice.name)
            panel.activate(Res.string.anim_audio_playhead)
            panel.activate(Res.string.anim_audio_restore)
            panel.text(label(Res.string.anim_audio_range, 4, 10))
            val volume = panel.control { SemanticsActions.SetProgress in it }
            assertTrue(volume.config[SemanticsActions.SetProgress].action?.invoke(.3f) == true)
            panel.settleDialog()
            val toggle = label(Res.string.anim_audio_mute)
            panel.press(panel.control {
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(toggle) == true
            })
            assertTrue(data.edits.isEmpty())
            panel.activate(Res.string.confirm)
            val adjusted = voice.copy(
                startFrame = 3, durationFrames = 10, trimOffsetFrames = 0, muted = true, volume = .3f,
            )
            assertEquals(TimelineEdit.Audio(listOf(adjusted, effect)), data.edits.single())
            assertSame(data.timeline, state.animation.timeline)
        }
    }

    @Test fun cancelingARemovalRetainsDraftAndInvalidStartCannotBeApplied() {
        editor().use { panel ->
            panel.activate(voice.name)
            panel.type("0")
            val button = panel.text(label(Res.string.confirm))
            assertTrue(generateSequence(button) { it.parent }.any { SemanticsProperties.Disabled in it.config })
            panel.type("23")
            panel.activate(Res.string.anim_audio_remove_confirm)
            panel.text(label(Res.string.anim_audio_remove_message, voice.name))
            panel.activate(Res.string.cancel)
            panel.text(label(Res.string.anim_audio_range, 23, voice.durationFrames))
            panel.activate(Res.string.cancel)
            assertTrue(data.edits.isEmpty())
            panel.activate(voice.name)
            panel.activate(Res.string.anim_audio_remove_confirm)
            panel.activate(Res.string.anim_audio_remove_confirm)
            assertEquals(TimelineEdit.Audio(listOf(effect)), data.edits.single())
        }
    }

    @Test fun fileMenuCanFindAClipOrConfirmRemovalOfAllWithoutAVisibleTimelineDock() {
        Panel(850, 760) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                WorkspaceMenu(state, { fail("Unexpected command") }, "Canvas", ColorPainter(Color.Blue))
            }
        }.use { panel ->
            fun open() {
                assertNotNull(state.openWorkspaceMenu).invoke()
                panel.settleDialog()
                panel.activate(Res.string.file_menu)
                panel.activate(Res.string.anim_audio_menu)
                assertTrue(state.workspaceMenuOpen)
            }
            open()
            panel.activate(Res.string.anim_audio_locate, effect.name)
            assertEquals(TimelineEdit.Seek(effect.startFrame), data.edits.single())
            assertFalse(state.workspaceMenuOpen)
            open()
            panel.activate(Res.string.anim_audio_remove_all)
            panel.text(label(Res.string.anim_audio_clear_message, data.clips.size))
            panel.activate(Res.string.cancel)
            assertEquals(1, data.edits.size)
            panel.activate(Res.string.anim_audio_remove_all)
            panel.activate(Res.string.anim_audio_remove_confirm)
            assertEquals(TimelineEdit.Audio(emptyList()), data.edits.last())
            assertEquals(2, data.edits.size)
        }
    }

    @Test fun gridMuteAndTapSeekTargetOnlyTheChosenTrack() {
        state.animation.audioWaveforms = mapOf(voice.name to listOf(.3f, .8f, .4f, .5f))
        editor().use { panel ->
            panel.activate(label(Res.string.anim_audio_unmute) + " · " + effect.name)
            assertEquals(TimelineEdit.Audio(listOf(voice, effect.copy(muted = false))), data.edits.single())
            val bar = label(Res.string.anim_audio_bar_label, voice.name)
            val bounds = panel.control {
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(bar) == true
            }.boundsInRoot
            panel.click(bounds.left + 10f, bounds.center.y)
            assertEquals(TimelineEdit.Seek(0), data.edits.last())
            assertEquals(0, state.document.active)
        }
    }

    @Test fun waveformDragPreviewsLocallyAndCommitsOneEditOnRelease() {
        state.animation.audioWaveforms = mapOf(voice.name to List(24) { it / 24f })
        editor().use { panel ->
            val bar = label(Res.string.anim_audio_bar_label, voice.name)
            val bounds = panel.control {
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(bar) == true
            }.boundsInRoot
            val unit = bounds.width / (bounds.width / 46f).toInt()
            fun drag(frame: Float, delta: Int) {
                val start = Offset(bounds.left + frame * unit, bounds.center.y)
                val end = start + Offset(delta * unit, 0f)
                val before = data.edits.size
                panel.pointer(PointerEventType.Press, start)
                panel.pointer(PointerEventType.Move, end)
                assertEquals(before, data.edits.size)
                panel.pointer(PointerEventType.Release, end)
                assertEquals(before + 1, data.edits.size)
            }
            drag(4f, 2)
            drag(2.05f, 1)
            drag(7.95f, -2)
            val changes = data.edits.map { (it as TimelineEdit.Audio).clips.first() }
            assertEquals(voice.copy(startFrame = 4), changes[0])
            assertEquals(voice.copy(startFrame = 3, durationFrames = 5, trimOffsetFrames = 2), changes[1])
            assertEquals(voice.copy(durationFrames = 4), changes[2])
            assertSame(data.timeline, state.animation.timeline)
        }
    }
}
