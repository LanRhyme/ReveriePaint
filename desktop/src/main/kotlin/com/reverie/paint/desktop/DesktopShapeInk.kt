// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.skiaCanvas
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.StudioShapeInk

/** Engine thread. Reuse one strip of Skia pixels for the entire commit, independent of canvas height. */
internal fun StudioShapeInk.stamp(): Boolean {
    val rect = bounds
    if (rect.isEmpty) return false
    var image: ImageBitmap? = null
    var canvas: Canvas? = null
    var buffer = IntArray(0)
    return try {
        Core.stampShape(rect.left, rect.top, rect.width, rect.height) { first, rows ->
            val bitmap = image ?: ImageBitmap(rect.width, rows).also {
                image = it
                canvas = Canvas(it)
                buffer = IntArray(rect.width * rows)
            }
            val target = checkNotNull(canvas)
            target.skiaCanvas.clear(0)
            target.save()
            target.translate(-rect.left.toFloat(), -(rect.top + first).toFloat())
            draw(target)
            target.restore()
            bitmap.readPixels(buffer, height = rows)
            buffer
        }
    } finally {
        canvas?.skiaCanvas?.close()
        image?.asSkiaBitmap()?.close()
    }
}
