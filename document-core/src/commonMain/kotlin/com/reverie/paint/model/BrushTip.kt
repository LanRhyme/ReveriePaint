// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** A bundled, engine-loadable tip basename. Never resolve a path supplied by a saved brush edit. */
fun isBrushTipAsset(name: String): Boolean =
    name.length in 5..255 && name.none { it.isISOControl() || it == '/' || it == '\\' } &&
        (name.endsWith(".png") || name.endsWith(".gbr") || name.endsWith(".gih") || name.endsWith(".svg"))

fun brushTipDisplayName(asset: String): String =
    asset.substringBeforeLast('.').replace("A_", "").replace("Z_", "").replace("P_", "")
        .replace("M_", "").replace('_', ' ')

/** GIMP brush previews. Android uses the first frame and inverted grayscale alpha. */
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
    val (start, width, height, channels) = bytes.gbrFrameAt(offset, strict = false) ?: return null
    fun channel(i: Int) = bytes[i].toInt() and 255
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
    // A leading gap is meaningful in a stroke but gives an empty swatch in the portable picker.
    if (pipe && grayscaleAsMask && argb.all { it ushr 24 == 0 }) {
        val sequence = decodeBrushPipe(bytes, maxEdge.coerceAtMost(512)) ?: return null
        val area = sequence.width * sequence.height
        val base = sequence.mask.indexOfFirst { it != 0.toByte() } / area * area
        return BrushPatternPixels(sequence.width, sequence.height, IntArray(area) {
            sequence.mask[base + it].toInt() shl 24
        })
    }
    return BrushPatternPixels(w, h, argb)
}

internal data class GbrFrame(
    val start: Int, val width: Int, val height: Int, val channels: Int, val spacingPercent: Int,
) {
    val end get() = start + width * height * channels
}

/** Legacy thumbnails tolerate missing names. Imported pipes must validate every complete GBR record. */
internal fun ByteArray.gbrFrameAt(offset: Int, strict: Boolean): GbrFrame? {
    if (offset !in 0..(size - 20)) return null
    fun channel(i: Int) = this[i].toInt() and 255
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
    if (header !in 20..(size - offset)) return null
    if (version != 1 && (version != 2 || header < 28 || word(20) != 0x47494d50)) return null
    val start = offset + header
    if ((size - start) / channels < width * height) return null
    if (strict) {
        if (version == 1 && channels != 1 || version == 2 && word(24) !in 1..1000) return null
        val prefix = if (version == 1) 20 else 28
        if (header - prefix !in 1..4096 || this[start - 1] != 0.toByte()) return null
        if ((offset + prefix until start - 1).any { this[it] == 0.toByte() }) return null
        try {
            decodeToString(offset + prefix, start - 1, throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            return null
        }
    }
    return GbrFrame(start, width, height, channels, if (version == 2) word(24) else 25)
}
