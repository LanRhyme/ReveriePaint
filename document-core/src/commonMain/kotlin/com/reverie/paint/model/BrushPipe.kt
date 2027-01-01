// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.roundToInt

const val MAX_BRUSH_PIPE_BYTES = 16 * 1024 * 1024
private const val MAX_MASK_BYTES = 4 * 1024 * 1024
private const val MAX_FRAMES = 64
private const val MAX_LINE = 4096

/** Consecutive row-major coverage planes, with one common centre for all dabs in the stroke. */
class BrushPipe internal constructor(
    val width: Int,
    val height: Int,
    val mask: ByteArray,
    val frames: Int,
    val mode: Int,
    val spacingPercent: Int,
) {
    companion object {
        const val RANDOM = 1
        const val INCREMENTAL = 2
        const val PRESSURE = 3
    }
}

/** Read the two GIH text records and every GBR frame before allocating the portable stamp. */
fun decodeBrushPipe(bytes: ByteArray, maxEdge: Int = 512): BrushPipe? =
    readBrushPipe(bytes, maxEdge, static = false)

/**
 * A static stamp uses the first visible frame. Some older presets embed one whole GBR under a
 * multi-frame header. That image is usable as a stamp, even though the pipe cannot animate.
 */
fun decodeStaticBrushPipe(bytes: ByteArray, maxEdge: Int = 512): BrushPipe? =
    readBrushPipe(bytes, maxEdge, static = true)

private fun readBrushPipe(bytes: ByteArray, maxEdge: Int, static: Boolean): BrushPipe? {
    if (maxEdge !in 1..512 || bytes.size > MAX_BRUSH_PIPE_BYTES) return null
    var offset = 0
    fun line(): String? {
        val start = offset
        while (offset < bytes.size && offset - start <= MAX_LINE && bytes[offset] != 10.toByte()) offset++
        if (offset == bytes.size || offset - start > MAX_LINE) return null
        val text = try {
            bytes.decodeToString(start, offset, throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            return null
        }
        offset++
        return text.removeSuffix("\r").takeIf { s -> s.none { it.isISOControl() && it != '\t' } }
    }
    if (line().isNullOrBlank()) return null
    val options = line()?.let(::pipeOptions) ?: return null
    val frames = ArrayList<GbrFrame>(options.count)
    for (index in 0 until options.count) {
        if (static && index == 1 && offset == bytes.size) break
        val frame = bytes.gbrFrameAt(offset, strict = true) ?: return null
        frames.add(frame)
        offset = frame.end
    }
    if (offset != bytes.size) return null

    // Some pipes have a different extent per frame and inaccurate cellwidth/cellheight hints.
    val sourceW = frames.maxOf { it.width }
    val sourceH = frames.maxOf { it.height }
    val scale = minOf(1.0, maxEdge.toDouble() / maxOf(sourceW, sourceH))
    val width = (sourceW * scale).roundToInt().coerceAtLeast(1)
    val height = (sourceH * scale).roundToInt().coerceAtLeast(1)
    val plane = width * height
    val spacing = options.step.takeIf { it > 0 } ?: frames.first().spacingPercent
    if (static) {
        val mask = ByteArray(plane)
        for (frame in frames) {
            frame.copyMask(bytes, sourceW, sourceH, width, height, mask, 0)
            if (mask.any { it != 0.toByte() }) return BrushPipe(width, height, mask, 1, options.mode, spacing)
        }
        return null
    }
    if (plane > MAX_MASK_BYTES / frames.size) return null
    val mask = ByteArray(plane * frames.size)
    for ((index, frame) in frames.withIndex()) {
        frame.copyMask(bytes, sourceW, sourceH, width, height, mask, index * plane)
    }
    // A transparent frame is a valid gap in a sequence. Preserve its position.
    if (mask.all { it == 0.toByte() }) return null
    return BrushPipe(width, height, mask, frames.size, options.mode, spacing)
}

private class PipeOptions(val count: Int, val mode: Int, val step: Int)

private fun pipeOptions(line: String): PipeOptions? {
    val tokens = line.split(' ', '\t').filter { it.isNotEmpty() }
    val count = tokens.firstOrNull()?.toIntOrNull()?.takeIf { it in 1..MAX_FRAMES } ?: return null
    val seen = mutableSetOf<String>()
    var mode = 0
    var step = 0
    for (i in 1 until tokens.size) {
        val token = tokens[i]
        val colon = token.indexOf(':')
        if (colon <= 0 || colon == token.lastIndex) return null
        val key = token.substring(0, colon)
        if (!seen.add(key)) return null
        val value = token.substring(colon + 1)
        when (key) {
            "ncells" -> if (value.toIntOrNull() != count) return null
            "dim" -> if (value.toIntOrNull() != 1) return null
            // A_bamboo-leaves declares rank0:5 for three cells. Only actual frames are addressable.
            "rank0" -> if ((value.toIntOrNull() ?: return null) !in count..MAX_FRAMES) return null
            "sel0" -> mode = when (value) {
                "random" -> BrushPipe.RANDOM
                "incremental" -> BrushPipe.INCREMENTAL
                "pressure" -> BrushPipe.PRESSURE
                else -> return null
            }
            "cellwidth", "cellheight" -> if ((value.toIntOrNull() ?: return null) !in 1..2048) return null
            "cols", "rows" -> if ((value.toIntOrNull() ?: return null) !in 1..MAX_FRAMES) return null
            "step" -> step = value.toIntOrNull()?.takeIf { it in 0..1000 } ?: return null
            "placement" -> Unit
            else -> return null
        }
    }
    return if (mode == 0) null else PipeOptions(count, mode, step)
}

/** Match static tips: use RGBA alpha when present, otherwise invert the opaque image's luminance. */
private fun GbrFrame.copyMask(
    bytes: ByteArray, sourceW: Int, sourceH: Int, destW: Int, destH: Int, mask: ByteArray, base: Int,
) {
    val alpha = channels == 4 && (start + 3 until end step 4).any { bytes[it] != (-1).toByte() }
    val left = (sourceW - width) / 2
    val top = (sourceH - height) / 2
    fun coverage(x: Int, y: Int): Int {
        val i = start + ((y - top) * width + x - left) * channels
        if (channels == 1) return bytes[i].toInt() and 255
        if (alpha) return bytes[i + 3].toInt() and 255
        val r = bytes[i].toInt() and 255
        val g = bytes[i + 1].toInt() and 255
        val b = bytes[i + 2].toInt() and 255
        return 255 - (299 * r + 587 * g + 114 * b + 500) / 1000
    }
    if (sourceW == destW && sourceH == destH) {
        for (y in top until top + height) for (x in left until left + width) {
            mask[base + y * destW + x] = coverage(x, y).toByte()
        }
        return
    }
    // Average the covered area including transparent padding. 2048² * 255 fits in an Int.
    val area = sourceW * sourceH
    // Bound the work by actual source pixels even for a pipe mixing very wide and very tall frames.
    val ys = top * destH / sourceH..((top + height) * destH - 1) / sourceH
    val xs = left * destW / sourceW..((left + width) * destW - 1) / sourceW
    for (y in ys) for (x in xs) {
        val x0 = x * sourceW
        val y0 = y * sourceH
        var total = 0
        for (sy in maxOf(top, y0 / destH)..minOf(top + height - 1, (y0 + sourceH - 1) / destH)) {
            val dy = minOf(y0 + sourceH, (sy + 1) * destH) - maxOf(y0, sy * destH)
            for (sx in maxOf(left, x0 / destW)..minOf(left + width - 1, (x0 + sourceW - 1) / destW)) {
                val dx = minOf(x0 + sourceW, (sx + 1) * destW) - maxOf(x0, sx * destW)
                total += coverage(sx, sy) * dx * dy
            }
        }
        mask[base + y * destW + x] = ((total + area / 2) / area).toByte()
    }
}
