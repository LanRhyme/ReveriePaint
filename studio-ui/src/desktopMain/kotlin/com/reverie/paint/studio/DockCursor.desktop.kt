// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.pointer.PointerIcon
import java.awt.Cursor
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage

/** Matches the resize axes on both Windows and Linux. */
val DesktopDockCursors = DockCursors(
    move = PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)),
    horizontal = PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)),
    vertical = PointerIcon(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR)),
    resize = PointerIcon(Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR)),
    hidden = brushCursor(),
)

/** Keep a usable system pointer on window systems without custom cursor support. */
private fun brushCursor(): PointerIcon {
    if (GraphicsEnvironment.isHeadless()) return PointerIcon.Default
    return try {
        val toolkit = Toolkit.getDefaultToolkit()
        val size = toolkit.getBestCursorSize(16, 16)
        if (size.width <= 0 || size.height <= 0) return PointerIcon.Default
        val image = BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB)
        PointerIcon(toolkit.createCustomCursor(image, Point(), "brush"))
    } catch (_: Exception) {
        PointerIcon.Default
    }
}
