// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerEvent

// Android measures temporary tool holds at dispatch, like PaintViewModelShortcuts.
internal actual val KeyEvent.temporaryToolTime: Long? get() = null

internal actual val PointerEvent.canvasClickCount: Int
    get() = 0
