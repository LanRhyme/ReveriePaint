// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.*
import com.reverie.paint.model.Point2D
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun TimelineShiftButton(state: StudioState) {
    val animation = state.animation
    val active = animation.tracing
    if (!active && !animation.shiftAvailable) return
    val available = !state.shiftFrames().empty
    val label = stringResource(Res.string.anim_shift_trace)
    val hint = if (available || active) label else stringResource(Res.string.timeline_shift_missing)
    RevoTooltip(hint) {
        PaintingRailIcon(
            rememberVectorPainter(Icons.Rounded.ControlCamera), label, { state.toggleShiftTrace() },
            enabled = if (active) !state.busy else available && state.timelineReady(), selected = active,
        )
    }
}

/** Always keep Done and numeric adjustment accessible even when the canvas is narrower than the labels. */
@Composable
internal fun ShiftTraceControls(state: StudioState, modifier: Modifier = Modifier) {
    val animation = state.animation
    if (!animation.tracing) return
    val frames = state.shiftFrames()
    val shift = animation.shiftTrace.availableSide(frames)
    val enabled = !frames.empty && state.timelineReady() && animation.shiftAvailable
    val colors = RevoTheme.colors
    val shape = RevoTheme.current.cardShape
    var expanded by remember(animation) { mutableStateOf(false) }
    Column(
        modifier.padding(horizontal = 6.dp).widthIn(max = 444.dp).clip(shape).background(colors.panelHi.copy(.96f))
            .border(1.dp, colors.border.copy(.5f), shape).blockPainting(state.panelEvasion).padding(5.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                if (frames.empty) {
                    Text(stringResource(Res.string.timeline_shift_missing), color = colors.text, fontSize = 12.sp)
                } else {
                    for (target in ShiftTraceTarget.entries) {
                        val previous = target == ShiftTraceTarget.PREV
                        val title = stringResource(
                            if (previous) Res.string.timeline_shift_trace_prev
                            else Res.string.timeline_shift_trace_next,
                        )
                        val time = frames.time(target)
                        val label = if (time == null) title else title + " · " + (time + 1)
                        Box(Modifier.size(7.dp).background(target.color, CircleShape))
                        RevoChip(
                            label, { animation.shiftTrace = shift.copy(target = target) },
                            Modifier.semantics { contentDescription = title },
                            selected = shift.target == target, enabled = enabled && time != null,
                        )
                    }
                    val align = shift.gestureMode == ShiftTraceGestureMode.ALIGN_FRAME
                    val title = if (align) Res.string.timeline_shift_trace_align
                        else Res.string.timeline_shift_trace_move_canvas
                    RevoTooltip(stringResource(Res.string.timeline_shift_gesture)) {
                        RevoChip(
                            stringResource(title), {
                                val mode = if (align) ShiftTraceGestureMode.MOVE_CANVAS
                                    else ShiftTraceGestureMode.ALIGN_FRAME
                                animation.shiftTrace = shift.copy(gestureMode = mode)
                            }, selected = align, enabled = enabled,
                        )
                    }
                }
            }
            ActionIcon(
                Icons.Rounded.Tune, stringResource(Res.string.timeline_shift_values),
                enabled, selected = expanded,
            ) { expanded = !expanded }
            ActionIcon(
                Icons.Rounded.RestartAlt, stringResource(Res.string.common_reset),
                enabled && shift.selected != ShiftTransform(),
            ) { animation.shiftTrace = shift.reset(shift.target) }
            ActionIcon(Icons.Rounded.Check, stringResource(Res.string.common_done), !state.busy) {
                state.toggleShiftTrace()
            }
        }
        if (expanded && !frames.empty) {
            key(shift.target, state.document.current?.id, frames.time(shift.target)) {
                ShiftTraceValues(state.document, shift.selected, enabled) { transform ->
                    if (animation.tracing && animation.shiftTrace.target == shift.target && state.timelineReady()) {
                        animation.shiftTrace = animation.shiftTrace.replaceSelected(transform)
                    }
                }
            }
        }
    }
}

@Composable
private fun ShiftTraceValues(
    document: StudioDocument,
    transform: ShiftTransform,
    enabled: Boolean,
    apply: (ShiftTransform) -> Unit,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
        val x = document.width.toFloat().coerceAtLeast(1f)
        val y = document.height.toFloat().coerceAtLeast(1f)
        val point = transform.translation
        MotionSlider(Res.string.anim_motion_x, point.x, -x..x, "px", enabled, apply, {}, apply, reset = 0f) {
            transform.copy(translation = Point2D(it, point.y))
        }
        MotionSlider(Res.string.anim_motion_y, point.y, -y..y, "px", enabled, apply, {}, apply, reset = 0f) {
            transform.copy(translation = Point2D(point.x, it))
        }
        MotionSlider(
            Res.string.anim_motion_size, transform.scale * 100f, 5f..500f, "%", enabled, apply, {}, apply,
            bounds = 5f..2000f, reset = 100f,
        ) { transform.copy(scale = it / 100f) }
        MotionSlider(
            Res.string.timeline_camera_rotation, transform.rotation, -180f..180f, "°", enabled, apply, {}, apply,
            bounds = -180f..180f, reset = 0f,
        ) { transform.copy(rotation = it) }
        Text(stringResource(Res.string.timeline_shift_gesture), color = RevoTheme.colors.subText, fontSize = 12.sp)
    }
}
