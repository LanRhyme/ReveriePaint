// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN

/**
 * RIFF WebP animation with one complete lossless canvas per ANMF. Replace, never alpha-blend,
 * so transparency on the current exposure can erase paint from the previous exposure.
 * Only the small RIFF header is patched after streaming the frames to the unpublished file.
 */
internal fun writeAnimatedWebp(
    channel: FrameChannel, order: IntArray, fps: Int, loop: Boolean, render: (Int) -> BufferedImage,
) {
    val first = render(order.first())
    val width = first.width
    val height = first.height
    if (width !in 1..3840 || height !in 1..3840) fail(FileError.LIMIT)
    checkCanvas(width, height)

    val header = ByteBuffer.allocate(44).order(LITTLE_ENDIAN).apply {
        put("RIFF".encodeToByteArray())
        putInt(0)
        put("WEBPVP8X".encodeToByteArray())
        putInt(10)
        putInt(2) // Animation flag, reserved bits zero.
        put24(24, width - 1)
        put24(27, height - 1)
        position(30)
        put("ANIM".encodeToByteArray())
        putInt(6)
        putInt(0) // Transparent background.
        putShort(if (loop) 0 else 1)
    }
    channel.write(header.flip())
    val frame = ByteBuffer.allocate(24).order(LITTLE_ENDIAN).apply {
        put("ANMF".encodeToByteArray())
        // X and Y are both zero. The frame covers the complete canvas.
        put24(14, width - 1)
        put24(17, height - 1)
        put(23, 2) // Do not blend. Do not dispose.
    }
    var scratch: IntArray? = null
    var elapsed = 0
    for (i in order.indices) {
        val image = if (i == 0) first else render(order[i])
        if (image.width != width || image.height != height) fail(FileError.CHANGED)
        val buffer = image.raster.dataBuffer as? DataBufferInt
        val argb = if (image.type == BufferedImage.TYPE_INT_ARGB && buffer != null &&
            buffer.offset == 0 && buffer.data.size == width * height
        ) buffer.data else image.getRGB(0, 0, width, height, scratch, 0, width).also { scratch = it }

        val still = Core.encodeWebpFrame(argb, width, height) ?: fail(FileError.WRITE)
        if (hasLosslessAlpha(still, width, height)) header.put(20, 0x12)
        // Round absolute milliseconds. At 60 fps delays alternate between 16 and 17 ms without drift.
        val end = (((i + 1L) * 1000 + fps / 2) / fps).toInt()
        frame.put24(20, end - elapsed)
        elapsed = end
        // Skip the outer RIFF, size and WEBP marker. Keep the VP8L chunk header and its even padding.
        val chunkSize = still.size - 12
        frame.putInt(4, 16 + chunkSize)
        channel.write(frame.rewind())
        channel.write(ByteBuffer.wrap(still, 12, chunkSize))
    }
    val length = channel.position()
    if (length > MAX_SEQUENCE_BYTES) fail(FileError.LIMIT)
    header.putInt(4, (length - 8).toInt())
    channel.setPosition(0)
    channel.write(header.rewind())
}

private fun ByteBuffer.put24(offset: Int, value: Int) {
    put(offset, value.toByte())
    put(offset + 1, (value ushr 8).toByte())
    put(offset + 2, (value ushr 16).toByte())
}

/** Only an exact single VP8L chunk is legal here. Never nest a still's RIFF or unrelated metadata. */
private fun hasLosslessAlpha(still: ByteArray, width: Int, height: Int): Boolean {
    fun marker(offset: Int, tag: String) = tag.indices.all { still[offset + it].toInt() == tag[it].code }
    if (still.size < 26 || !marker(0, "RIFF") || !marker(8, "WEBPVP8L") || still[20].toInt() != 0x2f) {
        fail(FileError.WRITE)
    }
    val data = ByteBuffer.wrap(still).order(LITTLE_ENDIAN)
    val payload = data.getInt(16)
    val packed = data.getInt(21)
    if (data.getInt(4) != still.size - 8 || payload < 5 || payload + (payload and 1) != still.size - 20 ||
        (packed and 0x3fff) + 1 != width || ((packed ushr 14) and 0x3fff) + 1 != height || packed ushr 29 != 0
    ) fail(FileError.WRITE)
    return packed and (1 shl 28) != 0
}
