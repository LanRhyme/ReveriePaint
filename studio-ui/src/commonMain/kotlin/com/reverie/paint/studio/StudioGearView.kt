// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun StudioGearSubPage(title: String, back: () -> Unit, body: @Composable () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    Column(
        Modifier.onPreviewKeyEvent {
            if (it.key != Key.Escape || it.type != KeyEventType.KeyDown) false else {
                back()
                true
            }
        }.focusRequester(focus).focusable(),
    ) {
        PaintingSubPageHeader(title, back)
        PaintingPanelScroll { body() }
    }
}

@Composable
internal fun StudioGearView(state: StudioState, back: () -> Unit, layout: () -> Unit) {
    val appearance = state.appearance
    StudioGearSubPage(stringResource(Res.string.settings_view_display), back) {
        SettingsCard {
            PaintingQuickSliderMode(state.quickSliderMode) { state.quickSliderMode = it }
            SettingsInnerDivider()
            PaintingViewSliderStyle(appearance.panels.sliderStyle) {
                appearance.panels = appearance.panels.copy(sliderStyle = it)
            }
            SettingsInnerDivider()
            PaintingPanelPinningSwitch(state.style.panelPinning) {
                state.applyStyle(state.style.copy(panelPinning = it))
            }
            SettingsInnerDivider()
            PaintingPanelEvasionSwitch(appearance.autoHidePanelsOnStroke) { appearance.autoHidePanelsOnStroke = it }
            SettingsInnerDivider()
            PaintingLayerHeaderSwitch(state.layerHeaderInheritAlpha) { state.layerHeaderInheritAlpha = it }
        }
        SettingsCard {
            StudioRotationSettings(state)
            SettingsInnerDivider()
            PaintingViewSampling(
                appearance.magnificationInterpolation, { appearance.magnificationInterpolation = it },
                appearance.pixelGridEnabled, { appearance.pixelGridEnabled = it },
            )
            SettingsInnerDivider()
            StudioSwitchItem(stringResource(Res.string.settings_undo_toast), state.history.toastEnabled) {
                state.history.toastEnabled = it
            }
            SettingsInnerDivider()
            PaintingUndoBarSwitch(state.history.barEnabled, state.history::updateBarEnabled)
            SettingsInnerDivider()
            PaintingLayerFlashSwitch(state.layerFlash.enabled) { state.layerFlash.enabled = it }
            SettingsInnerDivider()
            PaintingBrushCanvasLimitSwitch(state.brushSizeScalesWithCanvas, MAX_PRESET_DIAMETER.toInt()) {
                state.brushSizeScalesWithCanvas = it
            }
        }
        SettingsCard {
            PaintingSettingNavRow(
                stringResource(Res.string.settings_layout), painterResource(Res.drawable.ic_settings), layout,
            )
        }
    }
}

@Composable
internal fun StudioGearColor(state: StudioState, back: () -> Unit) {
    val sample = state.sampling
    StudioGearSubPage(stringResource(Res.string.settings_color_title), back) {
        SettingsCard {
            PaintingLongPressEyedropper(
                sample.longPressEnabled, { sample.longPressEnabled = it },
                sample.sensitivity, { sample.sensitivity = it },
                sample.longPressDelayMs, state.penOnlyMode,
                state.penModeStylusEyedropperEnabled, { state.penModeStylusEyedropperEnabled = it },
            )
        }
        SettingsCard {
            PaintingLoupeSettings(sample.loupe, { sample.loupe = it }, sample.offset, { sample.offset = it })
        }
        SettingsCard {
            PaintingColorCompareSwitch(state.appearance.colorWheelCompareEnabled) {
                state.appearance.colorWheelCompareEnabled = it
            }
        }
    }
}
