// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.model.SELECTION_SMOOTH_RANGE
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

/** Show [options] above the toolbar while the drawer is open. Edge edits commit on release, even if
 * the previous contraction left an empty result that can be restored from the original mask. */
@Composable
fun PaintingSelectionPanel(
    options: SelectionOptions?,
    contiguous: Boolean,
    allowReference: Boolean,
    onTolerance: (Int) -> Unit,
    onSample: (Int) -> Unit,
    onGap: (Int) -> Unit,
    onFeather: (Int) -> Unit,
    onExpand: (Int) -> Unit,
    onSmooth: (Int) -> Unit,
    onApply: (() -> Unit)?,
    toolbar: @Composable () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (options != null) {
            val settings = options.normalized(allowReference)
            BoxWithConstraints(Modifier.width(420.dp).weight(1f, fill = false)) {
                val short = maxWidth < 320.dp * LocalDensity.current.fontScale
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SelectionSlider(
                            Res.string.selection_tolerance, settings.tolerance, SelectionOptions.TOLERANCE,
                            onTolerance, modifier = Modifier.weight(1f), unit = "", truncate = true,
                        )
                        SampleLayerMenu(settings.sampleLayers, allowReference, short, onSample)
                    }
                    if (contiguous) {
                        SelectionSlider(
                            Res.string.selection_close_gap, settings.closeGap, SelectionOptions.GAP, onGap,
                            truncate = true,
                        )
                    }
                    if (onApply != null) {
                        SelectionSlider(
                            Res.string.selection_feather, settings.feather, SelectionOptions.FEATHER,
                            onFeather, onApply,
                        )
                        SelectionSlider(
                            Res.string.selection_expand_contract, settings.expand, SelectionOptions.EXPAND,
                            onExpand, onApply,
                        )
                        SelectionSlider(
                            Res.string.selection_smooth, settings.smooth, SELECTION_SMOOTH_RANGE, onSmooth, onApply,
                        )
                    }
                }
            }
        }
        toolbar()
    }
}

@Composable
private fun SampleLayerMenu(value: Int, allowReference: Boolean, compact: Boolean, change: (Int) -> Unit) {
    val choices = listOfNotNull(
        PaintingToolItem(
            LayerSampling.CURRENT, Res.drawable.ic_rect, stringResource(Res.string.selection_current_layer),
        ),
        PaintingToolItem(LayerSampling.ALL, Res.drawable.ic_layers, stringResource(Res.string.selection_all_layers)),
        if (allowReference) PaintingToolItem(
            LayerSampling.REFERENCE, Res.drawable.ic_reference, stringResource(Res.string.layer_reference),
        ) else null,
    )
    PaintingToolBubbleDropdown(
        iconPainter = { painterResource(it) }, items = choices, selected = value, active = true, onSelect = change,
        modifier = if (compact) Modifier.width(44.dp) else Modifier, compact = compact, showLabel = !compact,
    )
}

@Composable
private fun SelectionSlider(
    title: StringResource,
    value: Int,
    range: IntRange,
    change: (Int) -> Unit,
    release: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    unit: String = "px",
    truncate: Boolean = false,
) {
    val label = stringResource(title)
    val prefix = if (range.first < 0 && value > 0) "+" else ""
    var edit by remember { mutableStateOf(false) }
    PaintingToolFloatSlider(
        label = label, valueText = "$prefix$value$unit", value = value.toFloat(),
        range = range.first.toFloat()..range.last.toFloat(),
        onValue = { change((if (truncate) it.toInt() else it.roundToInt()).coerceIn(range)) },
        modifier = modifier, labelWidth = 56.dp, onRelease = release, onEdit = { edit = true },
    )
    if (edit) {
        val dismiss = { edit = false }
        RevoDialogSurface(onDismissRequest = dismiss, maxWidth = 240.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(Res.string.color_num_dialog_title, label),
                    color = RevoTheme.colors.text, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                )
                Text(
                    stringResource(
                        Res.string.color_num_dialog_range, range.first.toString(), range.last.toString(), unit,
                    ),
                    color = RevoTheme.colors.subText, fontSize = 12.sp,
                )
                Spacer(Modifier.height(10.dp))
                val spec = NumberInputSpec(value.toString(), range.first.toDouble()..range.last.toDouble(), unit = unit)
                PaintNumberPad(spec, null, dismiss) {
                    if (it.isFinite()) {
                        change(it.roundToInt().coerceIn(range))
                        release?.invoke()
                        dismiss()
                    }
                }
            }
        }
    }
}
