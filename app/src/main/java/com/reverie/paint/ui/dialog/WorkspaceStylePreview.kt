// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.dialog

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.reverie.paint.studio.PaintingLayoutPreview
import com.reverie.paint.R
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.QuickActionCatalog
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.ui.painting.studioActions
import com.reverie.paint.ui.theme.Theme

@Composable
internal fun WorkspaceStylePreview(
    mode: WorkspaceMode,
    config: FloatingUiConfig,
    leftHand: Boolean,
    modifier: Modifier,
) {
    val actions = when (mode) {
        WorkspaceMode.ATTACHED -> emptyList()
        WorkspaceMode.FLOATING -> config.topBarActionIds
        WorkspaceMode.STUDIO -> config.topBarActionIds.ifEmpty { studioActions }
    }
    val top = buildList {
        add(R.drawable.ic_undo)
        add(R.drawable.ic_redo)
        actions.take(16).forEach { add(QuickActionCatalog.resolveDefaultIconRes(it) ?: R.drawable.ic_plus) }
        add(R.drawable.ic_layers)
        add(R.drawable.ic_settings)
        add(R.drawable.ic_x)
    }.map { painterResource(it) }
    val tools = listOf(
        R.drawable.ic_brush, R.drawable.ic_eraser, R.drawable.ic_droplet,
        R.drawable.ic_fill, R.drawable.ic_lasso, R.drawable.ic_menu,
    ).map { painterResource(it) }
    PaintingLayoutPreview(mode, config, leftHand, top, tools, modifier, Theme.current.canvasBg)
}
