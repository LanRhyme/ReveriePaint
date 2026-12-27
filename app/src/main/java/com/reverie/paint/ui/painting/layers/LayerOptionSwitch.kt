/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.layers

import com.reverie.paint.studio.PaintingLayerToggle
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource

@Composable
internal fun OpToggle(
    resId: Int,
    text: String,
    on: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    PaintingLayerToggle(painterResource(resId), text, on, enabled, onClick)
}
