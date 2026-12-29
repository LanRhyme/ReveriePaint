// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BackKeyAction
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.GestureAction
import com.reverie.paint.model.GestureConfig
import com.reverie.paint.model.GestureTrigger
import com.reverie.paint.model.RotationSnap
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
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

// Desktop persists these two bindings separately. Keep Android's trigger order for reverse lookup.
internal fun StudioSampling.gestureConfig(): GestureConfig = multiFinger
    .withTriggerMapping(GestureTrigger.SINGLE_FINGER_LONG_PRESS, GestureAction.fromId(longPressAction.id))
    .withTriggerMapping(GestureTrigger.SINGLE_FINGER_DOUBLE_TAP, GestureAction.fromId(doubleTapAction.id))

internal fun StudioSampling.touchSlideMenuEnabled(): Boolean =
    multiFinger.getActionForTrigger(GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE) == GestureAction.QUICK_MENU &&
        gestureConfig().getTrigger(GestureAction.QUICK_MENU) == GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE

@Composable
internal fun StudioGestureSettings(state: StudioState, back: () -> Unit) {
    val appearance = state.appearance
    val options = appearance.gestures
    val colors = RevoTheme.colors
    val sampling = state.sampling
    val config = remember(sampling.multiFinger, sampling.longPressAction, sampling.doubleTapAction) {
        sampling.gestureConfig()
    }
    var customizing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val resetMessage = stringResource(Res.string.gesture_reset_defaults_done)
    var revision by remember { mutableLongStateOf(0L) }
    fun showNotice(message: String) {
        notice = message
        revision++
    }
    if (customizing) {
        StudioCanvasMenuCustomizeDialog(state.canvasMenu) { customizing = false }
    }
    Box {
        StudioGearSubPage(stringResource(Res.string.settings_gestures), back) {
            PaintingGestureControls(
                config = config,
                brushSlideAdjustEnabled = sampling.brushSlideAdjustEnabled,
                onBrushSlideAdjust = { sampling.brushSlideAdjustEnabled = it },
                onChange = sampling::bindGesture,
                onConflict = ::showNotice,
                onCustomize = { customizing = true },
                onReset = {
                    appearance.gestures = CanvasGestureOptions()
                    sampling.longPressAction = CanvasLongPress.Eyedropper
                    sampling.doubleTapAction = CanvasDoubleTap.SelectLayer
                    sampling.multiFinger = GestureConfig()
                    sampling.continuousUndo = true
                    showNotice(resetMessage)
                },
                holdLayerDescription = Res.string.gesture_layer_pick_hold_desc,
            )
            SettingsCard {
                GestureSwitch(
                    Res.string.settings_pen_mode_single_finger_pan_title,
                    Res.string.settings_pen_mode_single_finger_pan_desc,
                    state.penModeSingleFingerPanEnabled, { state.penModeSingleFingerPanEnabled = it },
                )
                SettingsInnerDivider()
                PaintingBackKeySelector(state.backKeyAction) { state.backKeyAction = it }
                SettingsInnerDivider()
                PaintingContinuousUndoSwitch(sampling.continuousUndo) { sampling.continuousUndo = it }
            }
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
        }
        PaintingActionToast<DrawableResource>(
            notice, null, revision, onTimeout = { notice = null }, painter = { painterResource(it) },
            modifier = Modifier.align(Alignment.TopCenter),
        )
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

private val triggerLabels = mapOf(
    GestureTrigger.TWO_FINGER_TAP to Res.string.gesture_trigger_two_finger_tap,
    GestureTrigger.TWO_FINGER_DOUBLE_TAP to Res.string.gesture_trigger_two_finger_double_tap,
    GestureTrigger.TWO_FINGER_LONG_PRESS to Res.string.gesture_trigger_two_finger_long_press,
    GestureTrigger.THREE_FINGER_TAP to Res.string.gesture_trigger_three_finger_tap,
    GestureTrigger.THREE_FINGER_DOUBLE_TAP to Res.string.gesture_trigger_three_finger_double_tap,
    GestureTrigger.THREE_FINGER_LONG_PRESS to Res.string.gesture_trigger_three_finger_long_press,
    GestureTrigger.QUICK_PINCH to Res.string.gesture_trigger_quick_pinch,
    GestureTrigger.THREE_FINGER_SWIPE_DOWN to Res.string.gesture_trigger_three_finger_swipe_down,
    GestureTrigger.FOUR_FINGER_TAP to Res.string.gesture_trigger_four_finger_tap,
    GestureTrigger.SINGLE_FINGER_LONG_PRESS to Res.string.gesture_trigger_single_finger_long_press,
    GestureTrigger.SINGLE_FINGER_DOUBLE_TAP to Res.string.gesture_trigger_single_finger_double_tap,
    // Older profiles may refer to these triggers in the already-assigned hint.
    GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE to Res.string.gesture_trigger_single_finger_touch_slide,
    GestureTrigger.THREE_FINGER_SLIDE to Res.string.gesture_trigger_three_finger_slide,
    GestureTrigger.THREE_FINGER_SWIPE_UP to Res.string.gesture_trigger_three_finger_swipe_up,
    GestureTrigger.THREE_FINGER_SWIPE_LEFT to Res.string.gesture_trigger_three_finger_swipe_left,
    GestureTrigger.THREE_FINGER_SWIPE_RIGHT to Res.string.gesture_trigger_three_finger_swipe_right,
)

private data class GestureChoice(
    val label: StringResource,
    val description: StringResource,
    val icon: DrawableResource,
)

private val gestureChoices = mapOf(
    GestureAction.UNDO to GestureChoice(
        Res.string.gesture_action_undo, Res.string.gesture_action_undo_desc, Res.drawable.ic_undo,
    ),
    GestureAction.REDO to GestureChoice(
        Res.string.gesture_action_redo, Res.string.gesture_action_redo_desc, Res.drawable.ic_redo,
    ),
    GestureAction.FULLSCREEN to GestureChoice(
        Res.string.gesture_action_fullscreen, Res.string.gesture_action_fullscreen_desc, Res.drawable.ic_focus_view,
    ),
    GestureAction.FLIP_CANVAS_H to GestureChoice(
        Res.string.gesture_action_flip_canvas_h, Res.string.gesture_action_flip_canvas_h_desc,
        Res.drawable.ic_flip_horizontal,
    ),
    GestureAction.FLIP_CANVAS_V to GestureChoice(
        Res.string.gesture_action_flip_canvas_v, Res.string.gesture_action_flip_canvas_v_desc,
        Res.drawable.ic_flip_vertical,
    ),
    GestureAction.TOGGLE_ERASER to GestureChoice(
        Res.string.gesture_action_toggle_eraser, Res.string.gesture_action_toggle_eraser_desc, Res.drawable.ic_eraser,
    ),
    GestureAction.CLEAR_LAYER to GestureChoice(
        Res.string.gesture_action_clear_layer, Res.string.gesture_action_clear_layer_desc, Res.drawable.ic_clear_layer,
    ),
    GestureAction.BRUSH_SLIDE_ADJUST to GestureChoice(
        Res.string.gesture_action_brush_slide_adjust, Res.string.gesture_action_brush_slide_adjust_desc,
        Res.drawable.ic_sliders,
    ),
    GestureAction.NEW_LAYER to GestureChoice(
        Res.string.gesture_action_new_layer, Res.string.gesture_action_new_layer_desc, Res.drawable.ic_plus,
    ),
    GestureAction.LOCK_VIEW to GestureChoice(
        Res.string.gesture_action_lock_view, Res.string.gesture_action_lock_view_desc, Res.drawable.ic_lock,
    ),
    GestureAction.QUICK_MENU to GestureChoice(
        Res.string.gesture_action_quick_menu, Res.string.gesture_action_quick_menu_desc, Res.drawable.ic_brush_quick,
    ),
    GestureAction.FIT_CANVAS to GestureChoice(
        Res.string.gesture_action_fit_canvas, Res.string.gesture_action_fit_canvas_desc, Res.drawable.ic_refresh,
    ),
    GestureAction.RESET_ROTATION to GestureChoice(
        Res.string.gesture_action_reset_rotation, Res.string.gesture_action_reset_rotation_desc,
        Res.drawable.ic_rotate_cw,
    ),
    GestureAction.SELECT_LAYER_AT_POINT to GestureChoice(
        Res.string.gesture_action_select_layer_at_point, Res.string.gesture_action_select_layer_at_point_desc,
        Res.drawable.ic_layers,
    ),
    GestureAction.EYEDROPPER to GestureChoice(
        Res.string.gesture_action_eyedropper, Res.string.gesture_action_eyedropper_desc, Res.drawable.ic_picker,
    ),
    GestureAction.ROTATE_HOLD to GestureChoice(
        Res.string.gesture_action_rotate_hold, Res.string.gesture_action_rotate_hold_desc, Res.drawable.ic_rotate_cw,
    ),
    GestureAction.NONE to GestureChoice(
        Res.string.gesture_action_none, Res.string.gesture_action_none, Res.drawable.ic_x,
    ),
)

private fun StudioSampling.bindGesture(trigger: GestureTrigger, action: GestureAction) {
    when (trigger) {
        GestureTrigger.SINGLE_FINGER_LONG_PRESS -> longPressAction = checkNotNull(CanvasLongPress.fromId(action.id))
        GestureTrigger.SINGLE_FINGER_DOUBLE_TAP -> doubleTapAction = checkNotNull(CanvasDoubleTap.fromId(action.id))
        else -> multiFinger = multiFinger.withTriggerMapping(trigger, action)
    }
}

@Composable
private fun GestureSwitch(
    title: StringResource,
    description: StringResource,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    gap: Dp = 8.dp,
) {
    val colors = RevoTheme.colors
    val label = stringResource(title)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = gap)) {
            Text(label, color = colors.text, fontSize = 13.sp)
            Text(stringResource(description), color = colors.subText, fontSize = 11.sp)
        }
        RevoSwitch(
            modifier = Modifier.semantics { contentDescription = label },
            checked = checked, onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
fun PaintingBackKeySelector(selected: BackKeyAction, onSelect: (BackKeyAction) -> Unit) {
    val colors = RevoTheme.colors
    val scale = RevoTheme.corners.scale
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(stringResource(Res.string.settings_back_key_title), color = colors.text, fontSize = 13.sp)
        Text(stringResource(Res.string.settings_back_key_desc), color = colors.subText, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().height(32.dp).clip(RevoSmoothCornerShape(8.dp * scale))
                .background(colors.panel).padding(2.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for (action in BackKeyAction.entries) {
                val active = selected == action
                val label = when (action) {
                    BackKeyAction.NONE -> Res.string.settings_back_key_none
                    BackKeyAction.OPEN_SETTINGS -> Res.string.settings_back_key_open_settings
                    BackKeyAction.EXIT -> Res.string.settings_back_key_exit
                }
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(RevoSmoothCornerShape(6.dp * scale))
                        .background(if (active) colors.accent else Color.Transparent)
                        .selectable(active, role = Role.RadioButton) { onSelect(action) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(label), color = if (active) colors.onAccent else colors.subText,
                        fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
fun PaintingContinuousUndoSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    GestureSwitch(
        Res.string.settings_gesture_continuous_undo_title, Res.string.settings_gesture_continuous_undo_desc,
        checked, onCheckedChange,
    )
}

@Composable
fun PaintingGestureControls(
    config: GestureConfig,
    brushSlideAdjustEnabled: Boolean,
    onBrushSlideAdjust: (Boolean) -> Unit,
    onChange: (GestureTrigger, GestureAction) -> Unit,
    onConflict: (String) -> Unit,
    onCustomize: () -> Unit,
    onReset: () -> Unit,
    holdLayerDescription: StringResource = Res.string.gesture_action_select_layer_at_point_desc,
) {
    var choosing by remember { mutableStateOf<GestureTrigger?>(null) }
    Text(
        stringResource(Res.string.gesture_brush_adjust_group), Modifier.padding(start = 4.dp, top = 2.dp),
        color = RevoTheme.colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold,
    )
    SettingsCard {
        GestureSwitch(
            Res.string.brush_slide_adjust_title, Res.string.brush_slide_adjust_desc,
            brushSlideAdjustEnabled, onBrushSlideAdjust, gap = 12.dp,
        )
    }
    PaintingGestureMappings(onReset) {
        for ((index, trigger) in GestureConfig.PRIMARY_TRIGGERS.withIndex()) {
            if (index > 0) SettingsInnerDivider()
            val action = config.getActionForTrigger(trigger) ?: GestureAction.NONE
            val conflict = if (config.isTapConflict(trigger)) {
                stringResource(
                    when (trigger) {
                        GestureTrigger.TWO_FINGER_DOUBLE_TAP, GestureTrigger.TWO_FINGER_LONG_PRESS ->
                            Res.string.gesture_toast_disable_two_finger_tap
                        else -> Res.string.gesture_toast_disable_three_finger_tap
                    },
                )
            } else null
            val display = if (conflict != null) GestureAction.NONE else action
            val option = gestureChoices.getValue(display)
            PaintingGestureTrigger(
                trigger = stringResource(triggerLabels.getValue(trigger)),
                label = stringResource(option.label),
                icon = if (display == GestureAction.NONE) null else painterResource(option.icon),
                disabled = conflict != null,
                disabledHint = if (conflict != null) stringResource(Res.string.gesture_disabled_due_to_tap) else null,
            ) {
                if (conflict != null) onConflict(conflict) else choosing = trigger
            }
            if (trigger == GestureTrigger.THREE_FINGER_SWIPE_DOWN) {
                ThreeFingerSwipeOptions(brushSlideAdjustEnabled, action, onCustomize)
            }
        }
    }
    choosing?.let { trigger ->
        PaintingGestureActionPicker(stringResource(triggerLabels.getValue(trigger)), onDismiss = { choosing = null }) {
            val current = config.getActionForTrigger(trigger) ?: GestureAction.NONE
            for (action in GestureConfig.TRIGGER_SUPPORTED_ACTIONS.getValue(trigger)) {
                val option = gestureChoices.getValue(action)
                val description = if (trigger == GestureTrigger.SINGLE_FINGER_LONG_PRESS &&
                    action == GestureAction.SELECT_LAYER_AT_POINT
                ) holdLayerDescription else option.description
                val bound = config.getTrigger(action).takeUnless { it == trigger || it == GestureTrigger.NONE }
                PaintingGestureActionOption(
                    stringResource(option.label), stringResource(description), painterResource(option.icon),
                    selected = current == action,
                    otherTrigger = bound?.let { stringResource(triggerLabels.getValue(it)) },
                ) {
                    onChange(trigger, action)
                    choosing = null
                }
            }
        }
    }
}

@Composable
private fun ThreeFingerSwipeOptions(brushSlideAdjustEnabled: Boolean, action: GestureAction, onCustomize: () -> Unit) {
    if (brushSlideAdjustEnabled) {
        Text(
            stringResource(Res.string.gesture_three_finger_slide_priority_hint),
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            color = RevoTheme.colors.subText, fontSize = 11.sp,
        )
    }
    if (action == GestureAction.QUICK_MENU) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            RevoTextButton(onClick = onCustomize, contentColor = RevoTheme.colors.accent) {
                Text(stringResource(Res.string.canvas_edit_customize), fontSize = 12.sp)
            }
        }
    }
}
