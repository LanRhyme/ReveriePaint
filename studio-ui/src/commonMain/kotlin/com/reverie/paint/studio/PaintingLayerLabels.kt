// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** Krita color-label indices are stored in the document. Zero removes the label. */
fun layerLabelColor(label: Int): Color = when (label) {
    1 -> Color(0xFFEF5350)
    2 -> Color(0xFFFFA726)
    3 -> Color(0xFFFFEE58)
    4 -> Color(0xFF66BB6A)
    5 -> Color(0xFF42A5F5)
    6 -> Color(0xFFAB47BC)
    7 -> Color(0xFF8D6E63)
    8 -> Color(0xFF78909C)
    else -> Color.Transparent
}

fun layerRowBackground(
    label: Int,
    accent: Color,
    selected: Boolean,
    multiSelected: Boolean = false,
    dragging: Boolean = false,
    insideGroup: Boolean = false,
    parentGroup: Boolean = false,
): Color = when {
    dragging -> Color.Transparent
    label in 1..8 -> layerLabelColor(label).copy(
        alpha = when {
            insideGroup || selected -> .26f
            multiSelected -> .18f
            else -> .12f
        },
    )
    parentGroup -> accent.copy(alpha = .16f)
    insideGroup || selected -> accent.copy(alpha = .22f)
    multiSelected -> accent.copy(alpha = .14f)
    else -> Color.Transparent
}

private val labelNames = listOf(
    Res.string.layer_label_none, Res.string.layer_label_red, Res.string.layer_label_orange,
    Res.string.layer_label_yellow, Res.string.layer_label_green, Res.string.layer_label_blue,
    Res.string.layer_label_purple, Res.string.layer_label_brown, Res.string.layer_label_gray,
)

@Composable
fun PaintingLayerLabels(current: Int, enabled: Boolean = true, onSelect: (Int) -> Unit) {
    val colors = RevoTheme.colors
    val selected = current.takeIf { it in labelNames.indices } ?: 0
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup().alpha(if (enabled) 1f else .5f),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = if (maxWidth < 222.dp) 5 else 9,
        ) {
            labelNames.forEachIndexed { label, resource ->
                val description = stringResource(resource)
                val active = label == selected
                Box(
                    Modifier.size(22.dp).clip(CircleShape)
                        .background(if (label == 0) colors.panelHi else layerLabelColor(label))
                        .then(if (active) Modifier.border(2.dp, colors.accent, CircleShape) else Modifier)
                        .semantics { contentDescription = description }
                        .selectable(active, enabled = enabled, role = Role.RadioButton) { onSelect(label) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (label == 0) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(colors.subText.copy(alpha = .5f)))
                    } else if (active) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White))
                    }
                }
            }
        }
    }
}
