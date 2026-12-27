// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAdjustment.*
import com.reverie.paint.document.NodeAction
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSelect
import top.reverienook.revo.ui.RevoSlider
import kotlin.math.roundToInt

/** A layer panel can live in a dock, popup or quick window. All open the same host-owned modal. */
val LocalLayerFilter = staticCompositionLocalOf<((Int, NodeAction) -> Unit)?> { null }

data class LayerFilterPreview(val node: LayerEdit.Node, val original: Boolean)

private val LayerAdjustment.title get() = when (this) {
    Invert -> Res.string.filter_name_invert
    Desaturate -> Res.string.filter_name_desaturate
    Balance -> Res.string.filter_name_color_balance
    Temperature -> Res.string.filter_name_temp_tint
    Threshold -> Res.string.filter_name_threshold
    Posterize -> Res.string.filter_name_posterize
    Levels -> Res.string.filter_name_levels
    Exposure -> Res.string.filter_name_exposure
    Shadows -> Res.string.filter_name_shadow_highlight
    Vibrance -> Res.string.filter_name_vibrance
    Scanlines -> Res.string.filter_name_scanline
}

private val LayerAdjustment.fields get() = when (this) {
    Invert -> listOf(Res.string.filter_param_invert_amt)
    Desaturate -> listOf(Res.string.filter_param_desaturate_amt)
    Balance -> listOf(Res.string.filter_param_cr, Res.string.filter_param_mg, Res.string.filter_param_yb)
    Temperature -> listOf(Res.string.filter_param_temp, Res.string.filter_param_tint)
    Threshold -> listOf(Res.string.filter_param_threshold)
    Posterize -> listOf(Res.string.filter_param_posterize_levels)
    Levels -> listOf(Res.string.filter_param_level_black, Res.string.filter_param_level_white,
        Res.string.filter_param_level_gamma)
    Exposure -> listOf(Res.string.filter_param_exposure, Res.string.filter_param_gamma)
    Shadows -> listOf(Res.string.filter_param_shadow_boost, Res.string.filter_param_highlight_reduce)
    Vibrance -> listOf(Res.string.filter_param_vibrance)
    Scanlines -> listOf(Res.string.filter_param_scanline_spacing, Res.string.filter_param_scanline_intensity)
}

private fun LayerAdjustment.number(index: Int, value: Int): String = when (stepsPerUnit(index)) {
    1 -> value.toString()
    else -> (value.toDouble() / stepsPerUnit(index)).toString()
}

private fun LayerAdjustment.label(index: Int, value: Int): String {
    val sign = if (ranges[index].first < 0 && value >= 0) "+" else ""
    val unit = when (this) {
        Invert, Desaturate, Shadows, Vibrance -> "%"
        Scanlines -> if (index == 0) " px" else "%"
        Exposure -> if (index == 0) " EV" else ""
        else -> ""
    }
    return sign + number(index, value) + unit
}

@Composable
fun StudioLayerFilterDialog(
    state: StudioState, index: Int, action: NodeAction, preview: ImageBitmap?,
    request: (LayerFilterPreview) -> Unit, apply: (LayerEdit.Node) -> Unit, dismiss: () -> Unit,
) {
    val node = state.document.layers.getOrNull(index)?.node ?: return
    val editing = action == NodeAction.SetAdjustment
    val initial = remember(node, action) {
        if (editing) checkNotNull(LayerAdjustment.decode(node.argument)) else Invert
    }
    val drafts = remember(node, action) {
        LayerAdjustment.entries.map { if (editing && it == initial) it.values(node.argument) else it.defaults }
            .toMutableStateList()
    }
    var filter by remember(node, action) { mutableStateOf(initial) }
    var original by remember { mutableStateOf(false) }
    var selected by remember(filter) { mutableIntStateOf(0) }
    var input by remember(filter) { mutableStateOf(false) }
    val values = drafts[filter.ordinal]
    val names = LayerAdjustment.entries.map { stringResource(it.title) }
    val edit = LayerEdit.Node(index, action, filter.encode(values), if (editing) "" else names[filter.ordinal])
    val send by rememberUpdatedState(request)
    LaunchedEffect(edit, original) { send(LayerFilterPreview(edit, original)) }

    val labels = filter.fields.map { stringResource(it) }
    val range = filter.ranges[selected]
    fun update(value: Int) {
        drafts[filter.ordinal] = filter.change(values, selected, value)
        original = false
    }
    if (input) {
        val low = filter.number(selected, range.first)
        val high = filter.number(selected, range.last)
        val scale = filter.stepsPerUnit(selected)
        fun parse(text: String): Int? {
            val steps = (text.toDoubleOrNull() ?: return null) * scale
            return if (steps in range.first.toDouble()..range.last.toDouble()) steps.roundToInt() else null
        }
        NameDialog(
            state, "${labels[selected]} ($low–$high)", filter.number(selected, values[selected]),
            { input = false }, { parse(it) != null },
        ) {
            update(checkNotNull(parse(it)))
            input = false
        }
    }
    ToneEditorDialog(
        state, stringResource(Res.string.layer_type_filter), preview, original,
        { original = it }, { apply(edit) }, dismiss,
    ) {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RevoSelect(
                names, filter.ordinal, { filter = LayerAdjustment.entries[it]; original = false }, Modifier.weight(1f),
            )
            ActionIcon(Icons.Rounded.Restore, stringResource(Res.string.tones_reset)) {
                drafts[filter.ordinal] = filter.defaults
                original = false
            }
        }
        for (i in labels.indices) {
            val display = filter.label(i, values[i])
            PaintingFilterParameter(
                labels[i], display, i == selected, onSelect = { selected = i },
                onEditValue = { selected = i; input = true },
            )
        }
        RevoSlider(
            values[selected].toFloat(), { update(it.roundToInt()) },
            Modifier.semantics { contentDescription = labels[selected] },
            valueRange = range.first.toFloat()..range.last.toFloat(),
        )
    }
}
