/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.*
import com.reverie.paint.studio.PaintingColorSquare
import com.reverie.paint.studio.PaintingHsvSliders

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
    val plane = remember { SvPlane() }
    var isDraggingSv by remember { mutableStateOf(false) }

    val compareProgress by animateFloatAsState(
        targetValue = if (vm.colorWheelCompareEnabled && isDraggingSv) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 620f),
        label = "squareCompareProgress",
    )
    val previousColor = remember(compareBaselineHex) {
        parseColorHexOrDefault(compareBaselineHex)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Large 2D SV Rect
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (embedded) Modifier.weight(1f) else Modifier.height(175.dp))
        ) {
            PaintingColorSquare(
                hue, sat, valB, onSatVal,
                onInteractionStart = { isDraggingSv = true; onInteractionStart() },
                onInteractionEnd = { isDraggingSv = false; onInteractionEnd() },
                colorModel = vm.colorModel,
                drawAlternate = if (vm.colorModel == "hsv") null else ({ plane.draw(this, hue, vm.colorModel) }),
            ) { selX, selY ->
                if (compareProgress > 0.01f) {
                    val liveColor = Color(hsvModelToRgb(hue, sat, valB, vm.colorModel))
                    drawColorCompareBubble(
                        reticleX = selX,
                        reticleY = selY,
                        currentColor = liveColor,
                        previousColor = previousColor,
                        progress = compareProgress,
                        topOverflowAllowancePx = 42.dp.toPx(),
                    )
                }
            }
        }

        PaintingHsvSliders(
            hue, sat, valB, onHue, { onSatVal(it, valB) }, { onSatVal(sat, it) },
            onInteractionStart, onInteractionEnd,
            resolve = { s, v -> Color(hsvModelToRgb(hue, s, v, vm.colorModel)) },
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
