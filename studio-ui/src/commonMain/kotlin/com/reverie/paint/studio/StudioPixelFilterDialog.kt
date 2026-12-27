// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.model.workspace.WorkspaceMode
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** The library and editor share the adjustment-layer controls, but never insert or edit a node. */
@Composable
fun StudioPixelFilterDialog(
    state: StudioState, preview: ImageBitmap?,
    request: (PixelFilterPreview) -> Unit, apply: (PixelFilterPlan) -> Unit, dismiss: () -> Unit,
) {
    var chosen by remember { mutableStateOf<PixelFilterPlan?>(null) }
    val initial = chosen
    if (initial != null) {
        StudioFilterEditor(state, initial, preview, request, apply, dismiss)
        return
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val style = state.style
            val popup = PaintingPopup.Layers
            val (anchor, padding) = popup.placement(
                style.floating.takeIf { style.mode == WorkspaceMode.FLOATING }, style.leftHand,
            )
            Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClick = dismiss))
            Box(
                Modifier.align(anchor).then(padding).width(popup.width).heightIn(max = maxHeight * .75f)
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.panel))
                    .background(RevoTheme.colors.panel.copy(alpha = state.appearance.panels.floatingOpacity)),
            ) {
                PaintingFilterLibrary(
                    available = state.supportedFilters.keys,
                    onBack = dismiss,
                    onSelectFilter = { id, _ ->
                        val filter = state.supportedFilters.getValue(id)
                        chosen = PixelFilterPlan(filter.encode(), LayerMapping.defaultFor(filter))
                    },
                )
            }
        }
    }
}
