// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.AnimationCycleModel
import org.jetbrains.skia.AnimationDisposalMode
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.ImageInfo
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Returns false for an ordinary single image, which must use the normal document reader. */
internal fun decodeAnimatedImage(source: FileVersion, kind: String, output: TimelineMediaSink): Boolean {
    val size = source.sizeBytes ?: fail(FileError.CHANGED)
    val heap = Runtime.getRuntime().maxMemory()
    if (size > RASTER_BYTES || size > heap / 4) fail(FileError.LIMIT)
    val bytes = ByteArray(size.toInt())
    Files.newInputStream(source.path, NOFOLLOW_LINKS).buffered().use { input ->
        var offset = 0
        while (offset < bytes.size) {
            output.task.checkActive()
            val count = input.read(bytes, offset, minOf(64 * 1024, bytes.size - offset))
            valid(count > 0)
            offset += count
        }
        valid(input.read() == -1)
    }
    source.checkCurrent()

    val delays = mutableListOf<Int>()
    fun add(delay: Int) {
        output.task.checkActive()
        if (delays.size >= AnimationCycleModel.MAX_EXPOSURES) fail(FileError.LIMIT)
        delays += if (delay > 0) delay else 100
    }
    val layout = if (kind == "gif") {
        scanTimelineGif(bytes, ::add).also { if (delays.size == 1) return false }
    } else {
        scanTimelineWebp(bytes, ::add) ?: return false
    }
    val pixels = layout.width.toLong() * layout.height
    val workingBytes = size * 2 + pixels * 16 + output.width.toLong() * output.height * 4
    if (pixels * delays.size > (1L shl 30) || workingBytes > heap * 3 / 4) fail(FileError.LIMIT)
    // Round absolute exposure boundaries. A 60 fps WebP with 17, 16, 17 ms delays stays three frames.
    var elapsed = 0L
    val ends = IntArray(delays.size) { i ->
        elapsed += delays[i]
        val count = ((elapsed * output.fps + 500) / 1000).coerceAtLeast(1)
        if (count > output.maxFrames) fail(FileError.LIMIT)
        count.toInt()
    }
    output.begin(ends.last())
    Data.makeFromBytes(bytes).use { data ->
        Codec.makeFromData(data).use { codec ->
            valid(codec.width == layout.width && codec.height == layout.height && codec.frameCount == ends.size)
            codec.decodeExposures(output, ends)
        }
    }
    return true
}

private fun Codec.decodeExposures(output: TimelineMediaSink, ends: IntArray) {
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val argb = (image.raster.dataBuffer as DataBufferInt).data
    val orientation = encodedOrigin.ordinal
    val frames = framesInfo
    valid(frames.size == ends.size)
    Bitmap().use { bitmap ->
        if (!bitmap.allocPixels(info)) fail(FileError.LIMIT)
        var sent = 0
        for ((index, end) in ends.withIndex()) {
            output.task.checkActive()
            val frame = frames[index]
            valid(frame.isFullyReceived)
            // Pass the previous decoded frame only if Skia may use it. Restore-previous needs a fresh base.
            val usePrior = frame.requiredFrame in 0 until index &&
                frames[index - 1].disposalMethod != AnimationDisposalMode.RESTORE_PREVIOUS
            if (usePrior) readPixels(bitmap, index, index - 1) else readPixels(bitmap, index)
            if (end == sent) continue
            for (top in 0 until height step 64) {
                val strip = info.withHeight(minOf(64, height - top))
                val raw = bitmap.readPixels(strip, width * 4, 0, top) ?: fail(FileError.DAMAGED)
                ByteBuffer.wrap(raw).order(LITTLE_ENDIAN).asIntBuffer().get(argb, top * width, width * strip.height)
            }
            output.place(orientImage(image, orientation))
            repeat(end - sent) { output.send() }
            sent = end
        }
    }
}

/** Bound every nested image before handing the immutable container to Skia for blend/disposal handling. */
private fun scanTimelineWebp(bytes: ByteArray, exposure: (Int) -> Unit): FlatImage? {
    val input = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN)
    valid(input.tag("RIFF") && input.getInt(4) == bytes.size - 8)
    input.position(8)
    valid(input.tag("WEBP"))
    input.position(12)
    if (!input.tag("VP8X")) return null
    val extended = input.chunk("VP8X")
    valid(extended.remaining() == 10)
    val flags = extended.int
    if (flags and 2 == 0) return null
    supported(flags and 0x3e == flags)
    val width = extended.uint24() + 1
    val height = extended.uint24() + 1
    checkCanvas(width, height)
    var metadata = 0
    fun metadata(tag: String) {
        metadata += input.chunk(tag).remaining()
        if (metadata > MAX_IMAGE_METADATA) fail(FileError.LIMIT)
    }
    if (flags and 32 != 0) metadata("ICCP")
    valid(input.chunk("ANIM").remaining() == 6)
    var count = 0
    while (input.tag("ANMF")) {
        val frame = input.chunk("ANMF")
        val left = frame.uint24() * 2
        val top = frame.uint24() * 2
        val w = frame.uint24() + 1
        val h = frame.uint24() + 1
        valid(left + w <= width && top + h <= height)
        val duration = frame.uint24()
        valid(frame.get().toInt() and 0xfc == 0)
        frame.checkFrame(w, h)
        exposure(duration)
        count++
    }
    valid(count > 0)
    if (flags and 8 != 0) metadata("EXIF")
    if (flags and 4 != 0) metadata("XMP ")
    valid(!input.hasRemaining())
    return FlatImage(width, height, null)
}

/** A still produced by the encoder may wrap VP8 + ALPH in VP8X. Exclude this wrapper from ANMF. */
internal fun webpFramePayload(
    still: ByteArray, width: Int, height: Int, lossless: Boolean,
): Pair<Int, Boolean> = try {
    val input = ByteBuffer.wrap(still).order(LITTLE_ENDIAN)
    valid(input.tag("RIFF") && input.getInt(4) == still.size - 8)
    input.position(8)
    valid(input.tag("WEBP"))
    input.position(12)
    val extended = input.tag("VP8X")
    if (extended) {
        val header = input.chunk("VP8X")
        valid(!lossless && header.remaining() == 10 && header.int == 0x10)
        valid(header.uint24() + 1 == width && header.uint24() + 1 == height)
    }
    valid(input.tag("VP8L") == lossless && input.tag("ALPH") == extended)
    input.position() to input.checkFrame(width, height)
} catch (e: Exception) {
    fail(FileError.WRITE, e)
}

/** Validate the whole payload and return whether this frame signals an alpha channel. */
private fun ByteBuffer.checkFrame(width: Int, height: Int): Boolean {
    val alpha: Boolean
    if (tag("VP8L")) {
        val frame = chunk("VP8L")
        valid(frame.remaining() > 5 && frame.get().toInt() == 0x2f)
        val bits = frame.int
        valid(bits ushr 29 == 0 && (bits and 0x3fff) + 1 == width && ((bits ushr 14) and 0x3fff) + 1 == height)
        alpha = bits and (1 shl 28) != 0
    } else {
        alpha = tag("ALPH")
        if (alpha) chunk("ALPH")
        val frame = chunk("VP8 ")
        valid(frame.remaining() > 10 && frame.get(0).toInt() and 1 == 0 && frame.getInt(2) ushr 8 == 0x2a019d)
        valid(frame.getShort(6).toInt() and 0x3fff == width && frame.getShort(8).toInt() and 0x3fff == height)
    }
    valid(!hasRemaining())
    return alpha
}

private fun ByteBuffer.uint24(): Int = (short.toInt() and 0xffff) or ((get().toInt() and 255) shl 16)

private fun ByteBuffer.tag(name: String) = remaining() >= name.length &&
    name.indices.all { get(position() + it).toInt() == name[it].code }

private fun ByteBuffer.chunk(name: String): ByteBuffer {
    valid(tag(name))
    position(position() + 4)
    val size = int
    valid(size in 1..remaining())
    val data = slice(position(), size).order(LITTLE_ENDIAN)
    position(position() + size)
    if (size and 1 != 0) valid(get().toInt() == 0)
    return data
}
