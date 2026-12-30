// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.AnimationCameraModel
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.quickSliderFixed
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun TimelineCameraButton(
    state: StudioState, timeline: RasterTimeline, tools: TimelineTools, tiles: TileRenderer?,
) {
    // Keep the panel open while a seek or slider release is being acknowledged by the host.
    var open by remember(state.animation) { mutableStateOf(false) }
    ActionIcon(
        Icons.Rounded.Videocam, stringResource(Res.string.timeline_camera), enabled = state.timelineReady(),
        selected = timeline.camera.isNotEmpty() && state.animation.cameraEnabled,
    ) { open = true }
    if (open) CameraDialog(state, timeline, tools, tiles) { open = false }
}

private data class CameraRemoval(val edit: TimelineEdit.Camera, val time: Int? = null)

@Composable
private fun CameraDialog(
    state: StudioState, timeline: RasterTimeline, tools: TimelineTools, tiles: TileRenderer?, dismiss: () -> Unit,
) {
    val colors = RevoTheme.colors
    val time = timeline.current
    val existing = timeline.hasCameraKey(time)
    val full = !existing && timeline.camera.size >= AnimationCameraModel.MAX_KEYS
    val ready = state.timelineReady()
    val pose = remember(time, timeline.camera) { timeline.cameraPose() }
    var draft by remember(timeline, tools.document) { mutableStateOf(pose) }
    var removal by remember(timeline) { mutableStateOf<CameraRemoval?>(null) }
    val scroll = rememberLazyListState()
    LaunchedEffect(time) { scroll.scrollToItem(0) }
    DismissBeforeLeaving { if (removal != null) removal = null else dismiss() }

    val pending = removal
    if (pending != null) {
        val title = pending.time?.let { stringResource(Res.string.timeline_camera_remove, it + 1) }
            ?: stringResource(Res.string.timeline_camera_clear)
        RevoConfirmDialog(
            title = title, message = stringResource(Res.string.timeline_camera_confirm),
            confirmText = stringResource(Res.string.common_delete), cancelText = stringResource(Res.string.cancel),
            onConfirm = { if (tools.dispatch(state, pending.edit)) removal = null },
            onDismissRequest = { removal = null }, isDestructive = true,
        )
        return
    }

    // Local callable references compare equal across recompositions. A newly inserted key can
    // have the same pose as the draft, but the slider must now commit on release to the new track.
    val commit: () -> Unit = {
        tools.dispatch(state, timeline.setCameraKey(draft))
    }
    val release: () -> Unit = {
        // Only an explicit Add can split an interpolated motion with a new camera key.
        if (existing) commit()
    }
    val seek: (Int) -> Unit = { destination ->
        if (destination != time && destination in 0..MAX_TIMELINE_TIME) {
            tools.dispatch(state, TimelineEdit.Seek(destination))
        }
    }

    RevoDialogSurface(dismiss, maxWidth = 488.dp) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false), state = scroll,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(Res.string.timeline_camera), color = colors.text,
                        fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
                    )
                    val label = stringResource(Res.string.timeline_camera_enable)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), color = colors.text, fontSize = 13.sp)
                        RevoSwitch(
                            state.animation.cameraEnabled, { state.animation.cameraEnabled = it },
                            Modifier.semantics { contentDescription = label }, enabled = ready,
                        )
                    }
                    Text(stringResource(Res.string.timeline_camera_hint), fontSize = 12.sp, color = colors.subText)
                    TimelineFrameNavigation(time, ready && draft == pose, seek)
                    if (tiles != null) {
                        val source = IntSize(tools.document.width, tools.document.height)
                        CameraViewfinder(source, draft, Modifier.fillMaxWidth().height(118.dp).background(colors.bg)) {
                            tiles(FilterQuality.Low)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val title = if (existing) Res.string.timeline_camera_key else Res.string.timeline_time
                        Text(
                            stringResource(title, time + 1), Modifier.weight(1f), color = colors.accent,
                            fontWeight = FontWeight.Medium, fontSize = 13.sp,
                        )
                        if (draft != pose) {
                            RevoTextButton({ draft = pose }, enabled = ready) {
                                Text(stringResource(Res.string.cancel))
                            }
                        }
                        ActionIcon(
                            Icons.Rounded.RestartAlt, stringResource(Res.string.common_reset),
                            enabled = ready && !full && draft != CameraKey(time),
                        ) {
                            draft = CameraKey(time)
                            release()
                        }
                    }
                    if (full) {
                        Text(
                            stringResource(Res.string.timeline_camera_full, AnimationCameraModel.MAX_KEYS),
                            fontSize = 12.sp, color = colors.error,
                        )
                    } else {
                        CameraControls(draft, ready, { draft = it }, release)
                        val hint = if (existing) Res.string.timeline_camera_edit else Res.string.timeline_camera_new
                        Text(stringResource(hint), fontSize = 12.sp, color = colors.subText)
                    }
                    if (timeline.camera.isNotEmpty()) {
                        Text(
                            stringResource(Res.string.timeline_camera_keys, timeline.camera.size),
                            fontSize = 13.sp, color = colors.text, fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            items(timeline.camera, key = { it.time }) { key ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RevoTextButton(
                        { seek(key.time) }, Modifier.weight(1f), primary = key.time == time,
                        enabled = ready && draft == pose && key.time != time,
                    ) {
                        Text(
                            stringResource(
                                Res.string.timeline_camera_entry, key.time + 1, cameraNumber(key.tx),
                                cameraNumber(key.ty), cameraNumber(key.scale), cameraNumber(key.rotDeg),
                            ),
                            fontSize = 12.sp,
                        )
                    }
                    ActionIcon(
                        Icons.Rounded.DeleteOutline, stringResource(Res.string.timeline_camera_remove, key.time + 1),
                        enabled = ready && draft == pose,
                    ) {
                        timeline.removeCameraKey(key.time)?.let { removal = CameraRemoval(it, key.time) }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(
                { removal = CameraRemoval(TimelineEdit.Camera(emptyList())) },
                enabled = ready && draft == pose && timeline.camera.isNotEmpty(),
            ) { Text(stringResource(Res.string.timeline_camera_clear)) }
            RevoTextButton(dismiss) { Text(stringResource(Res.string.common_close)) }
            RevoButton(commit, enabled = ready && !full && (!existing || draft != pose)) {
                val title = if (existing) Res.string.common_apply else Res.string.timeline_camera_set
                Text(stringResource(title))
            }
        }
    }
}

@Composable
internal fun TimelineFrameNavigation(time: Int, enabled: Boolean, seek: (Int) -> Unit) {
    var frame by remember(time) { mutableStateOf((time + 1).toString()) }
    val target = frame.frameTime()?.takeUnless { it == time }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ActionIcon(Icons.Rounded.SkipPrevious, stringResource(Res.string.flipbook_back), enabled && time > 0) {
            seek(time - 1)
        }
        TimelineFrameInput(Res.string.timeline_target, frame, Modifier.weight(1f)) { frame = it }
        ActionIcon(Icons.Rounded.MyLocation, stringResource(Res.string.timeline_jump), enabled && target != null) {
            target?.let(seek)
        }
        ActionIcon(
            Icons.Rounded.SkipNext, stringResource(Res.string.flipbook_next), enabled && time < MAX_TIMELINE_TIME,
        ) { seek(time + 1) }
    }
}

@Composable
private fun CameraControls(key: CameraKey, enabled: Boolean, update: (CameraKey) -> Unit, release: () -> Unit) {
    CameraSlider(Res.string.timeline_camera_x, key.tx, -1000f..1000f, "px", enabled, release) {
        update(key.copy(tx = it))
    }
    CameraSlider(Res.string.timeline_camera_y, key.ty, -1000f..1000f, "px", enabled, release) {
        update(key.copy(ty = it))
    }
    CameraSlider(Res.string.timeline_camera_zoom, key.scale, .2f..4f, "×", enabled, release) {
        update(key.copy(scale = it))
    }
    CameraSlider(Res.string.timeline_camera_rotation, key.rotDeg, -180f..180f, "°", enabled, release) {
        update(key.copy(rotDeg = it))
    }
}

private fun cameraNumber(value: Float) = quickSliderFixed(value.toDouble(), 2).trimEnd('0').trimEnd('.')

@Composable
private fun CameraSlider(
    title: StringResource, value: Float, range: ClosedFloatingPointRange<Float>, unit: String,
    enabled: Boolean, release: () -> Unit, update: (Float) -> Unit,
) {
    val label = stringResource(title)
    Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(72.dp), color = RevoTheme.colors.subText, fontSize = 12.sp)
        // Imported keys can be outside the slider range. Editing another component must preserve them.
        RevoSlider(
            value.coerceIn(range), update, Modifier.weight(1f).semantics { contentDescription = label },
            valueRange = range, enabled = enabled, onValueChangeFinished = release,
        )
        PaintingSliderReadout(
            cameraNumber(value) + unit, value, minOf(value, range.start)..maxOf(value, range.endInclusive),
            unit = unit, enabled = enabled, modifier = Modifier.widthIn(min = 68.dp),
        ) {
            update(it)
            release()
        }
    }
}
