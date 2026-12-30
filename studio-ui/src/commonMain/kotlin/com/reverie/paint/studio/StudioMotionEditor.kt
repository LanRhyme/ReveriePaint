// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.LastPage
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.MotionEase
import com.reverie.paint.model.Point2D
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun TimelineMotionButton(state: StudioState, tools: TimelineTools) {
    val motion = remember(tools) { LayerMotionTools(tools) }
    val title = stringResource(Res.string.anim_motion)
    val label = if (motion.editable) title else title + " · " + stringResource(Res.string.anim_motion_unavailable)
    ActionIcon(
        Icons.Rounded.OpenWith, label, enabled = state.timelineReady() && motion.editable,
        selected = motion.keys.isNotEmpty(),
    ) {
        if (motion.editable && tools.document === state.document && tools.timeline === state.animation.timeline) {
            state.animation.motionEditor = tools.layer?.id
        }
    }
}

@Composable
internal fun TimelineMotionHost(state: StudioState, tiles: TileRenderer?) {
    val target = state.animation.motionEditor ?: return
    val tools = remember(state.document, state.animation.timeline) {
        LayerMotionTools(TimelineTools(state.document, state.animation.timeline))
    }
    val dismiss = { state.animation.motionEditor = null }
    if (tools.layer?.id != target || !tools.editable || state.animation.onEdit == null) {
        SideEffect { if (state.animation.motionEditor == target) dismiss() }
        return
    }
    // An undo or a seek invalidates all queued preview frames and outstanding destructive prompts.
    key(tools) { MotionEditor(state, tools, tiles, dismiss) }
}

@Composable
private fun MotionEditor(
    state: StudioState, tools: LayerMotionTools, tiles: TileRenderer?, dismiss: () -> Unit,
) {
    val layer = tools.layer ?: return
    val colors = RevoTheme.colors
    val ready = state.timelineReady()
    var draft by remember { mutableStateOf<LayerPose?>(null) }
    var center by remember { mutableStateOf<Point2D?>(null) }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    var curve by remember { mutableStateOf(false) }
    var removal by remember { mutableStateOf<Boolean?>(null) }
    val request = state.animation.onMotionPreview
    val preview = remember(request) {
        request?.let {
            MotionPreviewQueue(layer.id, it) { bitmap, anchor ->
                image = bitmap
                failed = bitmap == null
                if (anchor != null && draft == null) center = anchor
            }
        }
    }
    DisposableEffect(preview) { onDispose { preview?.close() } }
    LaunchedEffect(preview, draft) { preview?.render(draft) }
    val base = tools.pose(center)
    val pose = draft ?: base
    val update: (LayerPose?) -> Unit = { next -> if (next == null || next.valid()) draft = next }
    val commit: (LayerPose) -> Unit = { next ->
        val accepted = tools.source.dispatch(state, tools.set(next))
        draft = if (accepted && state.busy) next else null
    }
    // A rejected host edit keeps the old snapshot. Always restore its committed values after that round trip.
    LaunchedEffect(ready) { if (ready) draft = null }
    val seek: (Int) -> Unit = { frame ->
        if (tools.source.timeline != null && frame in 0..MAX_TIMELINE_TIME && frame != tools.time) {
            tools.source.dispatch(state, TimelineEdit.Seek(frame))
        }
    }
    DismissBeforeLeaving {
        when {
            removal != null -> removal = null
            curve -> curve = false
            else -> dismiss()
        }
    }

    val all = removal
    if (all != null) {
        val title = if (all) stringResource(Res.string.anim_motion_clear)
            else stringResource(Res.string.anim_motion_delete, tools.time + 1)
        val last = tools.lastTrack && (all || tools.keys.size == 1)
        val message = stringResource(Res.string.anim_motion_remove_hint, layer.name)
        RevoConfirmDialog(
            title = title,
            message = if (last) message + "\n\n" + stringResource(Res.string.timeline_delete_last) else message,
            confirmText = stringResource(Res.string.common_delete),
            cancelText = stringResource(Res.string.common_cancel),
            onConfirm = { if (tools.source.dispatch(state, tools.remove(all))) removal = null },
            onDismissRequest = { removal = null }, isDestructive = true,
        )
        return
    }
    if (curve) {
        MotionCurveEditor(pose.curve, dismiss = { curve = false }) {
            curve = false
            commit(pose.copy(ease = MotionEase.CUSTOM, curve = it))
        }
        return
    }

    val window = LocalWindowInfo.current.containerSize
    val height = with(LocalDensity.current) { window.height.toDp() }
    val wide = with(LocalDensity.current) { window.width.toDp() } >= 800.dp
    val enabled = ready && tools.canSet
    RevoDialogSurface(dismiss, maxWidth = 854.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.anim_motion), color = colors.text,
                fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                layer.name, Modifier.weight(1f), color = colors.subText, maxLines = 1, fontSize = 13.sp,
                overflow = TextOverflow.Ellipsis,
            )
            Text(stringResource(Res.string.timeline_time, tools.time + 1), color = colors.accent, fontSize = 13.sp)
        }
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (tools.source.timeline != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ActionIcon(
                        Icons.Rounded.FirstPage, stringResource(Res.string.anim_motion_prev),
                        ready && tools.previous != null,
                    ) { tools.previous?.let(seek) }
                    Box(Modifier.weight(1f)) { TimelineFrameNavigation(tools.time, ready, seek) }
                    ActionIcon(
                        Icons.AutoMirrored.Rounded.LastPage, stringResource(Res.string.anim_motion_next),
                        ready && tools.next != null,
                    ) { tools.next?.let(seek) }
                }
            } else {
                Text(stringResource(Res.string.anim_motion_start), color = colors.subText, fontSize = 12.sp)
            }
            val controls: @Composable () -> Unit = {
                MotionControls(
                    tools.source.document, pose, enabled, update, release = { draft?.let(commit) }, commit = commit,
                    custom = { curve = true },
                )
            }
            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MotionCanvas(
                        tools, pose, image, tiles, enabled,
                        Modifier.weight(1f).height((height * .45f).coerceIn(250.dp, 405.dp)), update, commit,
                    )
                    Column(Modifier.width(304.dp)) { controls() }
                }
            } else {
                MotionCanvas(
                    tools, pose, image, tiles, enabled,
                    Modifier.fillMaxWidth().height((height * .34f).coerceIn(138.dp, 295.dp)), update, commit,
                )
                controls()
            }
            if (failed || request == null) {
                Text(
                    stringResource(Res.string.anim_motion_preview_unavailable), color = colors.subText, fontSize = 12.sp,
                )
            }
            val hint = when {
                !tools.canSet -> Res.string.anim_motion_limit
                tools.protectLast -> Res.string.timeline_keep_last_track
                else -> Res.string.anim_motion_edit_hint
            }
            Text(stringResource(hint), color = colors.subText, fontSize = 12.sp)
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (tools.keyed) {
                RevoTextButton(
                    { removal = false }, enabled = ready && (!tools.protectLast || tools.keys.size > 1),
                    contentColor = colors.error,
                ) { Text(stringResource(Res.string.anim_motion_delete, tools.time + 1)) }
            } else {
                RevoButton({ commit(pose) }, enabled = enabled) {
                    Text(stringResource(Res.string.anim_motion_add, tools.time + 1))
                }
            }
            if (tools.keys.size > 1) {
                RevoTextButton(
                    { removal = true }, enabled = ready && !tools.protectLast, contentColor = colors.error,
                ) { Text(stringResource(Res.string.anim_motion_clear)) }
            }
            RevoTextButton(dismiss) { Text(stringResource(Res.string.common_close)) }
        }
    }
}
