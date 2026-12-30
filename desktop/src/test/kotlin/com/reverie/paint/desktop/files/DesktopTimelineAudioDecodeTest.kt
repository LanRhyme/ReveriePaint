// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.RasterAudioSource
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.*

class DesktopTimelineAudioDecodeTest {
    private fun little(bytes: Int) = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN)

    private fun shorts(vararg samples: Int): ByteArray = little(samples.size * 2).apply {
        for (sample in samples) putShort(sample.toShort())
    }.array()

    /** Include an odd-sized ancillary chunk with its RIFF pad byte. The final data pad is optional. */
    private fun wave(
        samples: ByteArray, rate: Int = 44100, channels: Int = 1, bits: Int = 16, encoding: Int = 1,
        extended: Boolean = false, pad: Boolean = true,
    ): ByteArray {
        val block = channels * (bits / 8)
        val format = if (extended) 40 else 16
        val size = 38 + format + samples.size + if (pad) samples.size % 2 else 0
        return little(size).apply {
            put("RIFF".encodeToByteArray()).putInt(size - 8).put("WAVE".encodeToByteArray())
            put("JUNK".encodeToByteArray()).putInt(1).put(9).put(0)
            put("fmt ".encodeToByteArray()).putInt(format)
            putShort(if (extended) -2 else encoding.toShort()).putShort(channels.toShort())
            putInt(rate).putInt(rate * block).putShort(block.toShort()).putShort(bits.toShort())
            if (extended) {
                putShort(22).putShort(bits.toShort()).putInt(if (channels == 1) 4 else 3)
                putInt(encoding).putInt(0x00100000).putInt(0xaa000080.toInt()).putInt(0x719b3800)
            }
            put("data".encodeToByteArray()).putInt(samples.size).put(samples)
        }.array()
    }

    private fun decode(data: ByteArray, budget: Int = MAX_DECODED_AUDIO_BYTES) =
        decodeTimelineAudio(RasterAudioSource(data), budget)

    private fun rejected(error: FileError, data: ByteArray, budget: Int = MAX_DECODED_AUDIO_BYTES) {
        val source = RasterAudioSource(data)
        assertEquals(error, assertFailsWith<FileFailure> { decodeTimelineAudio(source, budget) }.issue)
        assertContentEquals(data, source.copyBytes())
    }

    @Test fun signedStereoAndNormalizedPeakBucketsPreserveBothChannelsAndTheNegativeLimit() {
        val source = IntArray(400).apply {
            this[0] = -32768
            this[201] = 16384
        }
        val decoded = decode(wave(shorts(*source), channels = 2))
        assertContentEquals(ShortArray(400) { source[it].toShort() }, decoded.samples)
        assertEquals(200, decoded.frames)
        assertEquals(800, decoded.sizeBytes)
        assertEquals(200, decoded.waveform.size)
        assertEquals(1f, decoded.waveform[0])
        assertEquals(0.5f, decoded.waveform[100])
        assertEquals(2, decoded.waveform.count { it > 0f })
    }

    @Test fun monoAndWideContainersUseSignedHighBitsAndFloatingPointSaturates() {
        for (pad in listOf(false, true)) {
            val u8 = decode(wave(byteArrayOf(0, -128, -1), bits = 8, pad = pad))
            assertContentEquals(shortArrayOf(-32768, -32768, 0, 0, 32512, 32512), u8.samples)
        }
        val pcm24 = decode(wave(byteArrayOf(7, 0, -128, 12, -1, 127), bits = 24, extended = true))
        assertContentEquals(shortArrayOf(-32768, -32768, 32767, 32767), pcm24.samples)
        val pcm32 = decode(wave(little(4).putInt(-65536).array(), bits = 32))
        assertContentEquals(shortArrayOf(-1, -1), pcm32.samples)
        val f32 = little(8).putFloat(0.5f).putFloat(-4f).array()
        val stereo = decode(wave(f32, channels = 2, bits = 32, encoding = 3, extended = true))
        assertContentEquals(shortArrayOf(16384, -32768), stereo.samples)
        val f64 = decode(wave(little(8).putDouble(1.0).array(), bits = 64, encoding = 3))
        assertContentEquals(shortArrayOf(32767, 32767), f64.samples)
    }

    @Test fun resamplingRetainsTheFinalPartialIntervalAndDoesNotAddAnAnimationFrame() {
        val slow = decode(wave(shorts(0, 2000, -2000), 22050))
        assertEquals(listOf(0, 1000, 2000, 0, -2000, -2000), slow.samples.toList().chunked(2).map { it[0].toInt() })
        val fast = decode(wave(shorts(1000, 3000, -1000, -3000, 2), 88200))
        assertContentEquals(shortArrayOf(2000, 2000, -2000, -2000, 2, 2), fast.samples)
        val exact = decode(wave(ByteArray(4000), 48000))
        assertEquals(1838, exact.frames)
        assertEquals(1, exact.durationFrames(24))
        assertEquals(10, exact.durationFrames(240))
        assertTrue(exact.waveform.all { it == 0f })
    }

    @Test fun rejectIncompleteOrAmbiguousFormatsWithoutDiscardingTheOriginalAsset() {
        rejected(FileError.DAMAGED, wave(byteArrayOf()))
        rejected(FileError.DAMAGED, wave(byteArrayOf(0)))
        rejected(FileError.DAMAGED, wave(shorts(0)).dropLast(1).toByteArray())
        val invalid = wave(shorts(0))
        ByteBuffer.wrap(invalid).order(ByteOrder.LITTLE_ENDIAN).putInt(16, -1)
        rejected(FileError.DAMAGED, invalid)
        rejected(FileError.DAMAGED, wave(little(4).putFloat(Float.NaN).array(), bits = 32, encoding = 3))
        rejected(FileError.FEATURES, wave(shorts(0), encoding = 7))
        rejected(FileError.FEATURES, wave(shorts(0, 0, 0), channels = 3))
        rejected(FileError.FEATURES, wave(shorts(0), rate = 384000))
        rejected(FileError.FEATURES, "fLaC".encodeToByteArray() + ByteArray(38))
    }

    @Test fun checksTheRemainingBudgetAndSingleTrackLimitBeforeExpandingPcm() {
        val two = wave(shorts(0, 1))
        rejected(FileError.LIMIT, two, 7)
        assertEquals(8, decode(two, 8).sizeBytes)
        rejected(FileError.LIMIT, wave(ByteArray(1_530_000), 4000, bits = 8))
        val source = RasterAudioSource(wave(ByteArray(40_000)))
        var calls = 0
        val stopped = assertFailsWith<FileFailure> {
            decodeTimelineAudio(source) { if (++calls == 4) throw TimelineCancelled() }
        }
        assertIs<TimelineCancelled>(stopped.cause)
        assertEquals(20_000, decodeTimelineAudio(source).frames)
    }

    private fun aiff(samples: ByteArray, compression: String? = null): ByteArray {
        val size = 54 + samples.size + 2 + if (compression != null) 6 else 0
        return ByteBuffer.allocate(size).apply {
            putInt(0x464f524d).putInt(size - 8)
            putInt(if (compression == null) 0x41494646 else 0x41494643)
            putInt(0x434f4d4d).putInt(if (compression == null) 18 else 24)
            putShort(1).putInt(samples.size / 2).putShort(16)
            putShort(0x400e).putShort(0xac44.toShort()).putInt(0).putShort(0) // 44,100 Hz in extended precision
            if (compression != null) put(compression.encodeToByteArray()).putShort(0)
            putInt(0x53534e44).putInt(10 + samples.size)
            putInt(2).putInt(0).putShort(0).put(samples)
        }.array()
    }

    @Test fun iffRespectsExtendedRateBigEndianOffsetsAndReversedPcm() {
        val expected = shortArrayOf(1200, 1200, -2400, -2400)
        val be = ByteBuffer.allocate(4).putShort(1200).putShort(-2400).array()
        assertContentEquals(expected, decode(aiff(be)).samples)
        assertContentEquals(expected, decode(aiff(shorts(1200, -2400), "sowt")).samples)
        rejected(FileError.FEATURES, aiff(be, "ima4"))
        rejected(FileError.DAMAGED, aiff(be).apply { this[25] = 9 }) // Declared frame count
        rejected(FileError.DAMAGED, aiff(be).apply { this[46] = 1 }) // Offset beyond the SSND chunk
    }

    @Test fun auRejectsBadLengthsAndDecodesSignedAndCompandedAudioAfterTheAnnotation() {
        fun au(encoding: Int, length: Int, data: ByteArray) = ByteBuffer.allocate(32 + data.size).apply {
            putInt(0x2e736e64).putInt(32).putInt(length).putInt(encoding).putInt(44100).putInt(1)
            putLong(1).put(data)
        }.array()
        val signed = decode(au(2, -1, byteArrayOf(-128, 0, 127)))
        assertContentEquals(shortArrayOf(-32768, -32768, 0, 0, 32512, 32512), signed.samples)
        val mu = decode(au(1, 3, byteArrayOf(0, -1, -128)))
        assertContentEquals(shortArrayOf(-32124, -32124, 0, 0, 32124, 32124), mu.samples)
        val a = decode(au(27, 2, byteArrayOf(0x55, 0xd5.toByte())))
        assertContentEquals(shortArrayOf(-8, -8, 8, 8), a.samples)
        rejected(FileError.DAMAGED, au(3, 4, byteArrayOf(0, 0)))
        rejected(FileError.FEATURES, au(13, 1, byteArrayOf(0)))
    }

    /** A Layer III packet with zero coded spectral values is silence. No external media or encoder is needed. */
    private fun silence(header: Int = 0xfffb9000.toInt(), size: Int = 417) =
        ByteBuffer.allocate(size).putInt(header).array()

    @Test fun theBoundedWorkerDecodesTaggedVariableRatesAndAppliesGaplessTrim() {
        val prefix = byteArrayOf(73, 68, 51, 4, 0, 0, 0, 0, 0, 3, 0, 0, 0)
        val suffix = "TAG".encodeToByteArray() + ByteArray(125)
        val info = silence()
        ByteBuffer.wrap(info).apply {
            position(36)
            put("Xing".encodeToByteArray()).putInt(1).putInt(2)
            put("LAME".encodeToByteArray())
            putInt(48 + 21, ((576 shl 12) or 900) shl 8)
        }
        val vbr = prefix + info + silence() + silence(0xfffb5000.toInt(), 208) + suffix
        val expected = 2 * 1152 - 576 - 900
        val result = decode(vbr, expected * 4)
        assertEquals(expected, result.frames)
        assertTrue(result.samples.all { it == 0.toShort() })
        assertTrue(result.waveform.all { it == 0f })
        rejected(FileError.LIMIT, vbr, expected * 4 - 1)
        assertEquals(3176, decode(silence(0xffe338c0.toInt(), 216)).frames)
    }

    @Test fun damagedPacketsAndCancelledWorkerDoNotLeaveAStuckSubprocess() {
        rejected(FileError.DAMAGED, silence().copyOf(416))
        rejected(FileError.DAMAGED, silence().apply { this[4] = 12 })
        rejected(FileError.FEATURES, silence().apply { this[1] = 0xfa.toByte() })
        var calls = 0
        val stopped = assertFailsWith<FileFailure> {
            decodeTimelineAudio(RasterAudioSource(silence())) { if (++calls == 3) throw TimelineCancelled() }
        }
        assertIs<TimelineCancelled>(stopped.cause)
        assertEquals(1152, decode(silence()).frames)
    }
}
