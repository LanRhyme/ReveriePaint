// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** A bundled, engine-loadable tip basename. Never resolve a path supplied by a saved brush edit. */
fun isBrushTipAsset(name: String): Boolean =
    name.length in 5..255 && name.none { it.isISOControl() || it == '/' || it == '\\' } &&
        (name.endsWith(".png") || name.endsWith(".gbr") || name.endsWith(".gih") || name.endsWith(".svg"))

fun brushTipDisplayName(asset: String): String =
    asset.substringBeforeLast('.').replace("A_", "").replace("Z_", "").replace("P_", "")
        .replace("M_", "").replace('_', ' ')

/** GIMP brushes and the first frame of an animated pipe. Grayscale tips use inverted alpha on Android. */
fun decodeBrushTip(
    bytes: ByteArray, pipe: Boolean, maxEdge: Int, grayscaleAsMask: Boolean = false,
): BrushPatternPixels? {
    if (maxEdge < 1) return null
    var offset = 0
    if (pipe) {
        // GIH stores two newline-terminated text records, then concatenated GBR frames.
        repeat(2) {
            while (offset < bytes.size && bytes[offset] != 10.toByte()) offset++
            if (offset >= bytes.size) return null
            offset++
        }
    }
    if (bytes.size - offset < 20) return null
    fun channel(i: Int) = bytes[i].toInt() and 255
    fun word(i: Int): Int {
        val j = offset + i
        return (channel(j) shl 24) or (channel(j + 1) shl 16) or (channel(j + 2) shl 8) or channel(j + 3)
    }
    val header = word(0)
    val version = word(4)
    val width = word(8)
    val height = word(12)
    val channels = word(16)
    if (width !in 1..2048 || height !in 1..2048 || (channels != 1 && channels != 4)) return null
    if (header !in 20..(bytes.size - offset)) return null
    if (version != 1 && (version != 2 || header < 28 || word(20) != 0x47494d50)) return null
    val start = offset + header
    if ((bytes.size - start) / channels < width * height) return null
    val step = 1 + (maxOf(width, height) - 1) / maxEdge
    val w = (width + step - 1) / step
    val h = (height + step - 1) / step
    val argb = IntArray(w * h)
    for (y in 0 until h) {
        var i = start + y * step * width * channels
        for (x in 0 until w) {
            argb[y * w + x] = if (channels == 1) {
                // A grayscale GBR stores coverage directly. Keep the white, inverted Android preview as default.
                if (grayscaleAsMask) channel(i) shl 24 else ((255 - channel(i)) shl 24) or 0x00ffffff
            } else {
                (channel(i + 3) shl 24) or (channel(i) shl 16) or (channel(i + 1) shl 8) or channel(i + 2)
            }
            i += step * channels
        }
    }
    return BrushPatternPixels(w, h, argb)
}
