// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.nativeCanvas

internal actual fun Canvas.clipDisplayTile(bounds: Rect) {
    nativeCanvas.clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom)
}

internal actual fun DisplayTile.linearSamplingPaint(): Paint? = null
