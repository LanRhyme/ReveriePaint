// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/** Keep the document visible at its actual brightness while picking tools and filters. */
@Composable
internal fun StudioRailPopup(dismiss: () -> Unit, content: @Composable (Modifier) -> Unit) {
    Popup(RailWindowOrigin, dismiss, PopupProperties(focusable = true)) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(focus) { focus.requestFocus() }
        content(
            // Search fields handle Escape before the surrounding panel closes.
            Modifier.onKeyEvent {
                if (it.key != Key.Escape || it.type != KeyEventType.KeyDown) false else {
                    dismiss()
                    true
                }
            }.focusRequester(focus).focusable(),
        )
    }
}

// The panel computes its own screen-relative rail insets, independent of rail scale and lane count.
private object RailWindowOrigin : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ) = IntOffset.Zero
}
