// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AudioClip
import kotlin.test.*

/** Mono silent 8 kHz PCM fixture, shared by the model and archive tests. */
internal fun silentAudio(samples: Int = 64): ByteArray {
    val bytes = ByteArray(44 + samples * 2)
    fun word(offset: Int, value: Int, length: Int = 4) {
        repeat(length) { bytes[offset + it] = (value ushr (8 * it)).toByte() }
    }
    "RIFF".encodeToByteArray().copyInto(bytes)
    word(4, bytes.size - 8)
    "WAVEfmt ".encodeToByteArray().copyInto(bytes, 8)
    word(16, 16)
    word(20, 1, 2)
    word(22, 1, 2)
    word(24, 8_000)
    word(28, 16_000)
    word(32, 2, 2)
    word(34, 16, 2)
    "data".encodeToByteArray().copyInto(bytes, 36)
    word(40, bytes.size - 44)
    return bytes
}

class RasterAudioTest {
    private val source = RasterAudioSource(silentAudio())
    private val voice = AudioClip("dialogue.wav", 12, 20, 32, 10, muted = true, volume = .5f)

    @Test fun sourcesAreImmutableAndEqualByContentEvenAcrossArchiveReads() {
        val bytes = silentAudio()
        val first = RasterAudioSource(bytes)
        bytes.fill(0)
        first.copyBytes().fill(1)
        assertEquals(source, first)
        assertEquals(source.hashCode(), first.hashCode())
        assertEquals(silentAudio().size, first.size)
        assertContentEquals(silentAudio(), first.copyBytes())
        val left = RasterAudioSource(silentAudio() + byteArrayOf(0, 31))
        val right = RasterAudioSource(silentAudio() + byteArrayOf(1, 0))
        assertEquals(left.hashCode(), right.hashCode())
        assertNotEquals(left, right)
        val track = RasterAudioClip(voice, first)
        val moved = track.copy(clip = voice.copy(startFrame = 50))
        assertSame(first, moved.source)
    }

    @Test fun sharedClipEditsKeepTrimAndSourcePositionsAndLegacyFallback() {
        val old = AnimationAudioClips.decode("old.mp3\t7\t12")
        val clips = AnimationAudioClips.reconcile(old, listOf("old.mp3", "new.wav"), 20)
        assertEquals(listOf(AudioClip("old.mp3", 7, 12), AudioClip("new.wav", 0, 80)), clips)
        val trimmed = AnimationAudioClips.withTrimLeft(listOf(voice), voice.name, -99)
        assertEquals(voice.copy(startFrame = 2, durationFrames = 30, trimOffsetFrames = 0), trimmed.single())
        assertEquals(32, AnimationAudioClips.withTrimRight(trimmed, voice.name, 80).single().durationFrames)
        val encoded = AnimationAudioClips.encode(listOf(voice)).decodeToString()
        assertEquals(listOf(voice), AnimationAudioClips.decode(encoded))
        assertEquals("\n", AnimationAudioClips.encode(emptyList()).decodeToString())
    }

    @Test fun invalidIdentifiersAndCaseAliasesCannotOverwriteAnotherAsset() {
        val bad = listOf(
            "", ".", "..", "dir/voice.wav", "..\\voice.wav", "voice\n.wav", "a\tb.wav", " voice.wav", "voice.wav ",
            "voice.wav.", "CON.wav", "com3.wav", "a:b.wav", "NUL", "voice\u0000.wav", "voice\u202E.wav",
            "reverie.anim.bg", "Reverie.Anim.voices.wav", "reverie.anim.plugin.test.wav", "pattern.png",
            "image.exe", "name\uD800.wav", "声".repeat(59) + ".wav",
        )
        fun named(name: String) = RasterAudioClip(voice.copy(name = name), source)
        for (name in bad) assertFalse(listOf(named(name)).validAudio(), name)
        assertFalse(listOf(named("SOUND.wav"), named("sound.WAV")).validAudio())
        assertTrue(listOf(named("声".repeat(58) + ".wav"), named("audio_42.x-wav"), named("old.BIN")).validAudio())
    }

    @Test fun checksFrameLimitsTrimAndVolumeWithoutClampingImportedMetadata() {
        val max = AnimationAudioClips.MAX_TIMELINE_FRAMES
        for (bad in listOf(
            voice.copy(startFrame = -1), voice.copy(durationFrames = 0), voice.copy(startFrame = max + 1),
            voice.copy(sourceDurationFrames = Int.MAX_VALUE), voice.copy(sourceDurationFrames = 19),
            voice.copy(trimOffsetFrames = -1), voice.copy(trimOffsetFrames = 13), voice.copy(volume = Float.NaN),
            voice.copy(volume = Float.POSITIVE_INFINITY), voice.copy(volume = 1.1f), voice.copy(volume = -0.1f),
        )) assertFalse(listOf(RasterAudioClip(bad, source)).validAudio(), bad.toString())
        assertTrue(listOf(RasterAudioClip(voice.copy(startFrame = max), source)).validAudio())
        val tracks = List(MAX_AUDIO_CLIPS + 1) { RasterAudioClip(voice.copy(name = "$it.wav"), source) }
        assertTrue(tracks.dropLast(1).validAudio())
        assertFalse(tracks.validAudio())
    }

    @Test fun mimeSuffixesNeedAnIdentifiableMatchingContainer() {
        fun accepts(name: String, bytes: ByteArray) =
            listOf(RasterAudioClip(voice.copy(name = name), RasterAudioSource(bytes))).validAudio()
        val mpeg = byteArrayOf(-1, -5, -112, 0, 0, 0, 0)
        val id3 = byteArrayOf(73, 68, 51, 4, 0, 0, 0, 0, 0, 0)
        val ogg = ByteArray(28).apply {
            "OggS".encodeToByteArray().copyInto(this)
            this[26] = 1
        } + "OpusHead".encodeToByteArray()
        assertTrue(accepts("audio_1.mpeg", id3 + mpeg))
        assertTrue(accepts("audio_2.mp3", mpeg))
        assertTrue(accepts("audio_3.bin", ogg))
        assertTrue(accepts("audio_4.opus", ogg))
        assertTrue(accepts("audio_5.aac", byteArrayOf(-1, -15, 80, 0, 0, 0, 0)))
        assertTrue(accepts("track.flac", "fLaC".encodeToByteArray() + ByteArray(40)))
        assertTrue(accepts("track.m4a", ByteArray(4) + "ftypM4A abcd".encodeToByteArray()))
        assertFalse(accepts("bad.mp3", id3))
        assertFalse(accepts("bad.mp3", id3.apply { this[6] = -1 } + mpeg))
        assertFalse(accepts("fake.wav", mpeg))
        assertFalse(accepts("fake.bin", "not audio".encodeToByteArray()))
        assertFalse(accepts("fake.m4a", ByteArray(4) + "ftypavifabcd".encodeToByteArray()))
    }
}
