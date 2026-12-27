// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.PickerAfterAction
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun PaintingPickerPanel(
    sample: Int,
    onSample: (Int) -> Unit,
    after: PickerAfterAction,
    onAfter: (PickerAfterAction) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PaintingSampleLayerMenu(sample, onSample)
        PaintingToolBubbleDropdown(
            iconPainter = { painterResource(it) },
            items = listOf(
                PaintingToolItem(
                    PickerAfterAction.CONTINUE, Res.drawable.ic_picker, stringResource(Res.string.picker_continue),
                ),
                PaintingToolItem(
                    PickerAfterAction.PREVIOUS, Res.drawable.ic_last_tool,
                    stringResource(Res.string.picker_return_previous),
                ),
                PaintingToolItem(
                    PickerAfterAction.BRUSH, Res.drawable.ic_brush, stringResource(Res.string.picker_return_brush),
                ),
            ),
            selected = after, onSelect = onAfter, active = true,
        )
    }
}

@Composable
fun PaintingReferenceLayerToggle(marked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    PaintingLayerToggle(
        painterResource(Res.drawable.ic_reference), stringResource(Res.string.layer_op_reference),
        marked, enabled, onToggle,
    )
}
