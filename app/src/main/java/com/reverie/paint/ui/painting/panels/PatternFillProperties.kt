/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.saveToolOptions
import com.reverie.paint.ui.painting.layers.blendModeResId
import kotlin.math.roundToInt

@Composable
internal fun FillPaintProperties(vm: PaintViewModel) {
    val pattern = vm.fillPattern != null
    ToolFloatSlider(
        label = stringResource(if (pattern) R.string.pattern_opacity else R.string.tool_rail_opacity),
        valueText = "${(vm.fillOpacity * 100).roundToInt()}%",
        range = 0f..100f,
        value = (vm.fillOpacity * 100).toFloat(),
        onValue = { vm.fillOpacity = it / 100.0 },
        onRelease = { vm.saveToolOptions() },
        labelWidth = 48.dp,
    )
    if (!pattern) return
    ToolBubbleDropdown(
        items = listOf("normal", "multiply", "screen", "overlay", "darken", "lighten", "difference")
            .map { ToolDropdownItemData(it, R.drawable.ic_layers, stringResource(blendModeResId(it))) },
        selected = vm.fillCompositeOp,
        onSelect = { vm.fillCompositeOp = it; vm.saveToolOptions() },
    )
}
