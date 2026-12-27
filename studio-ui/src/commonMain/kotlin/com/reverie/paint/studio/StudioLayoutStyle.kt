// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.workspace.WorkspaceMode

/** Presets and dock imports edit the studio tree only. The two canvas layouts keep their own options. */
data class StudioLayoutStyle(
    val mode: WorkspaceMode = WorkspaceMode.STUDIO,
    val leftHand: Boolean = false,
    val floating: FloatingUiConfig = FloatingUiConfig(),
    val status: Boolean = false,
    val pinnedTools: List<String> = defaultToolPins,
    val panelPinning: Boolean = false,
) {
    fun selectMode(next: WorkspaceMode) = copy(
        mode = next,
        floating = floating.copy(enabled = next.legacyFloating(floating.enabled)),
    )

    fun resetFloating() = copy(floating = FloatingUiConfig(enabled = floating.enabled))
}
