// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.files.TimelineVideoWorker as Status
import com.reverie.paint.document.MAX_AUDIO_SOURCE_BYTES
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.ByteBuffer

/**
 * One bounded JVM per compressed audio stream. No file access or decoder selection by filename.
 * Check packet lengths and the PCM allocation before accepting samples. Send valid sample count,
 * rate and channels, then length-prefixed signed little-endian PCM at the source rate and a terminal zero.
 */
internal object TimelineAudioWorker {
    class TooLarge : Exception()
    class Unsupported : Exception()

    @JvmStatic fun main(args: Array<String>) {
        System.setOut(PrintStream(OutputStream.nullOutputStream()))
        val out = DataOutputStream(FileOutputStream(FileDescriptor.out).buffered())
        val result = try {
            require(args.size == 2)
            val size = args[0].toInt()
            val limit = args[1].toInt()
            require(size in 4..MAX_AUDIO_SOURCE_BYTES && limit in 4..MAX_DECODED_AUDIO_SOURCE_BYTES)
            val data = ByteArray(size)
            DataInputStream(System.`in`).use {
                it.readFully(data)
                require(it.read() == -1)
            }
            val file = ByteBuffer.wrap(data)
            val start = skipId3(file)
            require(size - start >= 4)
            val stream = file.slice(start, size - start)
            when {
                start == 0 && size >= 8 && file.getInt(4) == 0x66747970 -> decodeM4a(stream, limit, out)
                stream.u8(0) == 255 && stream.u8(1) and 0xf6 == 0xf0 -> decodeAdts(stream, limit, out)
                else -> TimelineMp3(stream, limit).decode(out)
            }
            0
        } catch (_: TooLarge) {
            Status.LIMIT
        } catch (_: OutOfMemoryError) {
            Status.LIMIT
        } catch (_: Unsupported) {
            Status.UNSUPPORTED
        } catch (_: UnsupportedOperationException) {
            Status.UNSUPPORTED
        } catch (_: StackOverflowError) {
            Status.DAMAGED
        } catch (_: Exception) {
            Status.DAMAGED
        }
        out.writeInt(result)
        out.flush()
    }

    private fun skipId3(bytes: ByteBuffer): Int {
        if (bytes.getInt(0) ushr 8 != 0x494433) return 0
        require(bytes.limit() >= 10 && bytes.u8(3) in 2..4)
        var size = 0
        for (index in 6..9) {
            val octet = bytes.u8(index)
            require(octet < 128)
            size = size * 128 + octet
        }
        val footer = bytes.u8(3) == 4 && bytes.u8(5) and 16 != 0
        val end = size + if (footer) 20 else 10
        require(end < bytes.limit())
        if (footer) require(bytes.getInt(end - 10) ushr 8 == 0x334449)
        return end
    }
}

internal fun ByteBuffer.u8(index: Int) = get(index).toInt() and 255

internal fun maxSourceFrames(limit: Int, rate: Int) = (limit / 4L) * rate / TIMELINE_AUDIO_RATE

/** Transmit complete blocks so a late decoder failure cannot be mistaken for PCM or a successful final packet. */
internal class AudioPacketSink(
    private val out: DataOutputStream, limit: Int, rate: Int, channels: Int, frames: Int, private var skip: Int,
) {
    private val stride = channels * 2
    private val buffer = ByteArray(32 * 1024)
    private var offset = 0
    private var remaining = frames

    init {
        require(channels in 1..2 && rate in 8000..96000 && frames > 0 && skip >= 0)
        if (frames > maxSourceFrames(limit, rate)) throw TimelineAudioWorker.TooLarge()
        out.writeInt(frames)
        out.writeInt(rate)
        out.writeInt(channels)
        out.flush()
    }

    fun append(data: ByteArray) {
        require(data.size % stride == 0 && data.size <= buffer.size)
        val count = data.size / stride
        val start = minOf(skip, count)
        skip -= start
        val length = minOf(remaining, count - start)
        if (offset + length * stride > buffer.size) flush()
        data.copyInto(buffer, offset, start * stride, (start + length) * stride)
        offset += length * stride
        remaining -= length
    }

    private fun flush() {
        if (offset == 0) return
        out.writeInt(offset / stride)
        out.write(buffer, 0, offset)
        offset = 0
    }

    fun finish() {
        require(remaining == 0 && skip == 0)
        flush()
    }
}
