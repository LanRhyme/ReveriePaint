// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.maskCoverage
import javax.imageio.stream.ImageInputStream

internal class RevpMask(val pixels: IntArray, val defaultBlack: Boolean, val replaceable: Boolean)

/** Android infers the device default from the PNG. Mark only the masks where that loses information. */
internal fun needsRevpMaskDefault(
    pixels: IntArray, defaultBlack: Boolean, invalid: FileError = FileError.REVP_MASK,
): Boolean {
    var hasInk = false
    for (pixel in pixels) {
        val gray = pixel and 255
        if (pixel != (0xff000000.toInt() or (gray * 0x010101))) fail(invalid)
        if (gray != 255) hasInk = true
    }
    // A 1 × 1 PNG stands for a constant device in Android, including its padding.
    return hasInk != defaultBlack || pixels.size == 1 && hasInk && pixels[0] != 0xff000000.toInt()
}

/** Read raw ALPHA8 layer snapshots without converting grayscale through an sRGB color space. */
private inline fun ImageInputStream.readRevpSamples(
    width: Int, height: Int, explicitDefault: Boolean = false,
    sample: (x: Int, y: Int, alpha: Int, gray: Int, constant: Boolean) -> Unit,
): Boolean {
    var replaceable = checkPng(width, height)
    // Inspect the source layout before ImageIO can expand a palette or a low-bit-depth sample.
    seek(16) // PNG signature, IHDR length and tag
    val w = readInt()
    val h = readInt()
    val constant = w == 1 && h == 1
    valid(w == width && h == height || constant && !explicitDefault)
    supported(readUnsignedByte() == 8)
    val channels = when (readUnsignedByte()) {
        0 -> 1
        2 -> 3
        4 -> 2
        6 -> 4
        else -> fail(FileError.FEATURES)
    }
    // checkPng has validated chunk lengths and CRCs. A color key can disappear when metadata is ignored.
    seek(33) // first chunk after IHDR
    while (true) {
        val length = readInt()
        when (readInt()) {
            0x74524e53 -> fail(FileError.FEATURES) // tRNS
            0x49454e44 -> break // IEND
        }
        seek(streamPosition + length + 4)
    }
    seek(0)
    val image = readImage(this, true, w, h)
    val raster = image.raster
    valid(image.width == w && image.height == h)
    supported(!image.isAlphaPremultiplied && raster.numBands == channels)
    supported(raster.sampleModel.sampleSize.all { it == 8 })

    // Read raw samples. Converting a grayscale raster through getRGB changes coverage (128 becomes 188).
    val row = IntArray(w * channels)
    val hasAlpha = channels == 2 || channels == 4
    for (y in 0 until h) {
        raster.getPixels(0, y, w, 1, row)
        for (x in 0 until w) {
            val i = x * channels
            val alpha = if (hasAlpha) row[i + channels - 1] else 255
            val red = row[i]
            val green = if (channels >= 3) row[i + 1] else red
            val blue = if (channels >= 3) row[i + 2] else red
            val gray = if (alpha == 255 && red == green && green == blue) red else {
                // An explicit default is only defined for a full, opaque grayscale device.
                supported(!explicitDefault)
                // A normalized copy cannot reproduce the original PNG samples.
                replaceable = false
                maskCoverage(red, green, blue, alpha)
            }
            sample(x, y, alpha, gray, constant)
        }
    }
    return replaceable
}

/** A selection is bounded to the canvas. Transparent margins are unselected, even around solid white. */
internal fun ImageInputStream.readRevpSelection(width: Int, height: Int, legacy: Boolean = false): ByteArray {
    checkCanvas(width, height)
    val mask = ByteArray(width * height)
    readRevpSamples(width, height) { x, y, alpha, gray, constant ->
        // The old snapshot writer used 1×1 transparent for an empty device. Never turn it into Select All.
        if (legacy && constant) supported(mask.size == 1 && alpha != 0)
        // A uniform native device uses one pixel, with transparent standing for default 255.
        if (constant) mask.fill(if (alpha == 0) -1 else gray.toByte())
        else mask[y * width + x] = gray.toByte()
    }
    return mask
}

private fun nativeMaskSpan(first: Int, last: Int, size: Int): Int {
    val start = (first / 64) * 64
    // ReverieCoreIO.cpp nonTransparentBounds rounds the inclusive last pixel up to a tile
    // origin, then adds 63 to include that entire tile. Even pixel 63 reaches 127 before clipping.
    val end = minOf(size - 1, ((last + 63) / 64) * 64 + 63)
    return end - start + 1
}

/** Android's LayerPixelLoader reconstructs the transparency default beyond the canvas. */
internal fun ImageInputStream.readRevpMask(
    width: Int, height: Int, explicitBlack: Boolean?, legacy: Boolean = false,
): RevpMask {
    checkCanvas(width, height)
    val pixels = IntArray(width * height)
    if (legacy) {
        // Android's Layer-as-Mask used ordinary RGBA. The old snapshot writer emits a transparent
        // 1×1 for an empty layer. Transparent margins around sparse white panels must stay black.
        valid(explicitBlack == null)
        readRevpSamples(width, height) { x, y, alpha, gray, constant ->
            if (constant && pixels.size > 1) {
                supported(alpha == 0)
                pixels.fill(0xff000000.toInt())
            } else {
                pixels[y * width + x] = 0xff000000.toInt() or (gray * 0x010101)
            }
        }
        return RevpMask(pixels, defaultBlack = true, replaceable = false)
    }
    var left = width
    var right = -1
    var top = height
    var bottom = -1
    var whiteCount = 0
    var defaultValue: Int? = null
    val replaceable = readRevpSamples(width, height, explicitBlack != null) { x, y, alpha, gray, constant ->
        if (constant && explicitBlack == null) {
            val value = if (alpha == 0) 255 else gray
            supported(value == 0 || value == 255)
            defaultValue = value
            pixels.fill(if (value == 0) 0xff000000.toInt() else -1)
        } else {
            pixels[y * width + x] = 0xff000000.toInt() or (gray * 0x010101)
            if (alpha != 0) {
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = y
            }
            if (gray == 255) whiteCount++
        }
    }
    if (explicitBlack != null) return RevpMask(pixels, explicitBlack, replaceable)
    if (defaultValue != null) return RevpMask(pixels, defaultBlack = defaultValue == 0, replaceable = replaceable)
    // Transparent pixels inside Android's tile-aligned bounds count as black, including margins.
    val allWhite = whiteCount > 0 &&
        whiteCount == nativeMaskSpan(left, right, width) * nativeMaskSpan(top, bottom, height)
    if (allWhite && whiteCount < pixels.size) pixels.fill(-1)
    return RevpMask(pixels, defaultBlack = !allWhite, replaceable = replaceable)
}
