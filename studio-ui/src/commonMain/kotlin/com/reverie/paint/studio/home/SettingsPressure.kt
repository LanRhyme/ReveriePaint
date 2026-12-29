// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

@Composable
fun StylusTouchSettings(
    penMode: Boolean,
    onPenMode: (Boolean) -> Unit,
    singleFingerPan: Boolean,
    onSingleFingerPan: (Boolean) -> Unit,
    extra: RevoSettingGroupScope.() -> Unit = {},
) {
    val pen = stringResource(Res.string.settings_pen_mode)
    val pan = stringResource(Res.string.settings_pen_mode_single_finger_pan_title)
    val highlight = LocalSettingsSelection.current?.highlightTitle
    RevoSettingGroup {
        settingsRow(pen, highlight == pen) { title ->
            RevoSettingSwitch(
                title = title, icon = { Icon(Icons.Rounded.Edit, null, Modifier.size(22.dp)) },
                summary = stringResource(Res.string.stylus_pen_mode_desc),
                checked = penMode, onCheckedChange = onPenMode,
            )
        }
        settingsRow(pan, highlight == pan) { title ->
            RevoSettingSwitch(
                title = title, icon = { Icon(painterResource(Res.drawable.ic_hand), null, Modifier.size(22.dp)) },
                summary = stringResource(Res.string.settings_pen_mode_single_finger_pan_desc),
                checked = singleFingerPan, onCheckedChange = onSingleFingerPan,
            )
        }
        extra()
    }
}

@Composable
fun SimulatedPressureSettings(
    enabled: Boolean,
    influence: Float,
    fingerOnly: Boolean,
    onEnabled: (Boolean) -> Unit,
    onInfluence: (Float) -> Unit,
    onFingerOnly: (Boolean) -> Unit,
) {
    val title = stringResource(Res.string.setting_speed_simulated_pressure_title)
    val strength = stringResource(Res.string.setting_speed_pressure_influence_title)
    val finger = stringResource(Res.string.setting_speed_pressure_finger_only_title)
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val motion = RevoTheme.motion
    SettingsSection(title)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        RevoSettingCard(
            modifier = Modifier.settingsAnchor(title), first = true, last = !enabled,
            highlighted = highlight == title,
        ) {
            RevoSettingSwitch(
                title = title, icon = { Icon(Icons.Rounded.Speed, null) },
                summary = stringResource(Res.string.setting_speed_simulated_pressure_desc),
                checked = enabled, onCheckedChange = onEnabled,
            )
        }
        AnimatedVisibility(enabled, enter = motion.expandEnter(), exit = motion.collapseExit()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                RevoSettingCard(
                    modifier = Modifier.settingsAnchor(strength), first = false, last = false,
                    highlighted = highlight == strength,
                ) {
                    RevoSettingSlider(
                        title = strength, icon = { Icon(Icons.Rounded.Speed, null) },
                        summary = stringResource(Res.string.setting_speed_pressure_influence_desc),
                        value = influence, valueRange = .05f..1f, valueText = "${(influence * 100).roundToInt()}%",
                        onValueChange = onInfluence,
                    )
                }
                RevoSettingCard(
                    modifier = Modifier.settingsAnchor(finger), first = false, last = true,
                    highlighted = highlight == finger,
                ) {
                    RevoSettingSwitch(
                        title = finger,
                        icon = { Icon(painterResource(Res.drawable.ic_hand), null, Modifier.size(22.dp)) },
                        summary = stringResource(Res.string.setting_speed_pressure_finger_only_desc),
                        checked = fingerOnly, onCheckedChange = onFingerOnly,
                    )
                }
            }
        }
    }
}

@Composable
fun PressureResponseSettings(
    smoothing: Float,
    onSmoothing: (Float) -> Unit,
    curveEditor: (@Composable () -> Unit)? = null,
) {
    val curve = stringResource(Res.string.stylus_curve_mapping)
    val title = stringResource(Res.string.stylus_pressure_smoothing_title)
    val highlight = LocalSettingsSelection.current?.highlightTitle
    SettingsSection(stringResource(Res.string.stylus_curve_title))
    RevoSettingGroup {
        if (curveEditor != null) {
            settingsRow(curve, highlight == curve) {
                RevoSettingItem(
                    title = it, icon = { Icon(Icons.Rounded.Timeline, null) },
                    summary = stringResource(Res.string.stylus_curve_mapping_desc), below = { curveEditor() },
                )
            }
        }
        settingsRow(title, highlight == title) {
            RevoSettingSlider(
                title = it, icon = { Icon(Icons.Rounded.Timeline, null) },
                summary = stringResource(Res.string.stylus_pressure_smoothing_desc),
                value = smoothing, valueText = "${(smoothing * 100).roundToInt()}%", onValueChange = onSmoothing,
            )
        }
    }
}
