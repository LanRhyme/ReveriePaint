// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.skiaPaint
import org.jetbrains.skia.ClipMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.SamplingMode

internal actual fun Canvas.clipDisplayTile(bounds: Rect) {
    skiaCanvas.clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom, ClipMode.INTERSECT, false)
}

/** Keep the original texel grid and bilinear sampling, including the one-pixel neighbor border. */
internal actual fun DisplayTile.linearSamplingPaint(): Paint? {
    linearPaint?.let { return it }
    val translation = Matrix33.makeTranslate(origin.x.toFloat(), origin.y.toFloat())
    return bitmap.asSkiaBitmap().makeShader(
        FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, translation,
    ).use { shader ->
        Paint().also { paint ->
            // SkPaint retains the native shader. Neither view needs a fresh image or shader per draw.
            paint.skiaPaint.shader = shader
            linearPaint = paint
        }
    }
}

/** The frame owner retires both views' shared paint under the draw lock. Recorded pictures retain their own copy. */
fun DisplayTile.releaseSamplingPaint() {
    linearPaint?.skiaPaint?.close()
    linearPaint = null
}
