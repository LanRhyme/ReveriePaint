// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.files.readImage
import com.reverie.paint.desktop.files.thumbnail
import com.reverie.paint.model.decodeBrushTip
import java.awt.image.BufferedImage
import java.io.IOException
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Data
import org.jetbrains.skia.Surface
import org.jetbrains.skia.svg.SVGDOM
import org.jetbrains.skia.svg.SVGLength

private const val TIP_EDGE = 192

internal suspend fun desktopMaskTipThumbnail(filename: String): ImageBitmap? = withContext(Dispatchers.IO) {
    bundledTipImage(filename, TIP_EDGE)?.toComposeImageBitmap()
}

internal fun bundledTipImage(filename: String, edge: Int): BufferedImage? {
    if (filename !in DesktopNativeLibrary.maskTips) return null
    return try {
        DesktopNativeLibrary::class.java.getResourceAsStream("/krita/brushes/$filename")?.use { stream ->
            if (filename.endsWith(".svg")) return@use bundledSvgTip(stream.readBytes(), edge)
            if (filename.endsWith(".png")) {
                MemoryCacheImageInputStream(stream).use {
                    readImage(it, png = true, maxWidth = 4096, maxHeight = 4096).thumbnail(edge)
                }
            } else {
                val tip = decodeBrushTip(
                    stream.readBytes(), filename.endsWith(".gih"), edge,
                    grayscaleAsMask = DesktopNativeLibrary.maskTipDirectory == null,
                ) ?: return@use null
                BufferedImage(tip.width, tip.height, BufferedImage.TYPE_INT_ARGB).apply {
                    setRGB(0, 0, width, height, tip.argb, 0, width)
                }
            }
        }
    } catch (_: IOException) {
        null
    }
}

// The three SVGs shipped in the Krita brush set have square viewBoxes and different physical units.
// Constrain their render surfaces to the same preview limit as raster tips. Never load user SVGs.
private fun bundledSvgTip(bytes: ByteArray, edge: Int): BufferedImage? = Data.makeFromBytes(bytes).use { data ->
    SVGDOM(data).use { svg ->
        val root = svg.root ?: return null
        root.width = SVGLength(edge.toFloat())
        root.height = SVGLength(edge.toFloat())
        Surface.makeRasterN32Premul(edge, edge).use { surface ->
            svg.render(surface.canvas)
            surface.makeImageSnapshot().use { it.toComposeImageBitmap().toAwtImage() }
        }
    }
}
