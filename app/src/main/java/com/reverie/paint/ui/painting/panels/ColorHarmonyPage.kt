/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.ui.res.stringResource
import com.reverie.paint.studio.PaintingHarmonyTabs
import com.reverie.paint.studio.PaintingSaveColors
import com.reverie.paint.model.hsvModelToRgb
import com.reverie.paint.studio.PaintingHarmonyWheel
import com.reverie.paint.studio.PaintingHsvSliders
import android.widget.Toast
import com.reverie.paint.model.ColorHarmonyMode
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.*

/**
 * Tab 2: Color Harmony Page (Procreate parity):
 * - 5 Harmony Modes: 互补色 (Complementary), 分裂互补 (Split Complementary), 类似色 (Analogous), 三等分 (Triadic), 四角形 (Tetradic)
 * - Interactive harmony wheel with synchronized node linking lines
 * - Primary node dragging rotates entire harmonious chord
 * - Direct tap to select any secondary harmonious color
 * - Harmonious chord preview cards with one-tap "存入色卡"
 * - Compact Saturation & Value sliders
 */
@Composable
fun ColorHarmonyPage(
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
    onDirectHexSelected: (String) -> Unit = { hex -> vm.updateBrushColor(hex) },
    isolatedState: Boolean = false,
    allowShadingSphere: Boolean = true,
    embedded: Boolean = false,
) {
    val harmonyMode = remember(vm.colorHarmonyModeName) {
        try {
            ColorHarmonyMode.valueOf(vm.colorHarmonyModeName)
        } catch (_: Exception) {
            ColorHarmonyMode.COMPLEMENTARY
        }
    }

    val initialBaseHue = if (!isolatedState && vm.colorHarmonyBaseHue >= 0f) vm.colorHarmonyBaseHue else hue
    var harmonyBaseHue by remember { mutableFloatStateOf(initialBaseHue) }

    LaunchedEffect(isolatedState) {
        if (!isolatedState && vm.colorHarmonyBaseHue < 0f) {
            vm.updateColorHarmonyBaseHue(hue)
        }
    }

    LaunchedEffect(vm.colorHarmonyBaseHue, isolatedState) {
        if (!isolatedState && vm.colorHarmonyBaseHue >= 0f) {
            harmonyBaseHue = vm.colorHarmonyBaseHue
        }
    }

    val harmonyHues = remember(harmonyBaseHue, harmonyMode) {
        harmonyMode.getHarmoniousHues(harmonyBaseHue)
    }

    val harmonyHexColors = remember(harmonyHues, sat, valB, vm.colorModel) {
        harmonyHues.map { h ->
            val rgb = hsvModelToRgb(h, sat, valB, vm.colorModel)
            "#%06X".format(rgb and 0xFFFFFF)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (allowShadingSphere) {
            PaintingHarmonyTabs(
                stringResource(R.string.color_harmony_subtab_wheel), stringResource(R.string.color_harmony_subtab_sphere),
                vm.colorHarmonySubTab == 1,
            ) { sphere ->
                if (!isolatedState && sphere && vm.colorHarmonySubTab != 1) vm.updateColorSphereBaseHex(currentColorHex)
                vm.updateColorHarmonySubTab(if (sphere) 1 else 0)
            }
        }

        if (allowShadingSphere && vm.colorHarmonySubTab == 1) {
            ColorShadingSpherePage(
                vm = vm,
                onColorSelected = onDirectHexSelected,
                onInteractionStart = onInteractionStart,
                onInteractionEnd = onInteractionEnd,
                currentColorHex = currentColorHex,
                isolatedBaseHex = isolatedState,
            )
        } else {
            PaintingHarmonyWheel(
                harmonyMode, harmonyHues, harmonyHexColors, currentColorHex,
                wheel = if (embedded) Modifier.weight(1f) else Modifier.height(190.dp),
                label = { stringResource(it.labelRes) },
                onMode = { vm.updateColorHarmonyMode(it.name) },
                onHue = { newHue ->
                    harmonyBaseHue = newHue
                    if (!isolatedState) vm.updateColorHarmonyBaseHue(newHue)
                    onHue(newHue)
                },
                onSelect = onDirectHexSelected, onStart = onInteractionStart, onEnd = onInteractionEnd,
            ) {
                SaveHarmonyColors(vm, harmonyHexColors)
            }
            PaintingHsvSliders(
                hue, sat, valB, onHue, onSat, onVal, onInteractionStart, onInteractionEnd,
                resolve = { s, v -> Color(hsvModelToRgb(hue, s, v, vm.colorModel)) }, showHue = false,
            ) { name, value, max, suffix, change, dismiss ->
                NumericValueInputDialog(name, value, 0f, max, suffix, change, dismiss)
            }
        }

        // 5. Bottom Quick Swatches
        BottomQuickSwatchesSection(
            vm = vm,
            currentColorHex = currentColorHex,
            onColorSelect = onDirectHexSelected
        )
    }
}

private val ColorHarmonyMode.labelRes: Int
    get() = when (this) {
        ColorHarmonyMode.COMPLEMENTARY -> R.string.color_harmony_complementary
        ColorHarmonyMode.SPLIT_COMPLEMENTARY -> R.string.color_harmony_split
        ColorHarmonyMode.ANALOGOUS -> R.string.color_harmony_analogous
        ColorHarmonyMode.TRIADIC -> R.string.color_harmony_triadic
        ColorHarmonyMode.TETRADIC -> R.string.color_harmony_tetradic
    }

@Composable
internal fun SaveHarmonyColors(vm: PaintViewModel, colors: List<String>, sphere: Boolean = false) {
    val context = LocalContext.current
    val palette = vm.defaultPalette
    val message = if (palette == null) {
        stringResource(R.string.color_harmony_no_pal_toast)
    } else {
        stringResource(
            if (sphere) R.string.color_sphere_saved_toast else R.string.color_harmony_saved_toast, palette.name,
        )
    }
    PaintingSaveColors(stringResource(R.string.color_harmony_save_btn), iconOnly = sphere) {
        if (palette != null) colors.forEach { vm.addColorToPalette(palette.id, it) }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}
