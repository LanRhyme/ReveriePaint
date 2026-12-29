// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import javax.imageio.stream.ImageInputStream

internal class RevpMask(val pixels: IntArray, val defaultBlack: Boolean)

/** Android's LayerPixelLoader restores an A8 device. The PNG also determines coverage outside the canvas. */
internal fun ImageInputStream.readRevpMask(width: Int, height: Int): RevpMask {
    checkCanvas(width, height)
    checkPng()
    // Inspect the source layout before ImageIO can expand a palette or a low-bit-depth sample.
    seek(16) // PNG signature, IHDR length and tag
    val w = readInt()
    val h = readInt()
    val constant = w == 1 && h == 1
    valid(constant || w == width && h == height)
    supported(readUnsignedByte() == 8)
    val channels = when (readUnsignedByte()) {
        0 -> 1
        2 -> 3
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
    val pixels = IntArray(width * height)
    var defaultBlack = false
    for (y in 0 until h) {
        raster.getPixels(0, y, w, 1, row)
        for (x in 0 until w) {
            val i = x * channels
            val alpha = if (channels == 4) row[i + 3] else 255
            if (constant && alpha == 0) {
                pixels.fill(-1)
                return RevpMask(pixels, defaultBlack = false)
            }
            val gray = row[i]
            supported(alpha == 255 && (channels == 1 || gray == row[i + 1] && gray == row[i + 2]))
            val pixel = 0xff000000.toInt() or (gray * 0x010101)
            if (constant) {
                // A one-pixel PNG sets the device default itself. Desktop can represent only black or white.
                supported(gray == 0 || gray == 255)
                pixels.fill(pixel)
                return RevpMask(pixels, defaultBlack = gray == 0)
            }
            pixels[y * w + x] = pixel
            // The native loader clears to black and restores a white default only for an all-white image.
            if (gray != 255) defaultBlack = true
        }
    }
    return RevpMask(pixels, defaultBlack)
}
