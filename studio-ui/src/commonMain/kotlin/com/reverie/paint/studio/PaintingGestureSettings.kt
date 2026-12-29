// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.RotationSnap
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

data class CanvasGestureOptions(
    val wheelPercent: Int = 100,
    val rotation: Boolean = true,
    val snapDegrees: Float = RotationSnap.DEFAULT_THRESHOLD_DEGREES,
) {
    companion object {
        val wheelRange = 25..200
        val snapRange = 0f..RotationSnap.MAX_THRESHOLD_DEGREES
    }
}

@Composable
private fun GestureSlider(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    update: (Float) -> Unit,
    readout: @Composable () -> Unit,
) {
    val colors = RevoTheme.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).padding(end = 8.dp), color = colors.text, fontSize = 13.sp)
            readout()
        }
        Spacer(Modifier.height(8.dp))
        RevoSlider(
            modifier = Modifier.height(20.dp).semantics {
                contentDescription = title
                setProgress { next ->
                    if (next.isFinite()) update(next.coerceIn(range))
                    next.isFinite()
                }
            },
            value = value, valueRange = range, onValueChange = update,
        )
    }
}

@Composable
fun PaintingRotationSettings(
    enabled: Boolean,
    toggle: (Boolean) -> Unit,
    threshold: Float,
    update: (Float) -> Unit,
    hint: String? = null,
    readout: @Composable () -> Unit,
) {
    StudioSwitchItem(
        stringResource(Res.string.settings_canvas_rotation), enabled, subtitle = hint, onCheckedChange = toggle,
    )
    if (enabled) {
        SettingsInnerDivider()
        GestureSlider(
            stringResource(Res.string.settings_canvas_rotation_snap), threshold,
            CanvasGestureOptions.snapRange, update, readout,
        )
    }
}

@Composable
internal fun StudioGestureSettings(state: StudioState, back: () -> Unit) {
    val appearance = state.appearance
    val options = appearance.gestures
    val colors = RevoTheme.colors
    StudioGearSubPage(stringResource(Res.string.settings_gestures), back) {
        SettingsCard {
            val range = CanvasGestureOptions.wheelRange
            GestureSlider(
                stringResource(Res.string.settings_wheel_sensitivity),
                options.wheelPercent.toFloat(), range.first.toFloat()..range.last.toFloat(),
                { appearance.gestures = appearance.gestures.copy(wheelPercent = it.roundToInt().coerceIn(range)) },
            ) {
                Text("${options.wheelPercent}%", color = colors.accent, fontSize = 12.sp)
            }
            Text(stringResource(Res.string.settings_wheel_hint), color = colors.subText, fontSize = 11.sp)
        }
        SettingsCard { StudioRotationSettings(state) }
        PaintingGestureMappings(onReset = {
            appearance.gestures = CanvasGestureOptions()
            state.sampling.longPressAction = CanvasLongPress.Eyedropper
        }) {
            StudioLongPressSetting(state.sampling)
        }
    }
}

@Composable
internal fun StudioRotationSettings(state: StudioState) {
    val appearance = state.appearance
    val options = appearance.gestures
    PaintingRotationSettings(
        options.rotation, { appearance.gestures = appearance.gestures.copy(rotation = it) },
        options.snapDegrees,
        { appearance.gestures = appearance.gestures.copy(snapDegrees = it.roundToInt().toFloat()) },
        hint = stringResource(Res.string.settings_rotation_drag_hint),
    ) {
        val label = if (options.snapDegrees <= 0f) stringResource(Res.string.settings_canvas_rotation_snap_off)
        else "±${options.snapDegrees.roundToInt()}°"
        Text(label, color = RevoTheme.colors.accent, fontSize = 12.sp)
    }
}

@Composable
fun PaintingGestureMappings(onReset: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = RevoTheme.colors
    Text(
        stringResource(Res.string.gesture_mappings_title), Modifier.padding(start = 4.dp, top = 4.dp),
        color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold,
    )
    SettingsCard {
        content()
        SettingsInnerDivider()
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center) {
            RevoTextButton(onClick = onReset, contentColor = colors.accent) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(Res.drawable.ic_refresh), null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(Res.string.gesture_reset_defaults), fontSize = 12.sp)
                }
            }
        }
    }
}

/** An unassigned action has no icon. A conflict keeps its click handler to explain how to resolve it. */
@Composable
fun PaintingGestureTrigger(
    trigger: String,
    label: String,
    icon: Painter?,
    disabled: Boolean = false,
    disabledHint: String? = null,
    hint: String? = null,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val inactive = icon == null
    val chipShape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    Row(
        Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(8.dp * RevoTheme.corners.scale))
            .clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(trigger, color = colors.text.copy(alpha = if (disabled) .5f else 1f), fontSize = 13.sp)
            if (disabledHint != null) {
                Text(
                    disabledHint, Modifier.padding(top = 1.dp), color = colors.subText.copy(alpha = .7f),
                    fontSize = 10.sp,
                )
            } else if (hint != null) {
                Text(hint, Modifier.padding(top = 2.dp), color = colors.subText, fontSize = 11.sp, lineHeight = 14.sp)
            }
        }
        Row(
            Modifier.clip(chipShape)
                .background(if (inactive) colors.panelHi.copy(alpha = .4f) else colors.accent.copy(alpha = .15f))
                .border(1.dp, if (inactive) colors.hairline else colors.accent.copy(alpha = .35f), chipShape)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) Icon(icon, null, Modifier.size(13.dp), tint = colors.accent)
            Text(
                label, color = if (inactive) colors.subText.copy(alpha = .7f) else colors.accent,
                fontSize = 12.sp, fontWeight = FontWeight.Medium,
            )
            Icon(
                painterResource(Res.drawable.ic_chevron), null, Modifier.size(14.dp),
                tint = if (inactive) colors.subText.copy(alpha = .4f) else colors.accent,
            )
        }
    }
}

@Composable
fun PaintingGestureActionPicker(trigger: String, onDismiss: () -> Unit, choices: @Composable () -> Unit) {
    val colors = RevoTheme.colors
    val scroll = rememberScrollState()
    RevoDialogSurface(onDismissRequest = onDismiss, modifier = Modifier.widthIn(max = 420.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(
                    stringResource(Res.string.gesture_select_action_title),
                    color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                )
                Text(
                    trigger, Modifier.padding(top = 2.dp), color = colors.accent,
                    fontSize = 12.sp, fontWeight = FontWeight.Medium,
                )
            }
            Column(
                Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalFeatherEdge(scroll, edgeHeight = 16.dp)
                    .verticalScroll(scroll).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                choices()
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(onClick = onDismiss, contentColor = colors.accent) {
                    Text(stringResource(Res.string.close), fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
fun PaintingGestureActionOption(
    label: String,
    description: String,
    icon: Painter,
    selected: Boolean,
    otherTrigger: String? = null,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(8.dp * RevoTheme.corners.scale))
            .background(if (selected) colors.accent.copy(alpha = .12f) else Color.Transparent)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevoRadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Icon(icon, null, Modifier.size(18.dp), tint = if (selected) colors.accent else colors.subText)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label, color = if (selected) colors.accent else colors.text, fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                )
                if (otherTrigger != null) {
                    Spacer(Modifier.width(6.dp))
                    Text("($otherTrigger)", color = colors.subText, fontSize = 11.sp)
                }
            }
            Text(
                description, Modifier.padding(top = 2.dp), color = colors.subText,
                fontSize = 11.sp, lineHeight = 14.sp,
            )
        }
    }
}

private val CanvasLongPress.label get() = when (this) {
    CanvasLongPress.SelectLayer -> Res.string.gesture_action_select_layer_at_point
    CanvasLongPress.Eyedropper -> Res.string.gesture_action_eyedropper
    CanvasLongPress.RotateHold -> Res.string.gesture_action_rotate_hold
    CanvasLongPress.None -> Res.string.gesture_action_none
}

private val CanvasLongPress.description get() = when (this) {
    CanvasLongPress.SelectLayer -> Res.string.gesture_layer_pick_hold_desc
    CanvasLongPress.Eyedropper -> Res.string.gesture_action_eyedropper_desc
    CanvasLongPress.RotateHold -> Res.string.gesture_action_rotate_hold_desc
    CanvasLongPress.None -> Res.string.gesture_action_none
}

private val CanvasLongPress.icon get() = when (this) {
    CanvasLongPress.SelectLayer -> Res.drawable.ic_layers
    CanvasLongPress.Eyedropper -> Res.drawable.ic_picker
    CanvasLongPress.RotateHold -> Res.drawable.ic_rotate_cw
    CanvasLongPress.None -> Res.drawable.ic_x
}

@Composable
private fun StudioLongPressSetting(sampling: StudioSampling) {
    var choosing by remember { mutableStateOf(false) }
    val trigger = stringResource(Res.string.gesture_trigger_single_finger_long_press)
    val current = sampling.longPressAction
    PaintingGestureTrigger(
        trigger, stringResource(current.label),
        if (current == CanvasLongPress.None) null else painterResource(current.icon),
    ) { choosing = true }
    if (choosing) {
        PaintingGestureActionPicker(trigger, onDismiss = { choosing = false }) {
            for (action in listOf(CanvasLongPress.Eyedropper, CanvasLongPress.SelectLayer, CanvasLongPress.RotateHold, CanvasLongPress.None)) {
                PaintingGestureActionOption(
                    stringResource(action.label), stringResource(action.description), painterResource(action.icon),
                    selected = current == action,
                ) {
                    sampling.longPressAction = action
                    choosing = false
                }
            }
        }
    }
}
