// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Match Android image import and keep texture previews within the same per-tip budget. */
const val IMPORT_PATTERN_EDGE = 2048

/** Straight-alpha ARGB for Android Bitmap and desktop BufferedImage. */
class BrushPatternPixels internal constructor(val width: Int, val height: Int, val argb: IntArray)

/** Decode a GIMP v1 pattern directly at thumbnail resolution, including grayscale with alpha. */
fun decodeBrushPattern(bytes: ByteArray, maxEdge: Int): BrushPatternPixels? {
    if (bytes.size < 24 || maxEdge < 1) return null
    fun channel(i: Int) = bytes[i].toInt() and 255
    fun intAt(i: Int) = (channel(i) shl 24) or (channel(i + 1) shl 16) or (channel(i + 2) shl 8) or channel(i + 3)

    val offset = intAt(0)
    if (offset !in 24..bytes.size || intAt(4) != 1 || intAt(20) != 0x47504154) return null // GPAT
    val width = intAt(8)
    val height = intAt(12)
    val channels = intAt(16)
    if (width !in 1..4096 || height !in 1..4096 || channels !in 1..4) return null
    if (width * height > (bytes.size - offset) / channels) return null

    val step = 1 + (maxOf(width, height) - 1) / maxEdge
    val w = (width + step - 1) / step
    val h = (height + step - 1) / step
    val pixels = IntArray(w * h)
    for (y in 0 until h) {
        var src = offset + y * step * width * channels
        for (x in 0 until w) {
            val r = channel(src)
            val g = if (channels >= 3) channel(src + 1) else r
            val b = if (channels >= 3) channel(src + 2) else r
            val a = if (channels == 2 || channels == 4) channel(src + channels - 1) else 255
            pixels[y * w + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            src += step * channels
        }
    }
    return BrushPatternPixels(w, h, pixels)
}
