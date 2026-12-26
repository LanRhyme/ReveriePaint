// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.skiaCanvas
import org.jetbrains.skia.ClipMode

internal actual fun Canvas.clipDisplayTile(bounds: Rect) {
    skiaCanvas.clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom, ClipMode.INTERSECT, false)
}
