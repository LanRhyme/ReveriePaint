// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.RasterAudioSource
import org.jcodec.common.AudioFormat
import org.jcodec.common.Codec
import org.jcodec.common.io.ByteBufferSeekableByteChannel
import org.jcodec.common.model.Packet
import org.jcodec.containers.mp4.Brand
import org.jcodec.containers.mp4.boxes.Edit
import org.jcodec.containers.mp4.muxer.MP4Muxer
import java.nio.ByteBuffer
import kotlin.test.*

class DesktopTimelineAacTest {
    /** One AAC-LC stereo silence block at 44.1 kHz. Seven ADTS header bytes and six bytes of zero-band data. */
    private val silence = "fff1508001bffc211004608c1c".hexToByteArray()

    private fun decode(bytes: ByteArray, budget: Int = MAX_DECODED_AUDIO_BYTES) =
        decodeTimelineAudio(RasterAudioSource(bytes), budget)

    private fun reject(data: ByteArray, error: FileError, limit: Int = MAX_DECODED_AUDIO_BYTES) {
        val source = RasterAudioSource(data)
        assertEquals(error, assertFailsWith<FileFailure> { decodeTimelineAudio(source, limit) }.issue)
        assertContentEquals(data, source.copyBytes())
    }

    /** Build the movie in memory. No encoder, external media or audio device is required. */
    private fun m4a(vararg edits: Edit): ByteArray {
        val channel = ByteBufferSeekableByteChannel.writeToByteBuffer(ByteBuffer.allocate(16 * 1024))
        val muxer = MP4Muxer.createMP4Muxer(channel, Brand.MP4)
        val track = muxer.addCompressedAudioTrack(Codec.AAC, AudioFormat.STEREO_S16_LE(44100))
        repeat(3) { index ->
            track.addFrame(Packet.createPacket(
                ByteBuffer.wrap(silence.copyOf()), index * 1024L, 44100, 1024, index.toLong(),
                Packet.FrameType.KEY, null,
            ))
        }
        if (edits.isNotEmpty()) track.setEdits(edits.toList())
        muxer.finish()
        val data = channel.contents
        return ByteArray(data.remaining()).also { data.get(it) }
    }

    @Test fun rawAdtsIncludesAllCodedSamplesAndPreservesBothInputAndDuration() {
        val id3 = byteArrayOf(73, 68, 51, 4, 0, 0, 0, 0, 0, 0)
        val stream = id3 + silence + silence
        val sound = decode(stream)
        assertEquals(2048, sound.frames)
        assertEquals(2, sound.durationFrames(30))
        assertTrue(sound.samples.all { it.toInt() == 0 })
        assertTrue(sound.waveform.all { it == 0f })
        reject(stream, FileError.LIMIT, sound.sizeBytes - 1)
    }

    @Test fun rejectsIncompleteAdtsAndMidstreamConfigurationChanges() {
        reject(silence + silence.copyOf(silence.size - 1), FileError.DAMAGED)
        reject(silence + silence.copyOf().apply { this[2] = 0x4c }, FileError.FEATURES) // Second packet at 48 kHz
        reject(silence.copyOf().apply { this[6] = -3 }, FileError.FEATURES) // Multiple raw data blocks
    }

    @Test fun aBadPacketAfterTheFirstPcmBlockCannotReturnTheEarlierSound() {
        val data = ByteArray(12 * silence.size) { silence[it % silence.size] }
        data[data.size - silence.size + 7] = -1 // AAC END before the first audio element
        reject(data, FileError.DAMAGED)
    }

    @Test fun aSingleRateOneEditTrimsPrimingAndTrailingPaddingBeforeApplyingTheBudget() {
        val sound = decode(m4a(Edit(1500, 1024, 1f)), 1500 * 4)
        assertEquals(1500, sound.frames)
        assertEquals(2, sound.durationFrames(30))
        assertTrue(sound.waveform.all { it == 0f })
        assertEquals(3072, decode(m4a()).frames)
    }

    @Test fun malformedAtomsImpossibleDurationsAndComplexEditsNeverReturnPartialSound() {
        reject(m4a().apply { this[0] = 127 }, FileError.DAMAGED)
        val external = m4a()
        val sampleEntry = external.toString(Charsets.ISO_8859_1).indexOf("mp4a")
        assertTrue(sampleEntry > 0)
        external[sampleEntry + 11] = 2 // Data reference outside the single self-contained stream.
        reject(external, FileError.FEATURES)
        reject(m4a(Edit(3000, 1024, 1f)), FileError.DAMAGED)
        reject(m4a(Edit(512, 0, 1f), Edit(512, 1024, 1f)), FileError.FEATURES)
    }
}
