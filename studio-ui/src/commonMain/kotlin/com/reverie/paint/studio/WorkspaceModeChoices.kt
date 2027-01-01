// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.WorkspaceMode
import top.reverienook.revo.ui.*

@Composable
fun WorkspaceModeChoices(
    wide: Boolean,
    selected: WorkspaceMode,
    onSelect: (WorkspaceMode) -> Unit,
    labels: @Composable (WorkspaceMode) -> Pair<String, String>,
    preview: @Composable (WorkspaceMode, Modifier) -> Unit,
) {
    val colors = RevoTheme.colors
    RevoSelectionTrack(
        selectedKey = selected,
        color = lerp(colors.panel, colors.accent, .17f),
        itemColor = colors.panelHi,
        cornerRadius = RevoTheme.corners.card,
        durationMillis = 285,
    ) {
        val choice: @Composable (WorkspaceMode, Modifier) -> Unit = { mode, modifier ->
            LayoutChoice(
                labels(mode), selected == mode, wide, modifier.selectionTarget(mode), { onSelect(mode) },
            ) { size ->
                preview(mode, size.aspectRatio(1.5f))
            }
        }
        val group = Modifier.fillMaxWidth().selectableGroup()
        if (wide) {
            Row(group.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WorkspaceMode.entries.forEach { mode ->
                    choice(mode, Modifier.weight(1f).fillMaxHeight())
                }
            }
        } else {
            Column(group, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WorkspaceMode.entries.forEach { mode ->
                    choice(mode, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun LayoutChoice(
    labels: Pair<String, String>,
    selected: Boolean,
    wide: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    preview: @Composable (Modifier) -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.card)
    val source = remember { MutableInteractionSource() }
    val heading by animateColorAsState(
        if (selected) colors.accent else colors.text, RevoTheme.motion.effects(), label = "workspaceTitle",
    )
    val card = modifier.pressScale(source, .98f).clip(shape).revoHover(shape = shape)
        .selectable(selected, source, indication = null, role = Role.RadioButton, onClick = onClick)
        .padding(10.dp)
    val (title, hint) = labels
    val copy: @Composable (Modifier) -> Unit = { contentModifier ->
        Column(contentModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, Modifier.weight(1f).padding(end = 6.dp), fontWeight = FontWeight.SemiBold,
                    color = heading, fontSize = 14.sp, lineHeight = 19.sp,
                )
                RevoRadioButton(selected, onClick = null)
            }
            Text(hint, color = colors.subText, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
    if (wide) {
        Column(card, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            preview(Modifier.fillMaxWidth())
            copy(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp))
        }
    } else {
        Row(card, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            preview(Modifier.fillMaxWidth(.36f))
            copy(Modifier.weight(1f))
        }
    }
}
