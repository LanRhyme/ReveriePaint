// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.model.workspace.WorkspaceMode
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** Keep an existing adjustment's parameters only when reopening that same filter. */
internal fun StudioDocument.filterPlan(filter: LayerAdjustment, index: Int? = active): PixelFilterPlan {
    val node = index?.let { layers.getOrNull(it)?.node }
    if (node?.adjustment == true && LayerAdjustment.decode(node.argument) == filter) {
        return PixelFilterPlan(node.argument, node.mapping)
    }
    return PixelFilterPlan(filter.encode(), LayerMapping.defaultFor(filter))
}
@Composable
fun StudioPixelFilterDialog(
    state: StudioState, preview: ImageBitmap?,
    request: (PixelFilterPreview) -> Unit, apply: (PixelFilterPlan) -> Unit, dismiss: () -> Unit,
    entry: Command = Command.Filters, initial: PixelFilterPlan? = null,
    targets: List<Int> = state.filterTargets(),
) {
    fun planFor(filter: LayerAdjustment) = state.document.filterPlan(filter, targets.singleOrNull())
    var chosen by remember(entry, initial, targets) {
        mutableStateOf(initial ?: entry.filter?.let(::planFor))
    }
    val plan = chosen
    if (plan != null) {
        StudioFilterEditor(state, plan, preview, request, apply, dismiss)
        return
    }
    StudioRailPopup(dismiss) { modifier ->
        BoxWithConstraints(modifier.fillMaxSize()) {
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
                    available = desktopFilters.keys, initialCategoryId = entry.category,
                    onBack = dismiss,
                    onSelectFilter = { id, _ ->
                        chosen = planFor(desktopFilters.getValue(id))
                    },
                )
            }
        }
    }
}
