// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.PickerAfterAction
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun StudioPickerPanel(state: StudioState) {
    val sampling = state.sampling
    val visible = state.tool == StudioTool.Picker && !state.quickShape.active && !state.typography.active
    StudioToolPanel(
        state, { sampling.pickerOffset }, { sampling.pickerOffset = it }, visible, ToolPanelSlide.Picker,
    ) {
        // The dropdown owns a separate popup window. Close it as soon as the panel starts leaving.
        key(visible) {
            PaintingPickerPanel(
                sampling.picker, { sampling.picker = it },
                sampling.after ?: PickerAfterAction.defaultFor(temporary = false), { sampling.after = it },
            )
        }
    }
}

@Composable
internal fun StudioEncloseFillPanel(state: StudioState) {
    val sampling = state.sampling
    StudioToolPanel(state, { sampling.encloseOffset }, { sampling.encloseOffset = it }) {
        PaintingEncloseFillPanel(sampling.enclose, { sampling.enclose = it }, state.color.toArgb())
    }
}

@Composable
internal fun StudioFillPanel(state: StudioState) {
    val sampling = state.sampling
    var open by remember { mutableStateOf(false) }
    val library = sampling.patterns
    if (open && library != null) {
        PaintingFillPatternPicker(
            library = library, onSelect = { sampling.pattern = it }, onDismiss = { open = false },
            onUseColor = { sampling.pattern = null },
        )
    }
    val composites = remember(state.layerBlendModes) { state.layerBlendModes.map { it.id }.toSet() }
    StudioToolPanel(state, { sampling.fillOffset }, { sampling.fillOffset = it }) {
        PaintingFillPanel(
            sampling.fill, { sampling.fill = it }, sampling.pattern != null,
            onPatterns = if (library != null) ({ open = true }) else null, supportedComposites = composites,
        )
    }
}

@Composable
internal fun BoxScope.StudioSamplingHud(state: StudioState) {
    val style = state.style
    val top = remember(style) { style.floating.toolPanelTopPadding(style.mode == WorkspaceMode.FLOATING) }
    val anchor = Modifier.align(Alignment.TopCenter).padding(top = top)
    val sampling = state.sampling
    if (state.tool.colorSelects || state.tool == StudioTool.Fill) {
        val options = if (state.tool == StudioTool.Fill) sampling.fill.tolerance else state.selectionOptions.tolerance
        PaintingToleranceHud(
            state.toleranceDrag.visible, options, modifier = anchor,
            fillLabel = if (state.tool == StudioTool.Fill) stringResource(Res.string.fill_tolerance) else null,
        )
    }
    val message = when (val title = sampling.notice) {
        null -> null
        Res.string.layer_reference_set -> stringResource(title, sampling.layerName)
        else -> stringResource(title)
    }
    PaintingActionToast(
        message, Res.drawable.ic_reference, sampling.serial, onTimeout = { sampling.notice = null },
        painter = { painterResource(it) }, modifier = anchor,
    )
}
