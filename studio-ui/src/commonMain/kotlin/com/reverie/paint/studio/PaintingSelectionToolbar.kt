// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

private enum class SelectionAction { COPY_NEW, COPY_HERE, CUT_NEW, CUT_HERE, INVERT, SAVE }

@Composable
private fun <T> option(value: T, icon: DrawableResource, label: StringResource) =
    PaintingToolItem(value, icon, stringResource(label))

/** [mode] is the persisted new/add/subtract/intersect index. Optional actions are hidden when unsupported. */
@Composable
fun PaintingSelectionToolbar(
    mode: Int,
    onMode: (Int) -> Unit,
    onInvert: () -> Unit,
    onErase: () -> Unit,
    onDeselect: () -> Unit,
    modifier: Modifier = Modifier,
    canErase: Boolean = true,
    onCopyOrCut: ((cut: Boolean, toNewLayer: Boolean) -> Unit)? = null,
    allowSameLayerCopyCut: Boolean = true,
    onSave: (() -> Unit)? = null,
    saveOpen: Boolean = false,
    lassoMode: Int = LassoSubMode.FREEHAND,
    onLassoMode: ((Int) -> Unit)? = null,
    propsOpen: Boolean = false,
    onToggleProps: (() -> Unit)? = null,
) {
    val types = if (onLassoMode == null) emptyList() else listOf(
        option(LassoSubMode.FREEHAND, Res.drawable.ic_lasso, Res.string.selection_submode_freehand),
        option(LassoSubMode.POLYLINE, Res.drawable.ic_polyline, Res.string.selection_submode_polyline),
        option(LassoSubMode.HYBRID, Res.drawable.ic_lasso_multi, Res.string.selection_submode_hybrid),
    )
    val modes = listOf(
        option(0, Res.drawable.ic_sel_mode_new, Res.string.selection_mode_new),
        option(1, Res.drawable.ic_sel_mode_add, Res.string.selection_mode_add),
        option(2, Res.drawable.ic_sel_mode_sub, Res.string.selection_mode_sub),
        option(3, Res.drawable.ic_sel_mode_intersect, Res.string.selection_mode_intersect),
    )
    val clipboard = if (onCopyOrCut == null) emptyList() else listOfNotNull(
        option(SelectionAction.COPY_NEW, Res.drawable.ic_copy_new, Res.string.selection_copy_new),
        if (allowSameLayerCopyCut) {
            option(SelectionAction.COPY_HERE, Res.drawable.ic_copy, Res.string.selection_copy_cur)
        } else null,
        option(SelectionAction.CUT_NEW, Res.drawable.ic_cut_new, Res.string.selection_cut_new),
        if (allowSameLayerCopyCut) {
            option(SelectionAction.CUT_HERE, Res.drawable.ic_cut, Res.string.selection_cut_cur)
        } else null,
    )
    val invert = option(SelectionAction.INVERT, Res.drawable.ic_invert_selection, Res.string.selection_invert)
    val save = if (onSave == null) null else {
        option(SelectionAction.SAVE, Res.drawable.ic_bookmark_plus, Res.string.selection_bottom_action_save)
    }
    val erase = stringResource(Res.string.selection_erase)
    val deselect = stringResource(Res.string.selection_deselect)
    val copyCut = stringResource(Res.string.selection_copy_cut)
    val open = stringResource(Res.string.selection_props)
    val close = stringResource(Res.string.selection_collapse)
    val properties = if (propsOpen) close else open

    fun run(action: SelectionAction) {
        when (action) {
            SelectionAction.COPY_NEW -> onCopyOrCut?.invoke(false, true)
            SelectionAction.COPY_HERE -> onCopyOrCut?.invoke(false, false)
            SelectionAction.CUT_NEW -> onCopyOrCut?.invoke(true, true)
            SelectionAction.CUT_HERE -> onCopyOrCut?.invoke(true, false)
            SelectionAction.INVERT -> onInvert()
            SelectionAction.SAVE -> onSave?.invoke()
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
        types.isNotEmpty() -> types.maxOf { buttonWidth(it.label) }
        onToggleProps != null -> maxOf(buttonWidth(open), buttonWidth(close))
        else -> 0.dp
    }
    val regular = listOfNotNull(invert.label, copyCut.takeIf { clipboard.isNotEmpty() }, erase, save?.label, deselect)
    val dividers = if (save == null) 1 else 2
    val gaps = regular.size + dividers + if (extra > 0.dp) 1 else 0
    val fullWidth = regular.fold(modeWidth + extra) { w, label -> w + buttonWidth(label) } +
        6.dp * gaps + dividers.dp

    BoxWithConstraints(modifier) {
        val hasClipboard = clipboard.isNotEmpty()
        val layout = SelectionToolbarLayout.choose(maxWidth.value, fullWidth.value, extra > 0.dp, hasClipboard)
        val compact = layout != SelectionToolbarLayout.FULL
        val folded = layout == SelectionToolbarLayout.MINIMAL && hasClipboard
        val slots = layout.slots(extra > 0.dp, hasClipboard)
        val cell = (maxWidth - 4.dp * (slots - 1)) / slots
        fun fits(label: String) = !compact || textWidth(label) + 8.dp <= cell
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
        ) {
            val item = if (compact) Modifier.weight(1f) else Modifier.widthIn(min = 44.dp)
            if (onLassoMode != null) {
                PaintingToolBubbleDropdown(
                    iconPainter = { painterResource(it) },
                    items = types, selected = lassoMode, active = true,
                    modifier = if (compact) item else Modifier.width(extra),
                    compact = compact, showLabel = fits(types.getOrElse(lassoMode) { types.first() }.label),
                    onSelect = onLassoMode,
                )
            }
            PaintingToolBubbleDropdown(
                iconPainter = { painterResource(it) },
                items = modes, selected = mode, active = true,
                modifier = if (compact) item else Modifier.width(modeWidth),
                compact = compact, showLabel = fits(modes.getOrElse(mode) { modes.first() }.label),
                onSelect = onMode,
            )
            if (onLassoMode == null && onToggleProps != null) {
                PaintingToolActionButton(
                    painterResource(Res.drawable.ic_sliders), properties, if (compact) item else Modifier.width(extra),
                    active = propsOpen, compact = compact, showLabel = fits(properties), onClick = onToggleProps,
                )
            }
            if (!compact) SelectionDivider()
            if (!compact || (!folded && save == null)) {
                PaintingToolActionButton(
                    painterResource(invert.iconRes), invert.label, item,
                    compact = compact, showLabel = fits(invert.label), onClick = onInvert,
                )
            }
            if (!folded && hasClipboard) {
                val clipboardLabel = if (fits(copyCut)) copyCut else stringResource(Res.string.common_edit)
                PaintingToolBubbleDropdown(
                    iconPainter = { painterResource(it) }, items = clipboard,
                    labelOverride = clipboardLabel, iconOverride = Res.drawable.ic_copy,
                    modifier = item, compact = compact, showLabel = fits(clipboardLabel), onSelect = ::run,
                )
            }
            PaintingToolActionButton(
                painterResource(Res.drawable.ic_erase), erase, item, danger = true, enabled = canErase,
                description = stringResource(Res.string.selection_erase_description),
                compact = compact, showLabel = fits(erase), onClick = onErase,
            )
            if (compact && (folded || save != null)) {
                val more = stringResource(Res.string.common_more)
                PaintingToolBubbleDropdown(
                    iconPainter = { painterResource(it) },
                    items = (if (folded) clipboard else emptyList()) + listOfNotNull(invert, save),
                    labelOverride = more, iconOverride = Res.drawable.ic_dots_vertical, active = saveOpen,
                    modifier = item, compact = true, showLabel = fits(more), onSelect = ::run,
                )
            } else if (save != null) {
                SelectionDivider()
                PaintingToolActionButton(painterResource(save.iconRes), save.label, item, active = saveOpen) {
                    run(save.value)
                }
            }
            PaintingToolActionButton(
                painterResource(Res.drawable.ic_deselect), deselect, item, compact = compact,
                showLabel = fits(deselect), onClick = onDeselect,
            )
        }
    }
}

@Composable
private fun SelectionDivider() {
    Box(Modifier.width(1.dp).height(24.dp).background(RevoTheme.colors.subText.copy(alpha = 0.24f)))
}

@Composable
fun PaintingSelectionDrawingBar(
    count: Int,
    onUndo: () -> Unit,
    onCancel: () -> Unit,
    onFinish: () -> Unit,
    segments: Boolean = false,
    polygon: Boolean = false,
    canFinish: Boolean = true,
) {
    val unit = when {
        polygon -> Res.plurals.selection_count_vertices
        segments -> Res.plurals.selection_count_segments
        else -> Res.plurals.selection_count_points
    }
    BoxWithConstraints(Modifier.widthIn(max = 360.dp)) {
        val labels = maxWidth >= 240.dp && LocalDensity.current.fontScale <= 1.3f
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val item = Modifier.weight(1f)
            PaintingToolActionButton(
                painterResource(Res.drawable.ic_undo), stringResource(Res.string.common_undo), item,
                compact = true, showLabel = labels, onClick = onUndo,
            )
            Text(
                paintingPlural(unit, count, count), modifier = item,
                color = RevoTheme.colors.subText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            PaintingToolActionButton(
                painterResource(Res.drawable.ic_x), stringResource(Res.string.common_discard), item, danger = true,
                compact = true, showLabel = labels, onClick = onCancel,
            )
            PaintingToolActionButton(
                painterResource(Res.drawable.ic_check), stringResource(Res.string.common_done), item, primary = true,
                compact = true, showLabel = labels, enabled = canFinish, onClick = onFinish,
            )
        }
    }
}
