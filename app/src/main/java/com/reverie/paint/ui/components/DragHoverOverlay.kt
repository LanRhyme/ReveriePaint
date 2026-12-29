/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.reverie.paint.studio.home.ExternalDropOverlay
import com.reverie.paint.ui.theme.Morandi

@Composable
fun DragHoverOverlay(
    visible: Boolean,
    hint: String,
    modifier: Modifier = Modifier,
) {
    ExternalDropOverlay(visible, hint, modifier, Morandi.accent, Morandi.panel, Morandi.hairline, Morandi.text)
}
