/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.runtime.*
import com.reverie.paint.core.*
import com.reverie.paint.studio.PaintingColorFieldPicker
import com.reverie.paint.studio.PaintingColorFieldPage

/**
 * Tab 1: Square / HSB Color Page with:
 * - GPU hardware accelerated zero-allocation dual-gradient shader for standard HSV mode
 * - Reusable bitmap buffer pool for non-linear color models (v-HSV, HSL, HSY')
 * - Double-tap snap to pure White, pure Black, and maximum Saturation
 * - Compact rainbow Hue slider
 * - Recent colors grid with active color highlight
 */
@Composable
fun SquareHsbColorPage(
    vm: PaintViewModel,
    hue: Float,
    sat: Float,
    valB: Float,
    onHue: (Float) -> Unit,
    onSatVal: (Float, Float) -> Unit,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit,
    currentColorHex: String = vm.brushColor,
    compareBaselineHex: String = vm.colorCompareBaseline,
    onDirectHexSelected: (String) -> Unit = { hex -> vm.updateBrushColor(hex) },
    embedded: Boolean = false,
) {
    val previousColor = remember(compareBaselineHex) {
        parseColorHexOrDefault(compareBaselineHex)
    }

    PaintingColorFieldPage(
        embedded, true, hue, sat, valB, vm.colorModel,
        onHue, { onSatVal(it, valB) }, { onSatVal(sat, it) }, onInteractionStart, onInteractionEnd,
        numberInput = { label, value, max, suffix, commit, dismiss ->
            NumericValueInputDialog(label, value, 0f, max, suffix, commit, dismiss)
        },
        picker = {
            PaintingColorFieldPicker(
                true, "SQUARE", vm.colorModel, hue, sat, valB, vm.colorWheelCompareEnabled, previousColor,
                onHue, onSatVal, onInteractionStart, onInteractionEnd,
            )
        },
        swatches = { BottomQuickSwatchesSection(vm, currentColorHex, onDirectHexSelected) },
    )
}
