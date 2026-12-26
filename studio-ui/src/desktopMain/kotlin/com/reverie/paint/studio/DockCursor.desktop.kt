// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.pointer.PointerIcon
import java.awt.Cursor

/** Matches the resize axes on both Windows and Linux. */
val DesktopDockCursors = DockCursors(
    move = PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)),
    horizontal = PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)),
    vertical = PointerIcon(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR)),
    resize = PointerIcon(Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR)),
)
