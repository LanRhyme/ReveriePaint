// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.model.AnimationAudioClips.MAX_TIMELINE_FRAMES
import com.reverie.paint.model.AudioClip
import kotlin.test.*

/** A one-sample, silent 8 kHz WAV. Tests exercise metadata and never require an audio device. */
internal class AudioTrackFixture {
    val source = RasterAudioSource(
        byteArrayOf(
            82, 73, 70, 70, 38, 0, 0, 0, 87, 65, 86, 69, 102, 109, 116, 32, 16, 0, 0, 0, 1, 0, 1, 0,
            64, 31, 0, 0, -128, 62, 0, 0, 2, 0, 16, 0, 100, 97, 116, 97, 2, 0, 0, 0, 0, 0,
        ),
    )
    val voice = AudioClip("Voice.wav", 2, 6, 10, 1, volume = .6f)
    val effect = AudioClip("Door.wav", 5, 4, muted = true)
    val clips = listOf(voice, effect)
    val timeline = RasterTimeline(
        24, 0, 11, 3, listOf(RasterTrack(0, listOf(RasterKeyframe(0, "ink")), lastHold = 12)),
        audio = clips.map { RasterAudioClip(it, source) },
    )
    val edits = mutableListOf<TimelineEdit>()
    var imports = 0
    val state = StudioState().also {
        it.document = StudioDocument(60, 40, listOf(StudioLayer(86, "Ink", true, false, 255)), 0, false, false, false)
        it.animation.timeline = timeline
        it.animation.onEdit = { edit -> edits += edit }
        it.animation.onImportAudio = { imports++ }
    }

    fun tracks() = TimelineAudioTracks(TimelineTools(state.document, state.animation.timeline))
}

class StudioTimelineAudioTest {
    private val data = AudioTrackFixture()
    private val voice = data.voice
    private val effect = data.effect
    private val state = data.state
    private val tracks = data.tracks()

    @Test fun formPlacesTheTrimmedSourceIndependentlyAndRestoreKeepsOtherChoices() {
        val draft = AudioClipDraft(voice)
        assertEquals("3", draft.start)
        assertEquals("1", draft.left)
        assertEquals("3", draft.right)
        assertEquals(voice, draft.resolve(voice))
        val edit = draft.copy(start = "1", left = "8", right = "1", volume = .35f, muted = true)
        assertEquals(AudioClip(voice.name, 0, 1, 10, 8, true, .35f), edit.resolve(voice))
        assertEquals(AudioClip(voice.name, 0, 10, volume = .35f, muted = true), edit.restore().resolve(voice))
        val late = edit.copy(start = (MAX_TIMELINE_FRAMES + 1).toString())
        assertEquals(MAX_TIMELINE_FRAMES, late.resolve(voice)?.startFrame)
        assertNull(tracks.seek(MAX_TIMELINE_FRAMES))
        assertEquals(TimelineEdit.Seek(MAX_TIMELINE_TIME), tracks.seek(MAX_TIMELINE_TIME))
    }

    @Test fun invalidFormValuesNeverCreateSilentClampsOrEmptyClips() {
        val draft = AudioClipDraft(voice)
        for (invalid in listOf(
            draft.copy(start = ""), draft.copy(start = "0"), draft.copy(start = "999999999999"),
            draft.copy(start = (MAX_TIMELINE_FRAMES + 2).toString()), draft.copy(left = "7"),
            draft.copy(right = "9"), draft.copy(left = "-1"), draft.copy(right = ""),
            draft.copy(volume = -.2f), draft.copy(volume = 1.2f), draft.copy(volume = Float.NaN),
        )) assertNull(invalid.resolve(voice))
    }

    @Test fun edgeGesturesClampToSourceBoundsKeepOneFrameAndAnchorTheOppositeEdge() {
        assertEquals(voice.copy(startFrame = 0), AudioHandle.Move.drag(voice, Int.MIN_VALUE))
        assertEquals(voice.copy(startFrame = MAX_TIMELINE_FRAMES), AudioHandle.Move.drag(voice, Int.MAX_VALUE))
        assertEquals(
            voice.copy(startFrame = 3, durationFrames = 5, trimOffsetFrames = 2), AudioHandle.Left.drag(voice, 1),
        )
        assertEquals(
            voice.copy(startFrame = 1, durationFrames = 7, trimOffsetFrames = 0), AudioHandle.Left.drag(voice, -4),
        )
        assertEquals(1, AudioHandle.Left.drag(voice, 200).durationFrames)
        assertEquals(voice.copy(durationFrames = 9), AudioHandle.Right.drag(voice, 1000))
        assertEquals(voice.copy(durationFrames = 1), AudioHandle.Right.drag(voice, Int.MIN_VALUE))
        val last = voice.copy(startFrame = MAX_TIMELINE_FRAMES)
        assertEquals(last, AudioHandle.Left.drag(last, 1))
        assertEquals(voice, AudioHandle.Seek.drag(voice, 32))
    }

    @Test fun laneCoordinatesTrackTheViewportAndRetainACenterTargetOnOneFrameClips() {
        val lane = AudioLane(1, 6, 300f)
        assertEquals(1, lane.frame(-1f))
        assertEquals(6, lane.frame(330f))
        assertEquals(125f, lane.center(3))
        assertEquals(-2, lane.delta(-90f))
        assertEquals(AudioHandle.Seek, lane.handle(voice, 12f, 12f))
        assertEquals(AudioHandle.Left, lane.handle(voice, 50f, 12f))
        assertEquals(AudioHandle.Move, lane.handle(voice, 145f, 12f))
        assertEquals(AudioHandle.Move, lane.handle(voice, 299f, 12f))
        val short = voice.copy(durationFrames = 1)
        assertEquals(AudioHandle.Move, lane.handle(short, 75f, 44f))
        assertEquals(AudioHandle.Right, lane.handle(short, 98f, 44f))
        assertEquals(AudioHandle.Seek, AudioLane(8, 4, 200f).handle(voice, 0f, 12f))
        assertEquals(AudioHandle.Seek, AudioLane(0, 2, 100f).handle(voice, 100f, 12f))
        assertEquals(AudioHandle.Seek, lane.handle(voice.copy(startFrame = MAX_TIMELINE_FRAMES), 120f, 12f))
    }

    @Test fun waveformSamplesTheUntrimmedSourceAtTheVisibleOffsetOnly() {
        val lane = AudioLane(0, 10, 500f)
        val peaks = List(10) { it / 10f }
        assertEquals(0f, lane.amplitude(voice, lane.center(1), peaks))
        assertEquals(.1f, lane.amplitude(voice, lane.center(2), peaks))
        assertEquals(.6f, lane.amplitude(voice, lane.center(7), peaks))
        assertEquals(0f, lane.amplitude(voice, lane.center(8), peaks))
        assertEquals(.5f, AudioLane(6, 2, 100f).amplitude(voice, 25f, peaks))
        assertEquals(0f, lane.amplitude(voice, 125f, emptyList()))
        assertEquals(0f, lane.amplitude(voice, 125f, listOf(Float.NaN)))
        assertEquals(1f, lane.amplitude(voice, 125f, listOf(2f)))
    }

    @Test fun onlyAnActiveTimelineWithAvailableTrackSlotsCanStartAnImport() {
        assertTrue(tracks.chooseFile(state))
        state.busy = true
        assertFalse(tracks.chooseFile(state))
        state.busy = false
        state.animation.timeline = null
        assertFalse(data.tracks().chooseFile(state))
        assertFalse(tracks.chooseFile(state))
        val full = List(MAX_AUDIO_CLIPS) { RasterAudioClip(voice.copy(name = "$it.wav"), data.source) }
        state.animation.timeline = data.timeline.copy(audio = full)
        assertFalse(data.tracks().chooseFile(state))
        state.animation.timeline = data.timeline.copy(audio = emptyList())
        assertTrue(data.tracks().chooseFile(state))
        state.animation.onImportAudio = null
        assertFalse(data.tracks().chooseFile(state))
        assertEquals(2, data.imports)
        assertTrue(data.edits.isEmpty())
    }

    @Test fun aMetadataChangeRetainsOtherTrackOrderAndNeverMutatesTheSnapshot() {
        state.animation.unsupportedAudioNames = setOf(effect.name)
        val moved = AudioHandle.Move.drag(voice, 3)
        assertTrue(tracks.dispatch(state, tracks.update(voice, moved)))
        assertEquals(TimelineEdit.Audio(listOf(moved, effect)), data.edits.single())
        assertTrue(tracks.dispatch(state, tracks.mute(effect)))
        assertEquals(TimelineEdit.Audio(listOf(voice, effect.copy(muted = false))), data.edits.last())
        assertTrue(tracks.dispatch(state, tracks.remove(voice)))
        assertEquals(TimelineEdit.Audio(listOf(effect)), data.edits.last())
        assertTrue(tracks.dispatch(state, TimelineEdit.Audio(emptyList())))
        assertSame(data.timeline, state.animation.timeline)
        assertTrue(data.timeline.audio.all { it.source === data.source })
        assertEquals(data.clips, tracks.clips)
        assertEquals(setOf(effect.name), state.animation.unsupportedAudioNames)
    }

    @Test fun staleOrMalformedChangesCannotReplaceAudioOrChangeTheActiveDrawing() {
        assertNull(tracks.update(voice, voice))
        assertNull(tracks.update(voice, effect))
        for (invalid in listOf(
            data.clips, listOf(effect, voice), listOf(effect, effect),
            listOf(voice.copy(name = "Other.wav")), listOf(voice.copy(sourceDurationFrames = 20)),
            listOf(voice.copy(volume = Float.NaN)), listOf(voice.copy(trimOffsetFrames = 9)),
            data.clips + voice.copy(name = "Third.wav"),
        )) assertFalse(tracks.dispatch(state, TimelineEdit.Audio(invalid)))
        assertFalse(tracks.dispatch(state, TimelineEdit.Seek(3, 86)))
        assertFalse(tracks.dispatch(state, TimelineEdit.ClearStoryboard))
        assertFalse(tracks.dispatch(state, TimelineEdit.Seek(-1)))
        val old = tracks.mute(voice)
        state.animation.timeline = data.timeline.copy(current = 4)
        assertFalse(tracks.dispatch(state, old))
        val refreshed = data.tracks()
        state.document = state.document.copy(modified = true)
        assertFalse(refreshed.dispatch(state, old))
        assertTrue(data.edits.isEmpty())
    }

    @Test fun closingAProjectDropsWaveformAndDecoderStateEvenForReusedNames() {
        state.animation.audioWaveforms = mapOf(voice.name to listOf(.1f, .4f))
        state.animation.unsupportedAudioNames = setOf(effect.name)
        state.animation.timeline = null
        assertTrue(state.animation.audioWaveforms.isEmpty())
        assertTrue(state.animation.unsupportedAudioNames.isEmpty())
        assertNotNull(state.animation.onImportAudio)
    }
}
