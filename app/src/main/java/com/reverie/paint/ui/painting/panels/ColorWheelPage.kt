/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import com.reverie.paint.model.hsvModelToRgb
import com.reverie.paint.studio.PaintingWheelOptions
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.reverie.paint.studio.PaintingColorWheel
import com.reverie.paint.studio.PaintingHsvSliders
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.*

/**
 * Tab 0: Color Wheel View with:
 * - 205dp wide outer hue ring with double-tap primary hue snapping (0°, 60°, 120°, 180°, 240°, 300°)
 * - Inner SV shape (Square, Triangle, Circle) with GPU zero-allocation dual-gradient shader for HSV square
 * - Cached gradient planes for Triangle, Circle, and non-linear color models
 * - Popup shape and color model selectors with Morandi styling
 * - Compact HSV sliders with click-to-edit values
 * - Memory colors section
 */
@Composable
fun WheelColorPage(
    vm: PaintViewModel,
    hue: Float,
    sat: Float,
    valB: Float,
    onHue: (Float) -> Unit,
    onSatVal: (Float, Float) -> Unit,
    onSat: (Float) -> Unit,
    onVal: (Float) -> Unit,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit,
    currentColorHex: String = vm.brushColor,
    compareBaselineHex: String = vm.colorCompareBaseline,
    onDirectHexSelected: (String) -> Unit = { hex -> vm.updateBrushColor(hex) },
    embedded: Boolean = false,
) {
    val isHsvFixed = vm.colorWheelInnerShape != "SQUARE"

    LaunchedEffect(vm.colorWheelInnerShape) {
        if (isHsvFixed && vm.colorModel != "hsv") {
            vm.updateColorModel("hsv")
        }
    }

    val effectiveColorModel = if (isHsvFixed) "hsv" else vm.colorModel

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Wheel and corner menus share all space above the sliders when docked
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (embedded) Modifier.weight(1f) else Modifier.height(205.dp)),
            contentAlignment = Alignment.Center
        ) {
            WheelPickerCanvas(
                shape = vm.colorWheelInnerShape,
                colorModel = effectiveColorModel,
                hue = hue,
                sat = sat,
                valB = valB,
                compareEnabled = vm.colorWheelCompareEnabled,
                previousColorHex = compareBaselineHex,
                topOverflowAllowanceDp = 42.dp,
                onHue = onHue,
                onSatVal = onSatVal,
                onInteractionStart = onInteractionStart,
                onInteractionEnd = onInteractionEnd
            )

            PaintingWheelOptions(
                vm.colorWheelInnerShape, effectiveColorModel,
                { vm.updateColorWheelInnerShape(it) }, { vm.updateColorModel(it) },
            )
        }

        PaintingHsvSliders(
            hue, sat, valB, onHue, onSat, onVal, onInteractionStart, onInteractionEnd,
            resolve = { s, v -> Color(hsvModelToRgb(hue, s, v, effectiveColorModel)) },
        ) { label, value, max, suffix, commit, dismiss ->
            NumericValueInputDialog(label, value, 0f, max, suffix, commit, dismiss)
        }

        // 3. Bottom Quick Swatches (Recent Colors / Default Palette Switcher)
        BottomQuickSwatchesSection(
            vm = vm,
            currentColorHex = currentColorHex,
            onColorSelect = onDirectHexSelected
        )
    }
}

/**
 * Inner Canvas for Color Wheel + Selected SV shape (Square / Triangle / Circle)
 * Supports dynamic Color Models (HSV, v-HSV, HSL, HSY'), hardware-accelerated dual-gradient,
 * and double-tap snap for primary hues and corners.
 */
@Composable
internal fun WheelPickerCanvas(
    shape: String,
    colorModel: String,
    hue: Float,
    sat: Float,
    valB: Float,
    compareEnabled: Boolean = false,
    previousColorHex: String = "#000000",
    topOverflowAllowanceDp: androidx.compose.ui.unit.Dp = 42.dp,
    onHue: (Float) -> Unit,
    onSatVal: (Float, Float) -> Unit,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit,
) {
    var isDraggingInner by remember { mutableStateOf(false) }
    val compareProgress by animateFloatAsState(
        targetValue = if (compareEnabled && isDraggingInner) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 620f),
        label = "wheelCompareProgress",
    )
    val previousColor = remember(previousColorHex) {
        parseColorHexOrDefault(previousColorHex)
    }

    PaintingColorWheel(
        hue, sat, valB, onHue, onSatVal, onInteractionStart, onInteractionEnd,
        shape, colorModel, { isDraggingInner = it },
    ) { selX, selY ->
        if (compareProgress > 0.01f) {
            val liveColor = Color(hsvModelToRgb(hue, sat, valB, colorModel))
            drawColorCompareBubble(
                reticleX = selX,
                reticleY = selY,
                currentColor = liveColor,
                previousColor = previousColor,
                progress = compareProgress,
                topOverflowAllowancePx = topOverflowAllowanceDp.toPx(),
            )
        }
    }
}
