/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import com.reverie.paint.model.rgbToHsvModel
import com.reverie.paint.model.hsvModelToRgb
import android.graphics.Color as AColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.studio.PaintingColorPickerCard
import com.reverie.paint.ui.painting.PaintingRevoTheme
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.theme.systemHoverIcon
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full 5-tab color picker dialog reusing ColorPanel's pages (Wheel, Square, Harmony/3D Sphere,
 * Palettes, Sliders/Hex) with isolated local editing state so brushColor is never mutated.
 */
@Composable
internal fun FullColorPickerDialog(
    vm: PaintViewModel,
    title: String,
    initialColor: Color,
    onColorSelected: (Color) -> Unit,
    onDismiss: () -> Unit,
    onResetToAuto: (() -> Unit)? = null,
    resetToAutoText: String = stringResource(R.string.color_sphere_reset_auto),
    allowShadingSphere: Boolean = true,
) {
    val context = LocalContext.current
    val initialRgb = remember(initialColor) {
        AColor.rgb(
            (initialColor.red * 255f).roundToInt().coerceIn(0, 255),
            (initialColor.green * 255f).roundToInt().coerceIn(0, 255),
            (initialColor.blue * 255f).roundToInt().coerceIn(0, 255),
        )
    }
    val initialHex = remember(initialRgb) {
        String.format(Locale.US, "#%06X", initialRgb and 0xFFFFFF)
    }

    var currentRgb by remember(initialColor) { mutableIntStateOf(initialRgb) }
    val initialHsv = remember(initialRgb, vm.colorModel) {
        rgbToHsvModel(initialRgb, vm.colorModel)
    }
    var hue by remember(initialColor) { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember(initialColor) { mutableFloatStateOf(initialHsv[1]) }
    var valB by remember(initialColor) { mutableFloatStateOf(initialHsv[2]) }
    var activeTab by remember { mutableIntStateOf(vm.colorPanelTab.coerceIn(0, 4)) }
    var isInteracting by remember { mutableStateOf(false) }
    var showHexInputDialog by remember { mutableStateOf(false) }

    LaunchedEffect(vm.colorModel) {
        if (!isInteracting) {
            val modelHsv = rgbToHsvModel(currentRgb, vm.colorModel)
            hue = modelHsv[0]
            sat = modelHsv[1]
            valB = modelHsv[2]
        }
    }

    val currentColor = remember(currentRgb) {
        Color(currentRgb or 0xFF000000.toInt())
    }
    val currentHex = remember(currentRgb) {
        String.format(Locale.US, "#%06X", currentRgb and 0xFFFFFF)
    }

    fun updateFromHsv(h: Float, s: Float, v: Float) {
        hue = h
        sat = s
        valB = v
        currentRgb = hsvModelToRgb(h, s, v, vm.colorModel)
    }

    fun updateFromHex(hex: String) {
        try {
            val parsed = AColor.parseColor(hex)
            val opaqueRgb = parsed or 0xFF000000.toInt()
            currentRgb = opaqueRgb
            val modelHsv = rgbToHsvModel(opaqueRgb, vm.colorModel)
            hue = modelHsv[0]
            sat = modelHsv[1]
            valB = modelHsv[2]
        } catch (_: Exception) {
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(0.22f)
        }

        Box(
            modifier = Modifier.fillMaxSize().noRippleClickable(onDismiss).systemHoverIcon(context),
            contentAlignment = Alignment.Center,
        ) {
            PaintingRevoTheme(vm) {
                PaintingColorPickerCard(
                    title = title, original = Color(initialRgb), current = currentColor, activeTab = activeTab,
                    onOriginal = { updateFromHex(initialHex) }, onHex = { showHexInputDialog = true },
                    onConfirm = { onColorSelected(currentColor) }, onDismiss = onDismiss,
                    tabs = { ColorPanelBottomTabs(activeTab, { activeTab = it }) },
                    onReset = onResetToAuto, resetLabel = resetToAutoText,
                ) { tab ->
                    when (tab) {
                        0 -> Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            WheelColorPage(
                                vm = vm,
                                hue = hue,
                                sat = sat,
                                valB = valB,
                                onHue = { updateFromHsv(it, sat, valB) },
                                onSatVal = { s, v -> updateFromHsv(hue, s, v) },
                                onSat = { updateFromHsv(hue, it, valB) },
                                onVal = { updateFromHsv(hue, sat, it) },
                                onInteractionStart = { isInteracting = true },
                                onInteractionEnd = { isInteracting = false },
                                currentColorHex = currentHex,
                                compareBaselineHex = initialHex,
                                onDirectHexSelected = ::updateFromHex,
                            )
                        }
                        1 -> Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            SquareHsbColorPage(
                                vm = vm,
                                hue = hue,
                                sat = sat,
                                valB = valB,
                                onHue = { updateFromHsv(it, sat, valB) },
                                onSatVal = { s, v -> updateFromHsv(hue, s, v) },
                                onInteractionStart = { isInteracting = true },
                                onInteractionEnd = { isInteracting = false },
                                currentColorHex = currentHex,
                                compareBaselineHex = initialHex,
                                onDirectHexSelected = ::updateFromHex,
                            )
                        }
                        2 -> Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            ColorHarmonyPage(
                                vm = vm,
                                hue = hue,
                                sat = sat,
                                valB = valB,
                                onHue = { updateFromHsv(it, sat, valB) },
                                onSatVal = { s, v -> updateFromHsv(hue, s, v) },
                                onSat = { updateFromHsv(hue, it, valB) },
                                onVal = { updateFromHsv(hue, sat, it) },
                                onInteractionStart = { isInteracting = true },
                                onInteractionEnd = { isInteracting = false },
                                currentColorHex = currentHex,
                                onDirectHexSelected = ::updateFromHex,
                                isolatedState = true,
                                allowShadingSphere = allowShadingSphere,
                            )
                        }
                        3 -> Box(
                            modifier = Modifier
                                .fillMaxWidth(),
                        ) {
                            PalettesPage(
                                vm = vm,
                                onColorSelected = ::updateFromHex,
                                currentColorHex = currentHex,
                            )
                        }
                        else -> Box(
                            modifier = Modifier
                                .fillMaxWidth(),
                        ) {
                            SlidersNumericPage(
                                vm = vm,
                                hue = hue,
                                sat = sat,
                                valB = valB,
                                onHsvChange = { h, s, v -> updateFromHsv(h, s, v) },
                                onInteractionStart = { isInteracting = true },
                                onInteractionEnd = { isInteracting = false },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showHexInputDialog) {
        HexInputDialog(
            initialHex = currentHex,
            onColorConfirmed = { updateFromHex(it) },
            onDismiss = { showHexInputDialog = false },
        )
    }
}
