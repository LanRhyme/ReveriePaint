// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.files.TimelineAudioWorker.TooLarge
import com.reverie.paint.desktop.files.TimelineAudioWorker.Unsupported
import org.jcodec.codecs.mpa.Mp3Decoder
import java.io.DataOutputStream
import java.nio.ByteBuffer

internal class TimelineMp3(private val bytes: ByteBuffer, private val limit: Int) {
    private val mpeg1Rates = intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val lowRates = intArrayOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    private val frequencies = intArrayOf(44100, 48000, 32000)
    private val packets = ArrayList<ByteBuffer>()
    private var channels = 0
    private var rate = 0
    private var samplesPerPacket = 0
    private var reservoir = 0
    private var declared = 0
    private var skip = 0
    private var padding = 0

    fun decode(out: DataOutputStream) {
        var offset = 0
        while (offset < bytes.limit()) {
            val remaining = bytes.limit() - offset
            if (remaining == 128 && bytes.getInt(offset) ushr 8 == 0x544147) break // ID3v1
            require(remaining >= 4)
            offset += packet(offset, offset == 0)
        }
        require(packets.isNotEmpty())
        require(declared == 0 || declared == packets.size || declared == packets.size + 1)
        val frames = packets.size * samplesPerPacket - skip - padding
        val sink = AudioPacketSink(out, limit, rate, channels, frames, skip)
        val decoder = Mp3Decoder()
        val pcm = ByteBuffer.allocate(samplesPerPacket * channels * 2)
        for (packet in packets) {
            pcm.clear()
            val result = decoder.decodeFrame(packet, pcm).data
            require(result.remaining() == pcm.capacity() && !packet.hasRemaining())
            sink.append(pcm.array())
        }
        sink.finish()
    }

    private fun packet(offset: Int, first: Boolean): Int {
        val header = bytes.getInt(offset)
        if (first && header ushr 21 != 0x7ff) throw Unsupported()
        require(header ushr 21 == 0x7ff)
        val version = header ushr 19 and 3
        val index = header ushr 12 and 15
        val frequency = header ushr 10 and 3
        val mode = header ushr 6 and 3
        require(version != 1 && frequency != 3 && index != 15 && header and 3 != 2)
        // JCodec 0.2.5 cannot handle intensity stereo or reliably locate side information after CRCs.
        if (header ushr 17 and 3 != 1 || header and 0x10000 == 0 || index == 0 ||
            mode == 1 && header and 16 != 0
        ) throw Unsupported()
        val mpeg1 = version == 3
        val frequencyHz = frequencies[frequency] / when (version) {
            3 -> 1
            2 -> 2
            else -> 4
        }
        val count = if (mode == 3) 1 else 2
        if (first) {
            rate = frequencyHz
            channels = count
            samplesPerPacket = if (mpeg1) 1152 else 576
        } else if (rate != frequencyHz || channels != count) throw Unsupported()
        val kbps = (if (mpeg1) mpeg1Rates else lowRates)[index - 1]
        val size = (if (mpeg1) 144000 else 72000) * kbps / rate + (header ushr 9 and 1)
        val sideBytes = if (mpeg1) (if (channels == 1) 17 else 32) else (if (channels == 1) 9 else 17)
        val audio = 4 + sideBytes
        require(size >= audio && size <= bytes.limit() - offset)
        val packet = bytes.slice(offset, size)
        if (first && xing(packet, audio)) return size
        checkSideInfo(packet, audio, mpeg1)
        packets.add(packet)
        // Leave room for the two 12-bit gapless trim fields while checking the packet table.
        if (packets.size * samplesPerPacket > maxSourceFrames(limit, rate) + 8190) throw TooLarge()
        return size
    }

    /** Each granule's part2_3_length and big_values must fit the available main data and 576 samples. */
    private fun checkSideInfo(packet: ByteBuffer, audio: Int, mpeg1: Boolean) {
        val previous = if (mpeg1) packet.getShort(4).toInt() ushr 7 and 511 else packet.u8(4)
        require(previous <= reservoir)
        var bit = if (mpeg1) (if (channels == 1) 18 else 20) else 8 + channels
        var bits = 0
        repeat(channels * if (mpeg1) 2 else 1) {
            val part = packet.getInt(4 + bit / 8) ushr (11 - bit % 8) and 0x1fffff
            require(part and 511 <= 288)
            bits += part ushr 9
            bit += if (mpeg1) 59 else 63
        }
        reservoir = previous + packet.limit() - audio - (bits + 7) / 8
        require(reservoir >= 0)
    }

    /** Xing/Info occupies a metadata packet. The LAME-compatible fields include the synthesis delay. */
    private fun xing(packet: ByteBuffer, offset: Int): Boolean {
        if (packet.limit() - offset < 8) return false
        val magic = packet.getInt(offset)
        if (magic != 0x58696e67 && magic != 0x496e666f) return false
        packet.position(offset + 4)
        val flags = packet.int
        require(flags in 0..15)
        if (flags and 1 != 0) declared = packet.int
        if (flags and 2 != 0) packet.int
        if (flags and 4 != 0) packet.position(packet.position() + 100)
        if (flags and 8 != 0) packet.int
        if (packet.remaining() >= 36) {
            val vendor = packet.getInt(packet.position())
            if (vendor == 0x4c414d45 || vendor == 0x4c617663 || vendor == 0x4c617666) { // LAME, Lavc, Lavf
                val trim = packet.getInt(packet.position() + 21) ushr 8
                val tail = trim and 4095
                if (tail >= 529) {
                    skip = (trim ushr 12) + 529
                    padding = tail - 529
                }
            }
        }
        return true
    }
}
