/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.studio.FillOptions
import com.reverie.paint.studio.PaintingFillPanel
import com.reverie.paint.studio.PaintingGradientPanel
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

@Composable
private fun getGradientBlendOptions(): List<ToolDropdownItemData<String>> = listOf(
    ToolDropdownItemData("normal", R.drawable.ic_blend_normal, stringResource(R.string.brush_studio_blend_normal)),
    ToolDropdownItemData(
        "multiply", R.drawable.ic_blend_multiply, stringResource(R.string.brush_studio_blend_multiply),
    ),
    ToolDropdownItemData("screen", R.drawable.ic_blend_screen, stringResource(R.string.brush_studio_blend_screen)),
    ToolDropdownItemData("overlay", R.drawable.ic_layers, stringResource(R.string.brush_studio_blend_overlay)),
    ToolDropdownItemData(
        "soft_light", R.drawable.ic_blend_softlight, stringResource(R.string.brush_studio_blend_soft_light),
    ),
    ToolDropdownItemData(
        "hard_light", R.drawable.ic_blend_hardlight, stringResource(R.string.brush_studio_blend_hard_light),
    ),
    ToolDropdownItemData("dodge", R.drawable.ic_blend_dodge, stringResource(R.string.brush_studio_blend_dodge)),
    ToolDropdownItemData("burn", R.drawable.ic_blend_burn, stringResource(R.string.brush_studio_blend_burn)),
)

/** Gradient tool options: type, repeat, reverse, multi-stops, blend mode, opacity, handles confirm/cancel */
@Composable
fun GradientPanel(
    vm: PaintViewModel,
    type: Int,
    onType: (Int) -> Unit,
    repeat: Int = vm.gradientRepeat,
    onRepeat: (Int) -> Unit = { vm.updateGradientRepeat(it) },
    reverse: Boolean = vm.gradientReverse,
    onReverse: (Boolean) -> Unit = { vm.updateGradientReverse(it) },
    hazeState: HazeState? = null,
) {
    val state = vm.gradientState
    var showPresetDialog by remember { mutableStateOf(false) }

    val fgColor = remember(vm.brushColor) {
        try { Color(android.graphics.Color.parseColor(vm.brushColor)) } catch (_: Exception) { Color.Black }
    }
    val bgColor = remember(vm.brushSecondaryColor) {
        try { Color(android.graphics.Color.parseColor(vm.brushSecondaryColor)) } catch (_: Exception) { Color.White }
    }

    val gradientBlendOptions = getGradientBlendOptions()

    val currentSourceMode = when {
        state.isDynamicFgTrans -> 0
        state.isDynamicFgBg -> 1
        else -> 2
    }

    if (showPresetDialog) {
        GradientPickerDialog(
            gradientState = state,
            initialFgColor = fgColor,
            initialBgColor = bgColor,
            onDismiss = { showPresetDialog = false },
            vm = vm,
        )
    }

    ToolFloatPanel(modifier = Modifier, vm = vm, hazeState = hazeState) {
        PaintingGradientPanel(
            stops = state.getEffectiveStops(fgColor, bgColor),
            source = currentSourceMode,
            onSource = { mode ->
                when (mode) {
                    0 -> state.setDynamicFgTrans()
                    1 -> state.setDynamicFgBg()
                    2 -> {
                        if (state.isDynamicFgTrans || state.isDynamicFgBg) {
                            state.setCustomStops(state.getEffectiveStops(fgColor, bgColor))
                        }
                        showPresetDialog = true
                    }
                }
            },
            type = type, onType = onType, reverse = reverse, onReverse = onReverse,
            repeat = repeat, onRepeat = onRepeat, active = state.active,
            onConfirm = { vm.commitActiveGradient() }, onCancel = { vm.cancelActiveGradient() },
            previewLabel = stringResource(R.string.gradient_edit_title),
            confirmLabel = stringResource(R.string.confirm), cancelLabel = stringResource(R.string.cancel),
            maxPanelWidth = (LocalConfiguration.current.screenWidthDp - 44).coerceAtLeast(220).dp,
            compositing = {
                ToolBubbleDropdown(
                    items = gradientBlendOptions, selected = state.blendMode, onSelect = { state.blendMode = it },
                )
                ToolFloatChip(
                    label = stringResource(R.string.gradient_dither),
                    selected = state.dither, onClick = { state.dither = !state.dither },
                )
            },
        ) {
            ToolFloatSlider(
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.gradient_opacity),
                valueText = "${(state.opacity * 100).roundToInt()}%",
                range = 1f..100f,
                value = (state.opacity * 100f).coerceIn(1f, 100f),
                onValue = { state.opacity = it / 100f },
                onRelease = { vm.saveToolOptions() },
                labelWidth = 56.dp,
            )
        }
    }
}

/** Fill tool options: color tolerance (threshold), sample layers, expand, feather, and close gap */
@Composable
fun FillPanel(
    vm: PaintViewModel,
    tolerance: Int = vm.fillTolerance,
    onTolerance: (Int) -> Unit = { vm.updateFillTolerance(it) },
    sampleLayers: Int = vm.fillSampleLayers,
    onSampleLayers: (Int) -> Unit = { vm.updateFillSampleLayers(it) },
    expand: Int = vm.fillExpand,
    onExpand: (Int) -> Unit = { vm.updateFillExpand(it) },
    feather: Int = vm.fillFeather,
    onFeather: (Int) -> Unit = { vm.updateFillFeather(it) },
    closeGap: Int = vm.fillCloseGap,
    onCloseGap: (Int) -> Unit = { vm.updateFillCloseGap(it) },
    hazeState: HazeState? = null,
) {
    var showPatterns by remember { mutableStateOf(false) }
    if (showPatterns) PatternPickerDialog(
        onSelect = { vm.fillPattern = it },
        onDismiss = { showPatterns = false },
        onUseColor = { vm.fillPattern = null },
    )
    val settings = FillOptions(
        tolerance, sampleLayers, expand, feather, closeGap, vm.fillOpacity, vm.fillCompositeOp,
    ).normalized()
    ToolFloatPanel(vm = vm, hazeState = hazeState) {
        PaintingFillPanel(
            options = settings,
            onChange = { next ->
                when {
                    next.tolerance != settings.tolerance -> onTolerance(next.tolerance)
                    next.sampleLayers != settings.sampleLayers -> onSampleLayers(next.sampleLayers)
                    next.expand != settings.expand -> onExpand(next.expand)
                    next.feather != settings.feather -> onFeather(next.feather)
                    next.closeGap != settings.closeGap -> onCloseGap(next.closeGap)
                    next.opacity != settings.opacity -> vm.fillOpacity = next.opacity
                    next.composite != settings.composite -> vm.fillCompositeOp = next.composite
                }
            },
            hasPattern = vm.fillPattern != null,
            onPatterns = { showPatterns = true },
            onRelease = vm::saveToolOptions,
        )
    }
}

/** Liquify panel moved to its own file */
@Composable
fun LiquifyPanelStub() {}
