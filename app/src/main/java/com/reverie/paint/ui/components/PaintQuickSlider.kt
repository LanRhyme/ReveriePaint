/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.editSlot
import com.reverie.paint.core.globalSlots
import com.reverie.paint.core.setSlotScope
import com.reverie.paint.model.PresetSlider
import com.reverie.paint.model.QuickSliderInput
import com.reverie.paint.model.QuickSliderStyle
import com.reverie.paint.studio.PaintingQuickSliderGroup
import com.reverie.paint.studio.PaintingQuickSliderStyleSelector
import com.reverie.paint.studio.PaintingQuickSliderTooltip
import com.reverie.paint.studio.PaintingSliderFineTunePopup
import com.reverie.paint.studio.home.revo
import com.reverie.paint.ui.theme.Glass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import top.reverienook.revo.ui.RevoQuickSlider
import top.reverienook.revo.ui.RevoTheme

/** 工具栏轨道由 RevoUI 绘制，笔刷预览、左右手位置和预设仍由绘画页控制。 */
@Composable
internal fun PaintQuickSlider(
    vm: PaintViewModel,
    isHorizontal: Boolean,
    label: String,
    title: String,
    @DrawableRes iconRes: Int,
    fraction: Float,
    valueText: String,
    onFraction: (Float) -> Unit,
    onRelease: (Float) -> Unit,
    onStep: (Boolean) -> Unit,
    slider: PresetSlider,
    input: QuickSliderInput,
    parameter: Double,
    onCommitValue: (Double) -> Unit,
    formatPreset: (Double) -> String,
    hazeState: HazeState?,
    previewCircleRadiusPx: Float? = null,
) {
    val style = vm.quickSliderStyle.revo()
    val length = vm.quickSliderHeightDp.dp
    val leftHand = vm.leftHandMode
    var popup by remember { mutableStateOf(false) }
    PaintingQuickSliderGroup(isHorizontal, label, length) { sliderModifier ->
        Box {
            RevoQuickSlider(
                fraction = fraction,
                onFractionChange = onFraction,
                label = title,
                valueText = valueText,
                modifier = sliderModifier,
                orientation = if (isHorizontal) Orientation.Horizontal else Orientation.Vertical,
                style = style,
                tapered = previewCircleRadiusPx != null,
                onClick = { popup = true },
                // 画布在抬手与手势取消时都需要提交最后一个采样值
                onInteractionEnd = { value, _ -> onRelease(value) },
                tooltip = { visible ->
                    PaintingQuickSliderTooltip(
                        visible = visible,
                        isHorizontal = isHorizontal,
                        leftHand = leftHand,
                        valueText = valueText,
                        previewCircleRadiusPx = previewCircleRadiusPx,
                        popupAlpha = vm.popupPanelOpacity,
                    )
                },
            )
            if (popup) {
                val brushId = vm.sliderBrushId
                val profile = brushId?.let { vm.brushInputProfiles[it] }
                val global = vm.globalSlots(slider)
                val alpha = vm.popupPanelOpacity
                PaintingSliderFineTunePopup(
                    title = title,
                    icon = painterResource(iconRes),
                    valueText = valueText,
                    fraction = fraction,
                    onFraction = onFraction,
                    onRelease = onRelease,
                    onStep = onStep,
                    slider = slider,
                    input = input,
                    parameter = parameter,
                    onCommitValue = onCommitValue,
                    formatPreset = formatPreset,
                    popupAlpha = alpha,
                    isLeftHand = leftHand,
                    presets = profile?.slots(slider, global) ?: global,
                    brushId = brushId,
                    local = profile?.useLocalSlots == true,
                    onScopeChange = { local -> if (brushId != null) vm.setSlotScope(brushId, local) },
                    onEditSlot = { index, value -> vm.editSlot(slider, index, value) },
                    backdrop = if (vm.blurBackground && hazeState != null) {
                        Modifier.hazeEffect(state = hazeState, style = Glass.popupStyle(alpha))
                    } else Modifier,
                    onDismiss = { popup = false },
                )
            }
        }
    }
}

@Composable
internal fun QuickSliderStyleSelector(
    selected: QuickSliderStyle,
    onSelect: (QuickSliderStyle) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 34.dp,
    fontSize: androidx.compose.ui.unit.TextUnit = 11.sp,
    trackColor: Color = RevoTheme.colors.panel,
) {
    PaintingQuickSliderStyleSelector(selected, onSelect, modifier, height, fontSize, trackColor)
}
