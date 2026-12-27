// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.files.readImage
import com.reverie.paint.desktop.files.thumbnail
import com.reverie.paint.model.decodeBrushPattern
import java.awt.image.BufferedImage
import java.io.IOException
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val PREVIEW_EDGE = 192

/** Only allow assets in the validated Krita bundle. No files or engine calls on the event thread. */
internal suspend fun desktopPatternThumbnail(filename: String): ImageBitmap? = withContext(Dispatchers.IO) {
    if (filename !in DesktopNativeLibrary.patterns) return@withContext null
    val path = "/krita/patterns/$filename"
    try {
        DesktopNativeLibrary::class.java.getResourceAsStream(path)?.use { stream ->
            val image = if (filename.endsWith(".pat")) {
                val pattern = decodeBrushPattern(stream.readBytes(), PREVIEW_EDGE) ?: return@use null
                BufferedImage(pattern.width, pattern.height, BufferedImage.TYPE_INT_ARGB).apply {
                    setRGB(0, 0, width, height, pattern.argb, 0, width)
                }
            } else {
                MemoryCacheImageInputStream(stream).use {
                    readImage(it, png = true, maxWidth = 4096, maxHeight = 4096).thumbnail(PREVIEW_EDGE)
                }
            }
            image.toComposeImageBitmap()
        }
    } catch (_: IOException) {
        null
    }
}
