// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import com.reverie.paint.model.QuickSliderStyle
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

data class PaintingPanelDisplay(
    val mainOpacity: Float = 1f,
    val floatingOpacity: Float = .95f,
    val scale: Float = 1f,
    val sliderHeight: Int = 175,
    val sliderStyle: QuickSliderStyle = QuickSliderStyle.CLASSIC,
)

fun QuickSliderStyle.revo(): RevoQuickSliderStyle = when (this) {
    QuickSliderStyle.CLASSIC -> RevoQuickSliderStyle.Classic
    QuickSliderStyle.PILL_KNOB -> RevoQuickSliderStyle.PillKnob
    QuickSliderStyle.PILL_FILL -> RevoQuickSliderStyle.PillFill
    QuickSliderStyle.CAPY -> RevoQuickSliderStyle.Capy
}

@Composable
fun PaintingScaleSettings(
    uiScale: Float, fontScale: Float, cornerScale: Float,
    onUiScale: (Float) -> Unit, onFontScale: (Float) -> Unit, onCornerScale: (Float) -> Unit,
    panels: PaintingPanelDisplay, onChange: (PaintingPanelDisplay) -> Unit,
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val main = stringResource(Res.string.theme_opacity_main_panel)
    val floating = stringResource(Res.string.theme_opacity_floating_panel)
    val painting = stringResource(Res.string.theme_ui_scale_title)
    val height = stringResource(Res.string.theme_quick_slider_height_title)
    val style = stringResource(Res.string.layout_quick_slider_style_title)
    InterfaceScaleSettings(uiScale, fontScale, cornerScale, onUiScale, onFontScale, onCornerScale) {
        settingsRow(main, highlight == main) {
            ScaleSlider(
                it, Icons.Rounded.Opacity, stringResource(Res.string.theme_opacity_main_panel_desc),
                panels.mainOpacity, .2f..1f, { value -> onChange(panels.copy(mainOpacity = value)) },
            )
        }
        settingsRow(floating, highlight == floating) {
            ScaleSlider(
                it, Icons.Rounded.Layers, stringResource(Res.string.theme_opacity_floating_panel_desc),
                panels.floatingOpacity, .2f..1f, { value -> onChange(panels.copy(floatingOpacity = value)) },
            )
        }
        settingsRow(painting, highlight == painting) {
            ScaleSlider(
                it, Icons.Rounded.AspectRatio, stringResource(Res.string.theme_ui_scale_desc),
                panels.scale, .75f..1.35f, { value -> onChange(panels.copy(scale = value)) },
            )
        }
        settingsRow(height, highlight == height) {
            RevoSettingSlider(
                title = it, icon = { Icon(Icons.Rounded.Height, null) },
                summary = stringResource(Res.string.theme_quick_slider_height_desc),
                value = panels.sliderHeight.toFloat(),
                valueText = stringResource(Res.string.theme_value_dp, panels.sliderHeight),
                valueRange = 100f..260f, onValueChange = { value ->
                    onChange(panels.copy(sliderHeight = value.roundToInt()))
                },
            )
        }
        settingsRow(style, highlight == style) {
            RevoSettingSegment(
                title = it, icon = { Icon(Icons.Rounded.RoundedCorner, null) },
                summary = stringResource(Res.string.layout_quick_slider_style_desc),
                options = listOf(
                    stringResource(Res.string.layout_quick_slider_style_classic),
                    stringResource(Res.string.layout_quick_slider_style_pill),
                    stringResource(Res.string.layout_quick_slider_style_pill_fill),
                    stringResource(Res.string.layout_quick_slider_style_capy),
                ),
                selectedIndex = panels.sliderStyle.ordinal,
                onSelect = { index -> onChange(panels.copy(sliderStyle = QuickSliderStyle.entries[index])) },
            )
        }
    }
}

@Composable
fun PaintingPreferenceGroup(
    rowHeight: Int, onHeight: (Int) -> Unit,
    leftHand: Boolean, onLeftHand: (Boolean) -> Unit,
    selectionOpacity: Float, onSelectionOpacity: (Float) -> Unit,
    showHandedness: Boolean = true,
    extra: RevoSettingGroupScope.() -> Unit = {},
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val height = stringResource(Res.string.settings_layer_row_height)
    val left = stringResource(Res.string.theme_left_hand_mode_title)
    val mask = stringResource(Res.string.theme_selection_mask_opacity_title)
    RevoSettingGroup {
        settingsRow(height, highlight == height) { LayerHeightSetting(it, rowHeight, onHeight) }
        if (showHandedness) {
            settingsRow(left, highlight == left) { HandednessSetting(it, leftHand, onLeftHand) }
        }
        settingsRow(mask, highlight == mask) {
            ScaleSlider(
                it, Icons.Rounded.Opacity, stringResource(Res.string.theme_selection_mask_opacity_desc),
                selectionOpacity, 0.1f..0.9f, onSelectionOpacity,
            )
        }
        extra()
    }
}

@Composable
private fun LayerHeightSetting(title: String, height: Int, onChange: (Int) -> Unit) {
    val choices = listOf(44, 52, 64)
    RevoSettingSegment(
        title = title, icon = { Icon(painterResource(Res.drawable.ic_layers), null) },
        summary = stringResource(Res.string.theme_value_dp, height),
        options = listOf(
            stringResource(Res.string.settings_layer_height_compact),
            stringResource(Res.string.settings_layer_height_standard),
            stringResource(Res.string.settings_layer_height_spacious),
        ),
        selectedIndex = choices.indexOf(height).coerceAtLeast(0),
        onSelect = { index -> choices.getOrNull(index)?.let(onChange) },
    )
}
