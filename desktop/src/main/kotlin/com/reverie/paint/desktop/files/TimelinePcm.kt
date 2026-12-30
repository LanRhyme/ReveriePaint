// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Bound every container, offset and frame count before allocating PCM. Never invoke installed audio SPIs. */
internal fun decodePcmFile(data: ByteArray, limit: Int, checkActive: () -> Unit): TimelinePcmBuffer {
    val file = ByteBuffer.wrap(data)
    val source = when (file.int) {
        0x52494646 -> wave(file.order(ByteOrder.LITTLE_ENDIAN), checkActive) // RIFF
        0x464f524d -> aiff(file, checkActive) // FORM
        0x2e736e64 -> au(file) // .snd
        else -> fail(FileError.FEATURES)
    }
    val result = TimelinePcmBuffer(source.frames, source.rate, limit, checkActive)
    repeat(source.frames) {
        val left = source.sample()
        result.sample(left, if (source.channels == 2) source.sample() else left)
    }
    return result
}

private fun ByteBuffer.u16() = short.toInt() and 0xffff

/** RIFF and IFF share chunk layout and even alignment. Unknown chunks are skipped without copying. */
private fun ByteBuffer.chunks(
    header: Int, payload: Int, checkActive: () -> Unit,
): Pair<ByteBuffer, ByteBuffer> {
    var format: ByteBuffer? = null
    var samples: ByteBuffer? = null
    var chunks = 0
    while (hasRemaining()) {
        if (++chunks > 4096) fail(FileError.LIMIT)
        if (chunks % 256 == 0) checkActive()
        valid(remaining() >= 8)
        val id = int
        val length = int
        valid(length in 0..remaining())
        val start = position()
        when (id) {
            header -> {
                valid(format == null)
                format = slice(start, length).order(order())
            }
            payload -> {
                supported(samples == null)
                samples = slice(start, length).order(order())
            }
        }
        val end = start + length
        // Some writers omit the pad byte after the final odd-sized chunk.
        position(if (end < limit()) end + length % 2 else end)
    }
    return (format ?: fail(FileError.DAMAGED)) to (samples ?: fail(FileError.DAMAGED))
}

private fun wave(file: ByteBuffer, checkActive: () -> Unit): PcmSource {
    valid(file.limit() >= 12 && file.int == file.limit() - 8 && file.int == 0x45564157) // WAVE
    val (format, data) = file.chunks(0x20746d66, 0x61746164, checkActive) // fmt, data
    valid(format.remaining() >= 16)
    var encoding = format.u16()
    val channels = format.u16()
    val rate = format.int
    val bytesPerSecond = format.int
    val block = format.u16()
    val bits = format.u16()
    if (format.hasRemaining()) valid(format.remaining() >= 2 && format.u16() == format.remaining())
    if (encoding == 0xfffe) {
        // WAVEFORMATEXTENSIBLE: PCM valid bits are left aligned in the container sample.
        valid(format.remaining() >= 22)
        val precision = format.u16()
        val mask = format.int
        encoding = format.int
        val guidTail = byteArrayOf(0, 0, 0x10, 0, 0x80.toByte(), 0, 0, 0xaa.toByte(), 0, 0x38, 0x9b.toByte(), 0x71)
        supported(guidTail.all { it == format.get() })
        valid(precision in 1..bits && (encoding != 3 || precision == bits))
        supported(mask == 0 || if (channels == 1) mask == 4 || mask == 1 else mask == 3)
    }
    val type = when (encoding) {
        1 -> if (bits == 8) Encoding.UNSIGNED else Encoding.SIGNED
        3 -> Encoding.FLOAT
        6 -> Encoding.ALAW
        7 -> Encoding.ULAW
        else -> fail(FileError.FEATURES)
    }
    val source = PcmSource(data, channels, rate, bits, type)
    valid(block == channels * (bits / 8) && bytesPerSecond == rate * block)
    return source
}

private fun aiff(file: ByteBuffer, checkActive: () -> Unit): PcmSource {
    valid(file.limit() >= 12 && file.int == file.limit() - 8)
    val compressed = when (file.int) {
        0x41494646 -> false // AIFF
        0x41494643 -> true // AIFC
        else -> fail(FileError.FEATURES)
    }
    val (format, data) = file.chunks(0x434f4d4d, 0x53534e44, checkActive) // COMM, SSND
    valid(format.remaining() >= (if (compressed) 22 else 18) && data.remaining() >= 8)
    val channels = format.u16()
    val frames = format.int
    val bits = format.u16()
    // The 80-bit extended sample rate has an explicit leading bit and a biased exponent.
    val exponent = format.u16() - 16383
    val mantissa = format.long
    valid(mantissa < 0 && exponent < 16384)
    supported(exponent in 11..17)
    val rate = (mantissa ushr (63 - exponent)).toInt()
    supported(rate.toLong() shl (63 - exponent) == mantissa)
    // SSND offset and block size remain big-endian even when the PCM payload is little-endian.
    val offset = data.getInt(0)
    val block = data.getInt(4)
    supported(block == 0)
    valid(offset in 0..data.limit() - 8)
    data.position(8 + offset)
    val type = if (!compressed) Encoding.SIGNED else when (format.int) {
        0x4e4f4e45, 0x74776f73 -> Encoding.SIGNED // NONE, twos
        0x736f7774 -> Encoding.SIGNED.also { data.order(ByteOrder.LITTLE_ENDIAN) } // sowt
        0x666c3332, 0x464c3332 -> Encoding.FLOAT.also { valid(bits == 32) }
        0x666c3634, 0x464c3634 -> Encoding.FLOAT.also { valid(bits == 64) }
        0x616c6177, 0x414c4157 -> Encoding.ALAW
        0x756c6177, 0x554c4157 -> Encoding.ULAW
        else -> fail(FileError.FEATURES)
    }
    return PcmSource(data, channels, rate, bits, type).also { valid(it.frames == frames) }
}

private fun au(file: ByteBuffer): PcmSource {
    valid(file.limit() >= 24)
    val offset = file.int
    val length = file.int
    val encoding = file.int
    val rate = file.int
    val channels = file.int
    valid(offset in 24..file.limit() && (length == -1 || length == file.limit() - offset))
    file.position(offset)
    val (bits, type) = when (encoding) {
        1 -> 8 to Encoding.ULAW
        in 2..5 -> (encoding - 1) * 8 to Encoding.SIGNED
        6 -> 32 to Encoding.FLOAT
        7 -> 64 to Encoding.FLOAT
        27 -> 8 to Encoding.ALAW
        else -> fail(FileError.FEATURES)
    }
    return PcmSource(file, channels, rate, bits, type)
}

private enum class Encoding { SIGNED, UNSIGNED, FLOAT, ALAW, ULAW }

private class PcmSource(
    private val input: ByteBuffer, val channels: Int, val rate: Int, private val bits: Int, private val type: Encoding,
) {
    val frames: Int

    init {
        valid(channels > 0 && rate > 0 && bits > 0)
        supported(channels <= 2 && rate in 4000..192000)
        supported(when (type) {
            Encoding.SIGNED -> bits == 8 || bits == 16 || bits == 24 || bits == 32
            Encoding.FLOAT -> bits == 32 || bits == 64
            else -> bits == 8
        })
        val block = channels * (bits / 8)
        valid(input.hasRemaining() && input.remaining() % block == 0)
        frames = input.remaining() / block
    }

    fun sample(): Int = when (type) {
        Encoding.SIGNED -> when (bits) {
            8 -> input.get().toInt() shl 8
            16 -> input.short.toInt()
            24 -> if (input.order() == ByteOrder.LITTLE_ENDIAN) {
                input.get()
                input.short.toInt()
            } else input.short.toInt().also { input.get() }
            else -> input.int shr 16
        }
        Encoding.UNSIGNED -> ((input.get().toInt() and 255) - 128) shl 8
        Encoding.FLOAT -> {
            val value = if (bits == 32) input.float.toDouble() else input.double
            valid(value.isFinite())
            (value.coerceIn(-1.0, 1.0) * 32768).roundToInt().coerceAtMost(32767)
        }
        // G.711 companding expands a sign, a three-bit segment and a four-bit mantissa.
        Encoding.ULAW -> {
            val code = input.get().toInt().inv()
            val magnitude = (((code and 15) * 8 + 132) shl (code ushr 4 and 7)) - 132
            if (code and 128 == 0) magnitude else -magnitude
        }
        Encoding.ALAW -> {
            val code = input.get().toInt() xor 0x55
            val segment = code ushr 4 and 7
            val base = (code and 15) * 16 + 8
            val magnitude = if (segment == 0) base else (base + 256) shl (segment - 1)
            if (code and 128 == 0) -magnitude else magnitude
        }
    }
}
