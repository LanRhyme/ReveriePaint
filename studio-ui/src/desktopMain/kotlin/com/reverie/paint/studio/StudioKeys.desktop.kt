// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.key.KeyEvent

internal actual val KeyEvent.temporaryToolTime: Long? get() = awtEventOrNull?.`when`
