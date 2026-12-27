// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal actual fun planeImage(side: Int, argb: IntArray, transparent: Boolean): ImageBitmap {
    val pixels = ByteBuffer.allocate(argb.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    val buffer = pixels.asIntBuffer()
    if (transparent) {
        for (pixel in argb) {
            val alpha = pixel ushr 24
            buffer.put(when (alpha) {
                255 -> pixel
                0 -> 0
                else -> {
                    val r = ((pixel ushr 16 and 255) * alpha + 127) / 255
                    val g = ((pixel ushr 8 and 255) * alpha + 127) / 255
                    val b = ((pixel and 255) * alpha + 127) / 255
                    (alpha shl 24) or (r shl 16) or (g shl 8) or b
                }
            })
        }
    } else buffer.put(argb)
    val bitmap = Bitmap()
    val alpha = if (transparent) ColorAlphaType.PREMUL else ColorAlphaType.OPAQUE
    val info = ImageInfo(side, side, ColorType.BGRA_8888, alpha)
    check(bitmap.installPixels(info, pixels.array(), side * 4))
    bitmap.setImmutable()
    return bitmap.asComposeImageBitmap()
}
