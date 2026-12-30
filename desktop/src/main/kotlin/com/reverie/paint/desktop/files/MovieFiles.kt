// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.AnimationExportModel
import org.jcodec.api.SequenceEncoder
import org.jcodec.common.io.FileChannelWrapper
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.jcodec.common.model.Rational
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

/** RGB input to JCodec uses signed bytes. The row and packed picture are reused for the whole stream. */
internal fun writeMp4(
    channel: FrameChannel, order: IntArray, fps: Int, render: (Int) -> BufferedImage,
) {
    val first = render(order.first())
    val width = first.width
    val height = first.height
    if (width !in 16..3840 || height !in 16..2160 || width % 16 != 0 || height % 16 != 0) {
        fail(FileError.LIMIT)
    }
    checkCanvas(width, height)
    val encoder = SequenceEncoder.createWithFps(channel, Rational.R(fps, 1))
    val picture = Picture.create(width, height, ColorSpace.RGB)
    val rgb = picture.getPlaneData(0)
    val row = IntArray(width)

    fun append(image: BufferedImage) {
        if (image.width != width || image.height != height) fail(FileError.CHANGED)
        var offset = 0
        for (y in 0 until height) {
            image.getRGB(0, y, width, 1, row, 0, width)
            for (pixel in row) {
                val color = if (pixel ushr 24 == 255) pixel else AnimationExportModel.compositeOverBackground(pixel, -1)
                rgb[offset++] = ((color ushr 16) - 128).toByte()
                rgb[offset++] = ((color ushr 8) - 128).toByte()
                rgb[offset++] = (color - 128).toByte()
            }
        }
        encoder.encodeNativeFrame(picture)
    }

    append(first)
    for (i in 1 until order.size) append(render(order[i]))
    encoder.finish()
}
