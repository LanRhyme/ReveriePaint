// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.MotionEase
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.quickSliderFixed
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

private val coordinateRange = -1_000_000f..1_000_000f

internal fun motionNumber(value: Float) = quickSliderFixed(value.toDouble(), 2).trimEnd('0').trimEnd('.')

/** A numeric pivot is in layer coordinates. Keep its projected position fixed, just like dragging the cross. */
internal fun LayerPose.pivot(point: Point2D): LayerPose {
    val mapped = map(point)
    return copy(px = point.x, py = point.y, tx = mapped.x - point.x, ty = mapped.y - point.y)
}

@Composable
internal fun MotionControls(
    document: StudioDocument,
    pose: LayerPose,
    enabled: Boolean,
    preview: (LayerPose) -> Unit,
    release: () -> Unit,
    commit: (LayerPose) -> Unit,
    custom: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.anim_motion_easing), Modifier.weight(1f), color = RevoTheme.colors.subText)
        MotionEaseMenu(pose, enabled, custom, commit)
        ActionIcon(
            Icons.Rounded.RestartAlt, stringResource(Res.string.anim_motion_reset),
            enabled = enabled && (pose.tx != 0f || pose.ty != 0f),
        ) { commit(pose.copy(tx = 0f, ty = 0f)) }
    }
    val x = document.width.toFloat()
    val y = document.height.toFloat()
    MotionSlider(Res.string.anim_motion_x, pose.tx, -x..x, "px", enabled, preview, release, commit) {
        pose.copy(tx = it)
    }
    MotionSlider(Res.string.anim_motion_y, pose.ty, -y..y, "px", enabled, preview, release, commit) {
        pose.copy(ty = it)
    }
    MotionSlider(
        Res.string.anim_motion_size, pose.scale * 100f, 5f..500f, "%", enabled, preview, release, commit,
        bounds = 1f..2000f, reset = 100f,
    ) { pose.copy(scale = it / 100f) }
    MotionSlider(
        Res.string.timeline_camera_rotation, pose.angle, -360f..360f, "°",
        enabled, preview, release, commit, reset = 0f,
    ) { pose.copy(angle = it) }
    MotionSlider(Res.string.anim_motion_px, pose.px, 0f..x, "px", enabled, preview, release, commit) {
        pose.pivot(Point2D(it, pose.py))
    }
    MotionSlider(Res.string.anim_motion_py, pose.py, 0f..y, "px", enabled, preview, release, commit) {
        pose.pivot(Point2D(pose.px, it))
    }
}

@Composable
internal fun <T> MotionSlider(
    title: StringResource,
    value: Float,
    slider: ClosedFloatingPointRange<Float>,
    unit: String,
    enabled: Boolean,
    preview: (T) -> Unit,
    release: () -> Unit,
    commit: (T) -> Unit,
    bounds: ClosedFloatingPointRange<Float> = coordinateRange,
    reset: Float? = null,
    change: (Float) -> T,
) {
    val label = stringResource(title)
    val exact = motionNumber(value) + unit
    Row(Modifier.fillMaxWidth().height(33.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(68.dp), color = RevoTheme.colors.subText, fontSize = 12.sp)
        RevoSlider(
            value.coerceIn(slider), { preview(change(it)) },
            Modifier.weight(1f).semantics { contentDescription = label },
            valueRange = slider, enabled = enabled, onValueChangeFinished = release,
        )
        // Imported keys may exceed the slider's ergonomic bounds. The keypad accepts the full wire range.
        PaintingSliderReadout(
            exact, value, bounds, unit, enabled = enabled, modifier = Modifier.widthIn(min = 65.dp),
        ) { commit(change(it)) }
        if (reset == null) Spacer(Modifier.width(32.dp))
        else ActionIcon(
            Icons.Rounded.RestartAlt, stringResource(Res.string.common_reset) + " · " + label,
            enabled && value != reset,
        ) { commit(change(reset)) }
    }
}

internal val MotionEase.title: StringResource
    get() = when (this) {
        MotionEase.LINEAR -> Res.string.anim_motion_linear
        MotionEase.IN -> Res.string.anim_motion_in
        MotionEase.OUT -> Res.string.anim_motion_out
        MotionEase.SMOOTH -> Res.string.anim_motion_smooth
        MotionEase.HOLD -> Res.string.anim_motion_hold
        MotionEase.CUSTOM -> Res.string.anim_motion_custom
    }

@Composable
private fun MotionEaseMenu(pose: LayerPose, enabled: Boolean, custom: () -> Unit, commit: (LayerPose) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        RevoTextButton({ open = true }, enabled = enabled) {
            Text(stringResource(pose.ease.title), fontSize = 12.sp)
            Icon(Icons.Rounded.ExpandMore, null, Modifier.size(16.dp))
        }
        if (open) {
            val dismiss = { open = false }
            DismissBeforeLeaving(dismiss)
            RevoDropdownMenu(true, dismiss) {
                for (ease in MotionEase.entries) {
                    RevoDropdownMenuItem(
                        stringResource(ease.title), selected = ease == pose.ease,
                        onClick = {
                            dismiss()
                            if (ease == MotionEase.CUSTOM) custom() else commit(pose.copy(ease = ease))
                        },
                    )
                }
            }
        }
    }
}
