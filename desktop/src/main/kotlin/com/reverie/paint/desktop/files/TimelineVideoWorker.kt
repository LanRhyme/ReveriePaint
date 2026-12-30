// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import org.jcodec.api.specific.AVCMP4Adaptor
import org.jcodec.common.Codec
import org.jcodec.common.DemuxerTrackMeta
import org.jcodec.common.SeekableDemuxerTrack
import org.jcodec.common.io.ByteBufferSeekableByteChannel
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.jcodec.containers.mp4.demuxer.MP4Demuxer
import org.jcodec.scale.ColorUtil
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.ceil

/**
 * One isolated, bounded-heap JVM per MP4. JCodec allocates tables from container counts and SPS dimensions
 * before the application can validate them. No editor, JNI library, source path or output file is needed here.
 * Stdin is exactly one movie. Stdout contains count, width, height, clockwise quarter turns, then a repeat
 * count and packed signed RGB bytes per selected picture. Zero terminates a complete stream.
 */
internal object TimelineVideoWorker {
    const val MAX_BYTES = 128 * 1024 * 1024
    const val MAX_FRAMES = 300
    const val MAX_SIDE = 4096
    const val MAX_PIXELS = 4096 * 2160
    const val LIMIT = -1
    const val UNSUPPORTED = -2
    const val DAMAGED = -3

    private class TooLarge : Exception()
    private class Unsupported : Exception()

    @JvmStatic fun main(args: Array<String>) {
        // Keep decoder logging entirely separate from the binary pipe.
        System.setOut(PrintStream(OutputStream.nullOutputStream()))
        val out = DataOutputStream(FileOutputStream(FileDescriptor.out).buffered())
        val result = try {
            require(args.size == 3)
            val size = args[0].toInt()
            val fps = args[1].toInt()
            val limit = args[2].toInt()
            require(size in 16..MAX_BYTES && fps in 1..60 && limit in 1..MAX_FRAMES)
            val bytes = ByteArray(size)
            DataInputStream(System.`in`).use {
                it.readFully(bytes)
                require(it.read() == -1)
            }
            val mp4 = ByteBuffer.wrap(bytes)
            require(mp4.getInt(0) in 16..size && mp4.getInt(4) == 0x66747970) // ftyp
            val channel = ByteBufferSeekableByteChannel.readFromByteBuffer(mp4)
            MP4Demuxer.createMP4Demuxer(channel).use { movie ->
                val track = movie.videoTracks.singleOrNull() as? SeekableDemuxerTrack ?: throw Unsupported()
                decode(track, fps, limit, out)
            }
            0
        } catch (_: TooLarge) {
            LIMIT
        } catch (_: OutOfMemoryError) {
            LIMIT
        } catch (_: Unsupported) {
            UNSUPPORTED
        } catch (_: UnsupportedOperationException) {
            UNSUPPORTED
        } catch (_: StackOverflowError) {
            DAMAGED
        } catch (_: Exception) {
            DAMAGED
        }
        out.writeInt(result)
        out.flush()
    }

    private fun decode(track: SeekableDemuxerTrack, fps: Int, limit: Int, out: DataOutputStream) {
        val meta = track.meta
        if (meta.codec != Codec.H264) throw Unsupported()
        val size = meta.videoCodecMeta?.size ?: throw Unsupported()
        checkSize(size.width, size.height, meta.totalFrames)
        val duration = meta.totalDuration
        require(duration.isFinite() && duration > 0)
        if (duration * fps > limit + .000001) throw TooLarge()
        val count = ceil(duration * fps - .000001).toInt().coerceAtLeast(1)
        val order = sampleOrder(track, meta.totalFrames, count, fps)
        val repeats = IntArray(meta.totalFrames)
        for (index in order) repeats[index]++

        val decoder = AVCMP4Adaptor(meta)
        val coded = decoder.mediaInfo.dim
        checkSize(coded.width, coded.height, meta.totalFrames)
        val planes = decoder.allocatePicture()
        val turns = when (meta.orientation) {
            DemuxerTrackMeta.Orientation.D_90 -> 1
            DemuxerTrackMeta.Orientation.D_180 -> 2
            DemuxerTrackMeta.Orientation.D_270 -> 3
            else -> 0
        }
        out.writeInt(count)
        out.writeInt(size.width)
        out.writeInt(size.height)
        out.writeInt(turns)
        out.flush()

        // Decode all source frames in stream order for reference pictures. Retain only selected B-frame
        // reorder dependencies and flush them as soon as they are due in presentation order.
        val pending = HashMap<Int, ByteArray>()
        var next = 0
        val bytes = size.width * size.height * 3
        for (index in 0 until meta.totalFrames) {
            val packet = checkNotNull(track.nextFrame())
            val frame = checkNotNull(decoder.decodeFrame(packet, planes))
            require(frame.croppedWidth == size.width && frame.croppedHeight == size.height)
            if (repeats[index] == 0) continue
            if (pending.size >= 16 || pending.size.toLong() * bytes > 64L * 1024 * 1024) throw TooLarge()
            val rgb = Picture.create(size.width, size.height, ColorSpace.RGB)
            val transform = ColorUtil.getTransform(frame.color, ColorSpace.RGB) ?: throw Unsupported()
            transform.transform(frame.cropped(), rgb)
            pending[index] = rgb.getPlaneData(0).also { require(it.size == bytes) }
            while (next < order.size) {
                val source = order[next]
                val data = pending.remove(source) ?: break
                out.writeInt(repeats[source])
                out.write(data)
                out.flush()
                next += repeats[source]
            }
        }
        require(next == count && pending.isEmpty() && track.nextFrame() == null)
    }

    private fun checkSize(width: Int, height: Int, count: Int) {
        require(width > 0 && height > 0 && count > 0)
        val pixels = width.toLong() * height
        if (width > MAX_SIDE || height > MAX_SIDE || pixels > MAX_PIXELS ||
            count > 10_000 || pixels * count > (1L shl 30)
        ) throw TooLarge()
    }

    /** Presentation timestamps can be out of decode order. Select the closest frame as on Android. */
    private fun sampleOrder(track: SeekableDemuxerTrack, frames: Int, count: Int, fps: Int): IntArray {
        var bytes = 0L
        val times = DoubleArray(frames) {
            val packet = checkNotNull(track.nextFrame())
            require(packet.timescale > 0 && packet.duration > 0 && packet.data.hasRemaining())
            bytes += packet.data.remaining()
            if (bytes > MAX_BYTES) throw TooLarge()
            packet.ptsD
        }
        require(track.nextFrame() == null && track.gotoFrame(0))
        val indices = times.indices.sortedBy { times[it] }
        val first = times[indices.first()]
        var nearest = 0
        return IntArray(count) { i ->
            val time = first + i.toDouble() / fps
            while (nearest < indices.lastIndex &&
                abs(times[indices[nearest + 1]] - time) < abs(times[indices[nearest]] - time)
            ) nearest++
            indices[nearest]
        }
    }
}
