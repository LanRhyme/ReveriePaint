// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun TimelineMediaButton(state: StudioState, tools: TimelineTools) {
    val host = state.animation.onImportMedia ?: return
    val request = remember(tools, host) { TimelineMediaRequest(tools, host) }
    var open by remember(request) { mutableStateOf(false) }
    val title = stringResource(Res.string.timeline_media_title)
    val hint = request.blocked?.let { "$title · ${stringResource(it)}" } ?: title
    ActionIcon(Icons.Rounded.PhotoLibrary, hint, request.ready(state)) { open = true }
    if (open) TimelineMediaDialog(state, request) { open = false }
}

/** Keep the destination and any overwrite consent visible while the format notes scroll. */
@Composable
internal fun TimelineMediaDialog(state: StudioState, request: TimelineMediaRequest, dismiss: () -> Unit) {
    if (!request.ready(state)) {
        LaunchedEffect(request) { dismiss() }
        return
    }
    DismissBeforeLeaving(dismiss)
    val colors = RevoTheme.colors
    var overwrite by remember(request) { mutableStateOf(false) }
    val warning = request.firstOverlap?.let {
        if (request.newTrack) stringResource(Res.string.timeline_media_replace_original)
        else stringResource(Res.string.timeline_media_overwrite, it + 1)
    }
    RevoDialogSurface(dismiss, maxWidth = 464.dp) {
        Text(
            stringResource(Res.string.timeline_media_title), color = colors.text,
            fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
        )
        Text(
            stringResource(Res.string.timeline_time, request.time + 1) + " · " + request.name,
            Modifier.padding(vertical = 8.dp), color = colors.accent,
            maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
        )
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (request.newTrack) {
                val hint = if (request.time == 0) Res.string.timeline_media_track else Res.string.timeline_media_keep
                Text(stringResource(hint), color = colors.text, fontSize = 13.sp)
            }
            Text(stringResource(Res.string.timeline_media_images), color = colors.text, fontSize = 13.sp)
            Text(
                stringResource(Res.string.timeline_media_animated, request.fps), color = colors.text, fontSize = 13.sp,
            )
            Text(
                stringResource(Res.string.timeline_media_video, request.videoFps),
                color = colors.text, fontSize = 13.sp,
            )
            if (request.fps > request.videoFps) {
                Text(stringResource(Res.string.timeline_media_fast), color = colors.subText, fontSize = 12.sp)
            }
            Text(
                stringResource(Res.string.timeline_media_limit, request.limit),
                color = colors.subText, fontSize = 12.sp,
            )
        }
        Spacer(Modifier.height(8.dp))
        if (warning != null) {
            Row(
                Modifier.fillMaxWidth().toggleable(overwrite, role = Role.Checkbox) { overwrite = it }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RevoCheckbox(overwrite, null)
                Text(warning, color = if (overwrite) colors.text else colors.error, fontSize = 13.sp)
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
            RevoButton(
                { if (request.submit(state, overwrite)) dismiss() },
                enabled = warning == null || overwrite,
            ) { Text(stringResource(Res.string.timeline_media_choose)) }
        }
    }
}
