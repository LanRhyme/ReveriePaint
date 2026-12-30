// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.AnimationExportModel
import org.jcodec.api.SequenceEncoder
import org.jcodec.codecs.h264.H264Encoder
import org.jcodec.common.AudioFormat
import org.jcodec.common.Codec
import org.jcodec.common.VideoCodecMeta
import org.jcodec.common.io.FileChannelWrapper
import org.jcodec.common.io.NIOUtils
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Packet
import org.jcodec.common.model.Picture
import org.jcodec.common.model.Rational
import org.jcodec.common.model.Size
import org.jcodec.containers.mp4.Brand
import org.jcodec.containers.mp4.muxer.MP4Muxer
import org.jcodec.scale.ColorUtil
import java.awt.image.BufferedImage
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Bound the actual encoded file, not the uncompressed pixel count of a long recording. */
internal const val MAX_SEQUENCE_BYTES = (4L shl 30) - 1

internal class FrameChannel(
    private val channel: FileChannel, private val limit: Long,
) : FileChannelWrapper(channel) {
    var limitExceeded = false
        private set

    override fun write(source: ByteBuffer): Int {
        val size = source.remaining()
        if (size > limit || channel.position() > limit - size) {
            limitExceeded = true
            fail(FileError.LIMIT)
        }
        // The muxer expects an entire packet in one call, including seeks that update mdat.
        while (source.hasRemaining()) if (channel.write(source) <= 0) fail(FileError.WRITE)
        return size
    }
}

internal fun writeMp4(
    channel: FrameChannel, order: IntArray, fps: Int, render: (Int) -> BufferedImage,
) {
    val first = render(order.first())
    val frames = MovieFrames(first.width, first.height)
    val encoder = SequenceEncoder.createWithFps(channel, Rational.R(fps, 1))
    encoder.encodeNativeFrame(frames.rgb(first))
    for (i in 1 until order.size) encoder.encodeNativeFrame(frames.rgb(render(order[i])))
    encoder.finish()
}

/** QuickTime supports the little-endian sowt PCM sample entry. MP4 retains its existing silent encoder. */
internal fun writeMov(
    channel: FrameChannel, order: IntArray, fps: Int, sound: TimelineSoundtrack,
    render: (Int) -> BufferedImage, progress: (Int, Int) -> Unit,
) {
    val first = render(order.first())
    val width = first.width
    val height = first.height
    val frames = MovieFrames(width, height)
    if (width.toLong() * height * order.size > (1L shl 30)) fail(FileError.LIMIT)
    val encoder = H264Encoder.createH264Encoder()
    val yuv = Picture.create(width, height, ColorSpace.YUV420J)
    val convert = ColorUtil.getTransform(ColorSpace.RGB, yuv.color)
    val buffer = ByteBuffer.allocate(encoder.estimateBufferSize(yuv))
    val movie = MP4Muxer.createMP4Muxer(channel, Brand.MOV)
    val meta = VideoCodecMeta.createSimpleVideoCodecMeta(Size(width, height), yuv.color)
    val video = movie.addVideoTrack(Codec.H264, meta)
    val audio = movie.addPCMAudioTrack(AudioFormat.STEREO_S16_LE(TIMELINE_AUDIO_RATE))
    order.forEachIndexed { index, time ->
        val image = if (index == 0) first else render(time)
        convert.transform(frames.rgb(image), yuv)
        buffer.clear()
        val encoded = encoder.encodeFrame(yuv, buffer)
        val type = if (encoded.isKeyFrame) Packet.FrameType.KEY else Packet.FrameType.INTER
        val pts = index.toLong()
        video.addFrame(Packet.createPacket(NIOUtils.clone(encoded.data), pts, fps, 1, pts, type, null))
        audio.addSamples(sound.packet(index))
        progress(index + 1, order.size)
    }
    movie.finish()
}

/** RGB input to JCodec uses signed bytes. The row and packed picture are reused for the whole stream. */
private class MovieFrames(private val width: Int, private val height: Int) {
    init {
        if (width !in 16..3840 || height !in 16..2160 || width % 16 != 0 || height % 16 != 0) {
            fail(FileError.LIMIT)
        }
        checkCanvas(width, height)
    }

    private val picture = Picture.create(width, height, ColorSpace.RGB)
    private val bytes = picture.getPlaneData(0)
    private val row = IntArray(width)

    fun rgb(image: BufferedImage): Picture {
        if (image.width != width || image.height != height) fail(FileError.CHANGED)
        var offset = 0
        for (y in 0 until height) {
            image.getRGB(0, y, width, 1, row, 0, width)
            for (pixel in row) {
                val color = if (pixel ushr 24 == 255) pixel else AnimationExportModel.compositeOverBackground(pixel, -1)
                bytes[offset++] = ((color ushr 16) - 128).toByte()
                bytes[offset++] = ((color ushr 8) - 128).toByte()
                bytes[offset++] = (color - 128).toByte()
            }
        }
        return picture
    }
}
