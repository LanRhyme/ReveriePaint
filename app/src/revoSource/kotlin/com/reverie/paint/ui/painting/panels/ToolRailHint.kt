/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import androidx.compose.runtime.Composable
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTooltipPlacement
import top.reverienook.revo.ui.RevoTooltipPopup

@Composable
internal fun ToolRailHint(
    visible: Boolean,
    text: String,
    horizontal: Boolean,
    leftHand: Boolean,
    opacity: Float,
    onClick: (() -> Unit)?,
) {
    val placement = when {
        horizontal -> RevoTooltipPlacement.Above
        leftHand -> RevoTooltipPlacement.Start
        else -> RevoTooltipPlacement.End
    }
    RevoTooltipPopup(
        visible, text, placement,
        containerColor = RevoTheme.colors.panel.copy(alpha = opacity),
        onClick = onClick,
    )
}
