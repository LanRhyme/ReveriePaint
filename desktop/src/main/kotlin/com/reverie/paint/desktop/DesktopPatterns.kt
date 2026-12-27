// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.files.readImage
import com.reverie.paint.desktop.files.thumbnail
import com.reverie.paint.model.decodeBrushPattern
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import java.awt.image.BufferedImage
import java.io.IOException
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val PREVIEW_EDGE = 192

/** Only allow assets in the validated Krita bundle. No files or engine calls on the event thread. */
internal suspend fun desktopPatternThumbnail(filename: String): ImageBitmap? = withContext(Dispatchers.IO) {
    builtinPattern(filename, PREVIEW_EDGE)
}

internal fun builtinPattern(filename: String, edge: Int = IMPORT_PATTERN_EDGE): ImageBitmap? =
    bundledPatternImage(filename, edge)?.toComposeImageBitmap()

internal fun bundledPatternImage(filename: String, edge: Int): BufferedImage? {
    if (filename !in DesktopNativeLibrary.patterns) return null
    val path = "/krita/patterns/$filename"
    return try {
        DesktopNativeLibrary::class.java.getResourceAsStream(path)?.use { stream ->
            if (filename.endsWith(".pat")) {
                val pattern = decodeBrushPattern(stream.readBytes(), edge) ?: return@use null
                BufferedImage(pattern.width, pattern.height, BufferedImage.TYPE_INT_ARGB).apply {
                    setRGB(0, 0, width, height, pattern.argb, 0, width)
                }
            } else {
                MemoryCacheImageInputStream(stream).use {
                    readImage(it, png = filename.endsWith(".png", true), maxWidth = 4096, maxHeight = 4096)
                        .thumbnail(edge)
                }
            }
        }
    } catch (_: IOException) {
        null
    }
}
