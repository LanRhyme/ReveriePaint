// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.KeyEvent

// Android measures temporary tool holds at dispatch, like PaintViewModelShortcuts.
internal actual val KeyEvent.temporaryToolTime: Long? get() = null
