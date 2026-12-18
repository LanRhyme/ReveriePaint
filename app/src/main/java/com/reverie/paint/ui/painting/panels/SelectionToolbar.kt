/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.model.SelectionToolbarLayout
import com.reverie.paint.model.Tool
import com.reverie.paint.ui.theme.Morandi

private enum class SelectionAction { COPY_NEW, COPY_HERE, CUT_NEW, CUT_HERE, INVERT, SAVE }

@Composable
internal fun SelectionToolbar(vm: PaintViewModel, tool: Tool, propsOpen: Boolean, onToggleProps: () -> Unit) {
    val lasso = tool == Tool.LASSO
    val props = tool == Tool.MAGICWAND || tool == Tool.SELECT_SIMILAR
    val types = listOf(
        ToolDropdownItemData(LassoSubMode.FREEHAND, R.drawable.ic_lasso, stringResource(R.string.selection_submode_freehand)),
        ToolDropdownItemData(LassoSubMode.POLYLINE, R.drawable.ic_polyline, stringResource(R.string.selection_submode_polyline)),
        ToolDropdownItemData(LassoSubMode.HYBRID, R.drawable.ic_lasso_multi, stringResource(R.string.selection_submode_hybrid)),
    )
    val modes = listOf(
        ToolDropdownItemData(0, R.drawable.ic_sel_mode_new, stringResource(R.string.selection_mode_new)),
        ToolDropdownItemData(1, R.drawable.ic_sel_mode_add, stringResource(R.string.selection_mode_add)),
        ToolDropdownItemData(2, R.drawable.ic_sel_mode_sub, stringResource(R.string.selection_mode_sub)),
        ToolDropdownItemData(3, R.drawable.ic_sel_mode_intersect, stringResource(R.string.selection_mode_intersect)),
    )
    val clipboard = listOf(
        ToolDropdownItemData(SelectionAction.COPY_NEW, R.drawable.ic_copy_new, stringResource(R.string.selection_copy_new)),
        ToolDropdownItemData(SelectionAction.COPY_HERE, R.drawable.ic_copy, stringResource(R.string.selection_copy_cur)),
        ToolDropdownItemData(SelectionAction.CUT_NEW, R.drawable.ic_cut_new, stringResource(R.string.selection_cut_new)),
        ToolDropdownItemData(SelectionAction.CUT_HERE, R.drawable.ic_cut, stringResource(R.string.selection_cut_cur)),
    )
    val invert = ToolDropdownItemData(SelectionAction.INVERT, R.drawable.ic_invert_selection, stringResource(R.string.selection_invert))
    val save = ToolDropdownItemData(
        SelectionAction.SAVE, R.drawable.ic_bookmark_plus, stringResource(R.string.selection_bottom_action_save),
    )
    val erase = stringResource(R.string.selection_erase)
    val deselect = stringResource(R.string.selection_deselect)
    val copyCut = stringResource(R.string.selection_copy_cut)
    val more = stringResource(R.string.common_more)
    val open = stringResource(R.string.selection_props)
    val close = stringResource(R.string.selection_collapse)
    val properties = if (propsOpen) close else open

    fun run(action: SelectionAction) {
        when (action) {
            SelectionAction.COPY_NEW -> vm.copyOrCutSelection(cut = false, toNewLayer = true)
            SelectionAction.COPY_HERE -> vm.copyOrCutSelection(cut = false, toNewLayer = false)
            SelectionAction.CUT_NEW -> vm.copyOrCutSelection(cut = true, toNewLayer = true)
            SelectionAction.CUT_HERE -> vm.copyOrCutSelection(cut = true, toNewLayer = false)
            SelectionAction.INVERT -> vm.invertSelectionAction()
            SelectionAction.SAVE -> {
                vm.discardTransientTransformSelection()
                vm.savedSelectionsPopupOpen = !vm.savedSelectionsPopupOpen
            }
        }
    }

    // Reserve the widest option so changing mode never moves the erase target.
    val measure = rememberTextMeasurer(cacheSize = 24)
    val style = LocalTextStyle.current.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold)
    val density = LocalDensity.current
    fun textWidth(label: String) = with(density) { measure.measure(label, style, maxLines = 1).size.width.toDp() }
    fun buttonWidth(label: String) = maxOf(44.dp, textWidth(label) + 20.dp)
    val modeWidth = modes.maxOf { buttonWidth(it.label) }
    val extra = when {
        lasso -> types.maxOf { buttonWidth(it.label) }
        props -> maxOf(buttonWidth(open), buttonWidth(close))
        else -> 0.dp
    }
    val regular = listOf(invert.label, copyCut, erase, save.label, deselect)
    val fullWidth = regular.fold(modeWidth + extra) { w, title -> w + buttonWidth(title) } +
        6.dp * (if (lasso || props) 8 else 7) + 2.dp

    BoxWithConstraints {
        val layout = SelectionToolbarLayout.choose(maxWidth.value, fullWidth.value, lasso || props)
        val compact = layout != SelectionToolbarLayout.FULL
        val folded = layout == SelectionToolbarLayout.MINIMAL
        val slots = 4 + (if (lasso || props) 1 else 0) + (if (folded) 0 else 1)
        val cell = (maxWidth - 4.dp * (slots - 1)) / slots
        fun fits(label: String) = !compact || textWidth(label) + 8.dp <= cell
        val clipboardLabel = if (fits(copyCut)) copyCut else stringResource(R.string.common_edit)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
        ) {
            val item = if (compact) Modifier.weight(1f) else Modifier.widthIn(min = 44.dp)
            if (lasso) {
                ToolBubbleDropdown(
                    items = types, selected = vm.lassoSubMode, active = true,
                    modifier = if (compact) item else Modifier.width(extra),
                    compact = compact, showLabel = fits(types.getOrElse(vm.lassoSubMode) { types.first() }.label),
                    onSelect = { vm.updateLassoSubMode(it) },
                )
            }
            ToolBubbleDropdown(
                items = modes, selected = vm.selectionMode, active = true,
                modifier = if (compact) item else Modifier.width(modeWidth),
                compact = compact, showLabel = fits(modes.getOrElse(vm.selectionMode) { modes.first() }.label),
                onSelect = { vm.updateSelectionMode(it) },
            )
            if (props) {
                ToolActionButton(
                    R.drawable.ic_sliders, properties, if (compact) item else Modifier.width(extra),
                    active = propsOpen, compact = compact, showLabel = fits(properties), onClick = onToggleProps,
                )
            }
            if (!compact) {
                SelectionDivider()
                ToolActionButton(invert.iconRes, invert.label, item) { run(invert.value) }
            }
            if (!folded) {
                ToolBubbleDropdown(
                    items = clipboard, labelOverride = clipboardLabel, iconOverride = R.drawable.ic_copy,
                    modifier = item, compact = compact, showLabel = fits(clipboardLabel), onSelect = ::run,
                )
            }
            ToolActionButton(
                R.drawable.ic_erase, erase, item, danger = true, enabled = vm.canEraseSelectedPixels(),
                description = stringResource(R.string.selection_erase_description),
                compact = compact, showLabel = fits(erase), onClick = vm::eraseSelectedPixels,
            )
            if (compact) {
                ToolBubbleDropdown(
                    items = if (folded) clipboard + listOf(invert, save) else listOf(invert, save),
                    labelOverride = more, iconOverride = R.drawable.ic_dots_vertical, active = vm.savedSelectionsPopupOpen,
                    modifier = item, compact = true, showLabel = fits(more), onSelect = ::run,
                )
            } else {
                SelectionDivider()
                ToolActionButton(save.iconRes, save.label, item, active = vm.savedSelectionsPopupOpen) { run(save.value) }
            }
            ToolActionButton(
                R.drawable.ic_deselect, deselect, item, compact = compact, showLabel = fits(deselect),
                onClick = vm::clearSelectionAction,
            )
        }
    }
}

@Composable
private fun SelectionDivider() {
    Box(Modifier.width(1.dp).height(24.dp).background(Morandi.subText.copy(alpha = 0.24f)))
}

@Composable
internal fun SelectionDrawingBar(count: String, onUndo: () -> Unit, onCancel: () -> Unit, onFinish: () -> Unit) {
    BoxWithConstraints(Modifier.widthIn(max = 360.dp)) {
        val labels = maxWidth >= 240.dp && LocalDensity.current.fontScale <= 1.3f
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val item = Modifier.weight(1f)
            ToolActionButton(
                R.drawable.ic_undo, stringResource(R.string.common_undo), item,
                compact = true, showLabel = labels, onClick = onUndo,
            )
            Text(
                count, modifier = item, color = Morandi.subText, fontSize = 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            ToolActionButton(
                R.drawable.ic_x, stringResource(R.string.common_discard), item, danger = true,
                compact = true, showLabel = labels, onClick = onCancel,
            )
            ToolActionButton(
                R.drawable.ic_check, stringResource(R.string.common_done), item, primary = true,
                compact = true, showLabel = labels, onClick = onFinish,
            )
        }
    }
}
