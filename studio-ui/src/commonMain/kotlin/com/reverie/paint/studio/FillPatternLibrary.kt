// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.PatternScale

data class FillPatternEntry(val id: String, val name: String, val deletable: Boolean = true)

/**
 * Hosts keep files, permissions and image codecs outside composition. They dispatch blocking operations
 * off the UI thread. A cancelled file chooser returns null. A load failure throws instead.
 */
class FillPatternLibrary<T : Any>(
    val list: suspend () -> List<FillPatternEntry>,
    val thumbnail: suspend (String) -> ImageBitmap?,
    val load: suspend (String) -> T,
    val preview: suspend (T) -> ImageBitmap,
    val scaled: suspend (T, Float, Boolean) -> T,
    val delete: (suspend (String) -> Boolean)? = null,
    val importPattern: (suspend () -> T?)? = null,
)

/** Preserve source pixels, transparency and aspect ratio. Smoothing is an explicit choice for each use. */
fun scaledFillPattern(source: ImageBitmap, percent: Float, smooth: Boolean): ImageBitmap {
    val (width, height) = PatternScale.size(source.width, source.height, percent)
    if (width == source.width && height == source.height) return source
    val resized = ImageBitmap(width, height)
    val paint = Paint().apply {
        filterQuality = if (smooth) FilterQuality.Low else FilterQuality.None
    }
    Canvas(resized).drawImageRect(
        source, IntOffset.Zero, IntSize(source.width, source.height), IntOffset.Zero, IntSize(width, height), paint,
    )
    return resized
}
