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
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.WorkspaceMode
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

// Android's HSV and HSL editors share hue, saturation, brightness and contrast.
private val LayerAdjustment.usesHueControls get() = this == LayerAdjustment.Hsv || this == LayerAdjustment.Hsl

internal fun StudioDocument.filterPlan(filter: LayerAdjustment, index: Int? = active): PixelFilterPlan {
    val node = index?.let { layers.getOrNull(it)?.node }
    if (node?.adjustment == true) {
        val current = LayerAdjustment.decode(node.argument)
        if (current == filter) return PixelFilterPlan(node.argument, node.mapping)
        if (current?.usesHueControls == true && filter.usesHueControls) {
            return PixelFilterPlan(filter.encode(current.values(node.argument)))
        }
    }
    return PixelFilterPlan(filter.encode(), LayerMapping.defaultFor(filter))
}

/** The preview and all subsequent edits use the same layer snapshot, even after a library search. */
class StudioCanvasFilter(
    private val document: StudioDocument,
    private val targets: List<Int>,
    preview: () -> ImageBitmap?,
    internal val request: (PixelFilterPreview) -> Unit,
    internal val apply: (PixelFilterPlan) -> Unit,
    internal val dismiss: () -> Unit,
    internal val entry: Command = Command.Filters,
    initial: PixelFilterPlan? = null,
) : StudioCanvasEdit(preview) {
    internal val targetCount get() = targets.size

    internal fun layerReturn(current: StudioDocument): FilterLayerReturn? {
        if (current != document || targets.isEmpty()) return null
        // Several detail actions (clear, flip and duplicate) operate on the active layer.
        // A group can have a single paint target without that child being active.
        val detail = current.current?.id?.takeIf { targets.singleOrNull() == current.active }
        return FilterLayerReturn(detail)
    }

    private fun planFor(filter: LayerAdjustment) = document.filterPlan(filter, targets.singleOrNull())

    internal var plan by mutableStateOf(initial ?: entry.filter?.let(::planFor))
        private set

    internal fun select(filter: LayerAdjustment) {
        plan = planFor(filter)
    }

    companion object {
        fun layer(
            document: StudioDocument, index: Int, preview: () -> ImageBitmap?,
            request: (LayerFilterPreview) -> Unit, apply: (LayerEdit.Node) -> Unit, dismiss: () -> Unit,
        ): StudioCanvasFilter {
            val node = document.layers[index].node
            require(node.adjustment)
            fun PixelFilterPlan.layerEdit() = LayerEdit.Node(index, NodeAction.SetAdjustment, value, mapping = mapping)
            return StudioCanvasFilter(
                document, listOf(index), preview,
                request = { request(LayerFilterPreview(it.filter.layerEdit(), it.original)) },
                apply = { apply(it.layerEdit()) }, dismiss = dismiss,
                initial = PixelFilterPlan(node.argument, node.mapping),
            )
        }
    }
}

internal class FilterLayerReturn(val detailId: Long?)

@Composable
internal fun CanvasFilterOverlay(
    state: StudioState, editor: StudioCanvasFilter, modifier: Modifier = Modifier,
    onBack: () -> Unit = editor.dismiss,
) {
    val plan = editor.plan
    if (plan != null) {
        // Browsing the library leaves the caller intact. Entering the HUD closes even a pinned
        // layer popup, while Studio's dock and other pinned panels retain their layout.
        LaunchedEffect(editor) {
            if (!state.studio) state.showPanel(DockItem.LAYERS, false)
        }
        StudioFilterEditor(state, plan, editor.request, editor.apply, editor.dismiss, modifier)
        return
    }
    FilterLayerPopup(state, editor.dismiss) {
        PaintingFilterLibrary(
            available = desktopFilters.keys, initialCategoryId = editor.entry.category,
            count = editor.targetCount, onBack = onBack,
            onSelectFilter = { id, _ -> editor.select(desktopFilters.getValue(id)) },
        )
    }
}

@Composable
internal fun FilterLayerPopup(state: StudioState, dismiss: () -> Unit, content: @Composable () -> Unit) {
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
                content()
            }
        }
    }
}
