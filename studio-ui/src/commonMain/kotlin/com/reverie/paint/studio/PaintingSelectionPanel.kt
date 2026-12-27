// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.SELECTION_SMOOTH_RANGE
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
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
                        PaintingSampleLayerMenu(settings.sampleLayers, onSample, allowReference, compact = short)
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
    PaintingToolAmount(
        title = title, value = value.toFloat(), range = range, unit = unit,
        onValue = { change((if (truncate) it.toInt() else it.roundToInt()).coerceIn(range)) },
        modifier = modifier, labelWidth = 56.dp, onRelease = release,
        prefix = if (range.first < 0 && value > 0) "+" else "",
    )
}
