// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.quickSliderFixed
import com.reverie.paint.model.resolve
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

@Composable
internal fun PanelControls(editor: PanelEditor, choose: (Long?) -> Unit, pick: (PanelColor) -> Unit) {
    val draft = editor.draft
    val group = draft.group
    if (group == null) {
        PanelHint(Res.string.panel_tool_new_hint)
        PanelCount(Res.string.panel_tool_rows, draft.rows) { editor.change(draft.grid(rows = it)) }
        PanelCount(Res.string.panel_tool_columns, draft.columns) { editor.change(draft.grid(columns = it)) }
        PanelSlider(editor, Res.string.panel_tool_h_gap, draft.defaults.hGap, PANEL_GAP_LIMIT) {
            draft.gaps(horizontal = it)
        }
        PanelSlider(editor, Res.string.panel_tool_v_gap, draft.defaults.vGap, PANEL_GAP_LIMIT) {
            draft.gaps(vertical = it)
        }
    } else {
        val groups = draft.page.groups
        RevoSelect(
            groups.mapIndexed { index, item -> stringResource(Res.string.panel_tool_group, index + 1, item.name) },
            groups.indexOfFirst { it.id == group.id },
            { index -> choose(groups[index].id) }, Modifier.fillMaxWidth(), enabled = groups.size > 1,
        )
        if (draft.panels.size > 1) {
            RevoSelect(
                draft.panels.indices.map { stringResource(Res.string.panel_tool_selected, it + 1, draft.panels.size) },
                draft.index, { editor.change(draft.select(it)) }, Modifier.fillMaxWidth(),
            )
        }
        if (!draft.editable) {
            PanelHint(Res.string.panel_tool_locked)
            if (draft.selected == null) return
        } else {
            if (draft.canSplit) {
                RevoSegmentedBar(
                    listOf(stringResource(Res.string.panel_tool_reshape), stringResource(Res.string.panel_tool_split)),
                    if (editor.dividing) 1 else 0, { editor.dividing = it == 1; editor.rejected = false },
                )
            }
            if (editor.dividing) {
                PanelCutControls(editor)
                return
            }
            PanelHint(if (draft.canSplit) Res.string.panel_tool_adjust_hint else Res.string.panel_tool_full)
        }
    }
    RevoDivider()
    val style = draft.style
    val resolved = style.resolve(draft.defaults)
    PanelSlider(editor, Res.string.panel_tool_border_width, resolved.borderWidth, PANEL_BORDER_LIMIT) {
        draft.styled(style.copy(borderWidth = it))
    }
    PanelColorRow(PanelColor.Border, resolved.borderColor, draft.editable, pick)
    PanelSlider(editor, Res.string.panel_tool_radius, resolved.cornerRadius, PANEL_RADIUS_LIMIT) {
        draft.styled(style.copy(cornerRadius = it))
    }
    PanelSwitch(
        if (draft.creating) Res.string.panel_tool_crop else Res.string.panel_tool_group_crop,
        draft.crop, draft.editable,
    ) { editor.change(draft.cropped(it)) }
    PanelSwitch(Res.string.panel_tool_fill, resolved.fillEnabled, draft.editable) {
        editor.change(draft.styled(style.copy(fillEnabled = it)))
    }
    if (resolved.fillEnabled) PanelColorRow(PanelColor.Fill, resolved.fillColor, draft.editable, pick)
}

@Composable
private fun PanelHint(label: StringResource) {
    Text(stringResource(label), color = RevoTheme.colors.subText, fontSize = 12.sp, lineHeight = 17.sp)
}

@Composable
private fun PanelCount(resource: StringResource, count: Int, update: (Int) -> Unit) {
    val label = stringResource(resource)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(66.dp), color = RevoTheme.colors.text, fontSize = 13.sp)
        RevoSegmentedBar(
            (1..PANEL_GRID_LIMIT).map { it.toString() }, count - 1, { update(it + 1) },
            Modifier.weight(1f).semantics { contentDescription = label },
        )
    }
}

@Composable
private fun PanelSlider(
    editor: PanelEditor,
    label: StringResource,
    value: Float,
    max: Float,
    next: (Float) -> StudioPanelDraft,
) {
    PanelPixels(label, value, max, editor.draft.editable, editor::endSlider) { number, dragging ->
        editor.change(next(number), if (dragging) label else null)
    }
}

@Composable
private fun PanelPixels(
    label: StringResource, value: Float, max: Float, enabled: Boolean, finish: () -> Unit,
    update: (Float, Boolean) -> Unit,
) {
    val title = stringResource(label)
    val display = quickSliderFixed(value.toDouble(), 2).trimEnd('0').trimEnd('.') + " px"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, Modifier.width(102.dp), color = RevoTheme.colors.text, fontSize = 12.sp)
        RevoSlider(
            value.coerceIn(0f, max), { update(it.roundToInt().toFloat(), true) },
            Modifier.weight(1f).semantics { contentDescription = title },
            valueRange = 0f..max, enabled = enabled, onValueChangeFinished = finish,
        )
        PaintingSliderReadout(
            display, value, 0f..max, unit = "px", modifier = Modifier.widthIn(min = 54.dp), enabled = enabled,
        ) { update(it, false) }
    }
}

@Composable
private fun PanelColorRow(target: PanelColor, argb: Int, enabled: Boolean, pick: (PanelColor) -> Unit) {
    val color = Color(argb)
    val alpha = if (color.alpha < 1f) " · ${(color.alpha * 100).roundToInt()}%" else ""
    PaintingLayerColorRow(color, stringResource(target.label), color.paletteHex() + alpha, enabled, { pick(target) })
}

@Composable
private fun PanelSwitch(label: StringResource, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    if (enabled) {
        StudioSwitchItem(stringResource(label), checked, onCheckedChange = change)
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(label), Modifier.weight(1f), color = RevoTheme.colors.subText, fontSize = 13.sp)
            RevoSwitch(checked, {}, enabled = false)
        }
    }
}

@Composable
private fun PanelCutControls(editor: PanelEditor) {
    PanelHint(Res.string.panel_tool_split_hint)
    PanelPixels(Res.string.panel_tool_cut_gap, editor.gap, PANEL_GAP_LIMIT, true, {}) { value, _ ->
        editor.gap = value
        editor.rejected = false
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
        for (vertical in listOf(false, true)) {
            RevoTextButton({
                val split = editor.draft.splitCenter(vertical, editor.gap)
                if (split == null) editor.rejected = true else editor.change(split)
            }) {
                Text(stringResource(if (vertical) Res.string.panel_tool_vertical else Res.string.panel_tool_horizontal))
            }
        }
    }
}
