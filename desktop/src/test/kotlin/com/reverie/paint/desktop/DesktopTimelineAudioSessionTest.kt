// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.*
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AudioClip
import com.reverie.paint.studio.*
import java.awt.EventQueue
import java.awt.datatransfer.Clipboard
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.LineUnavailableException
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopTimelineAudioSessionTest {
    private val root = createTempDirectory("clip-session-").toFile()
    private val state = StudioState()
    private fun event(action: () -> Unit) = EventQueue.invokeAndWait(action)

    private fun await(check: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            var ready = false
            event { ready = check() }
            if (ready) return
            Thread.sleep(5)
        }
        fail("Timed out waiting for preview state")
    }

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    @Test fun theSessionPublishesWaveformsOnlyForCommittedImportsAndRestoresThemOnOpen() {
        val wave = root.resolve("Pulse.wav").apply { writeBytes(cueWave()) }
        val original = FileVersion.observe(wave)
        val work = root.resolve("work.revp")
        lateinit var session: DesktopSession
        event {
            session = DesktopSession(
                state, "Paint", "Paper", "Copy", DesktopClipboard { Clipboard("test") },
                RecoveryStore(root.resolve("recovery")),
            )
        }
        fun edit(action: DesktopSession.() -> Unit) {
            event { session.action() }
            state.awaitDocumentIo()
            assertNull(session.error)
        }
        try {
            edit { create(32, 32, transparent = true) }
            val id = assertNotNull(state.document.current).id
            edit { editTimeline(TimelineEdit.Key(id, TimelineAction.Enable, 0)) }
            edit { importTimelineAudio(original) }
            await { state.animation.audioWaveforms["Pulse.wav"]?.any { it > 0 } == true }
            val asset = assertNotNull(state.animation.timeline).audio.single()
            val decoded = assertNotNull(session.timelineAudio.snapshot()[asset.source])
            val update = asset.clip.copy(startFrame = 3, trimOffsetFrames = 1, durationFrames = 5, volume = .4f)
            val edits = mutableListOf(update)
            edit {
                editTimeline(TimelineEdit.Audio(edits))
                edits.clear()
            }
            assertEquals(update, assertNotNull(state.animation.timeline).audio.single().clip)
            assertSame(decoded, session.timelineAudio.snapshot()[asset.source])
            edit { save(work) }
            assertFalse(state.document.modified)
            wave.writeText("replaced")
            event { session.importTimelineAudio(original) }
            state.awaitDocumentIo()
            assertNotNull(session.error)
            assertFalse(state.document.modified)
            event { session.error = null }
            edit { editTimeline(TimelineEdit.Audio(emptyList())) }
            assertTrue(state.animation.audioWaveforms.isEmpty())
            assertTrue(session.timelineAudio.snapshot().isEmpty())
            edit { open(work) }
            assertEquals(update, assertNotNull(state.animation.timeline).audio.single().clip)
            await { "Pulse.wav" in state.animation.audioWaveforms }
            edit { returnHome() }
            assertTrue(session.timelineAudio.snapshot().isEmpty())
            assertTrue(state.animation.audioWaveforms.isEmpty())
        } finally {
            event { session.close() }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        }
    }

    private fun timeline(name: String, level: Short) = RasterTimeline(
        12, 0, 11, 0, listOf(RasterTrack(0, listOf(RasterKeyframe(0)), lastHold = 12)),
        audio = listOf(RasterAudioClip(AudioClip(name, 0, 12), RasterAudioSource(cueWave(level)))),
    )

    @Test fun switchingDocumentsDuringDecodeRejectsLateWaveformsAndDoesNotDecodeOnVolumeEdits() {
        val source = timeline("Old.wav", 1000)
        val next = timeline("New.wav", 2000)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val audio = DesktopTimelineAudio(state) { bytes, limit, check ->
            if (calls.incrementAndGet() == 1) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            decodeTimelineAudio(bytes, limit, check)
        }
        try {
            event { audio.update(source.audio) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            event { audio.update(next.audio) }
            release.countDown()
            await { "New.wav" in state.animation.audioWaveforms }
            val updated = next.audio.map { it.copy(clip = it.clip.copy(volume = .75f)) }
            event { audio.update(updated) }
            assertEquals(setOf("New.wav"), state.animation.audioWaveforms.keys)
            assertEquals(setOf(next.audio.single().source), audio.snapshot().keys)
            assertEquals(2, calls.get())
        } finally {
            release.countDown()
            event { audio.close() }
        }
    }

    @Test fun unavailableOutputAndSilentSourcesFallBackToTheDisplayClock() {
        val data = timeline("Voice.wav", 15000)
        val player = DesktopAudioPlayer(newLine = { throw LineUnavailableException() })
        val audio = DesktopTimelineAudio(state, player)
        val muted = data.copy(audio = data.audio.map { it.copy(clip = it.clip.copy(muted = true)) })
        assertNull(audio.preview(muted))
        val sound = assertNotNull(audio.preview(data))
        try {
            event { sound.play(2, 1, 12, AnimationPlaybackMode.ONCE) }
            await { sound.deviceUnavailable }
            assertFalse(sound.missingSource)
            assertNull(sound.elapsedNanos())
            assertTrue(audio.snapshot().isEmpty())
            event { sound.stop() }
            assertNull(sound.elapsedNanos())
        } finally {
            event { audio.close() }
        }
    }

    @Test fun unreadableEmbeddedSourceStaysAttachedAndDoesNotOpenAnAudioDevice() {
        val data = timeline("Voice.wav", 15000)
        val player = DesktopAudioPlayer(newLine = { error("An undecodable source cannot play") })
        val audio = DesktopTimelineAudio(state, player) { _, _, _ -> throw FileFailure(FileError.FEATURES, null) }
        try {
            event { audio.update(data.audio) }
            await { "Voice.wav" in state.animation.unsupportedAudioNames }
            val sound = assertNotNull(audio.preview(data))
            event { sound.play(0, 1, 12, AnimationPlaybackMode.LOOP) }
            await { sound.missingSource && sound.elapsedNanos() == null }
            assertFalse(sound.deviceUnavailable)
            assertTrue(audio.snapshot().isEmpty())
            assertContentEquals(cueWave(15000), data.audio.single().source.copyBytes())
            event { sound.stop() }
        } finally {
            event { audio.close() }
        }
    }
}
