// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerEvent

internal actual val KeyEvent.temporaryToolTime: Long? get() = awtEventOrNull?.`when`

internal actual val PointerEvent.canvasClickCount: Int
    get() = (nativeEvent as? java.awt.event.MouseEvent)?.clickCount ?: 0
