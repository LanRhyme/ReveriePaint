// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Visible shortcuts for the active layer. A second click clears only the selected role. */
@Composable
internal fun TimelineMarkerChips(state: StudioState, tools: TimelineTools) {
    val layer = tools.layer ?: return
    val index = tools.document.active
    for (role in TimelineMarker.entries) {
        val selected = tools.marker == role
        val change = tools.toggleMarker(index, role)
        val title = stringResource(if (selected) role.clear else role.assign)
        val reason = if (selected) Res.string.timeline_static_clear_hint
            else tools.markerRestriction(index) ?: Res.string.timeline_static_hint
        val hint = stringResource(reason)
        RevoTooltip("${layer.name} · $title\n$hint") {
            RevoChip(
                stringResource(role.badge), { tools.dispatch(state, change) },
                Modifier.semantics { contentDescription = title; stateDescription = hint },
                selected = selected, enabled = change != null && state.timelineReady(),
            )
        }
    }
}

/** The chevron always toggles. Reselect, long press or right click opens the existing track menu. */
@Composable
internal fun TimelineTrackHeader(
    state: StudioState, tools: TimelineTools, index: Int, animated: Boolean, modifier: Modifier, select: () -> Unit,
) {
    val layer = tools.document.layers[index]
    val selected = tools.document.active == index
    val ready = state.timelineReady()
    val colors = RevoTheme.colors
    var open by remember(tools, index, ready) { mutableStateOf(false) }
    val selection = state.animation.selection.forTrack(tools)
    var conversion by remember(tools, index, ready, selection) { mutableStateOf<TimelineDrawings?>(null) }
    val label = stringResource(Res.string.timeline_track_menu)
    val foldable = layer.node.group && index > 0 && tools.document.layers[index - 1].node.depth > layer.node.depth
    val collapsed = layer.id in state.animation.collapsedGroups
    val groupLabel = if (foldable) {
        stringResource(if (collapsed) Res.string.tl_expand_group else Res.string.tl_collapse_group)
    } else null
    fun toggle() {
        if (tools.toggleGroup(state, index) && !selected) select()
    }
    fun activate() {
        when {
            selected -> open = true
            foldable -> toggle()
            else -> select()
        }
    }
    Box(modifier.fillMaxHeight()) {
        Row(
            Modifier.fillMaxSize().pointerInput(tools, index, ready) {
                if (!ready) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            event.changes.forEach { it.consume() }
                            open = true
                        }
                    }
                }
            }.combinedClickable(
                enabled = ready, onLongClickLabel = label, onLongClick = { open = true },
                onClickLabel = if (selected) label else groupLabel, onClick = ::activate,
            ).padding(start = (6 + layer.node.depth.coerceAtMost(3) * 4).dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (foldable) PaintingGroupChevron(collapsed, ::toggle)
            Text(
                layer.name, Modifier.weight(1f), color = if (selected) colors.accent else colors.text,
                fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            when {
                layer.locked -> Icon(Icons.Rounded.Lock, null, Modifier.size(14.dp), colors.subText)
                !layer.visible -> Icon(Icons.Rounded.VisibilityOff, null, Modifier.size(14.dp), colors.subText)
                layer.node.group -> Icon(Icons.Rounded.Folder, null, Modifier.size(14.dp), colors.subText)
                !animated -> Icon(Icons.Rounded.Image, null, Modifier.size(14.dp), colors.subText)
            }
        }
        if (open) {
            val dismiss = { open = false }
            DismissBeforeLeaving(dismiss)
            RevoDropdownMenu(true, dismiss) {
                val marked = tools.timeline?.markerAt(index)
                val restriction = tools.markerRestriction(index)
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(
                        layer.name, color = colors.text, fontWeight = FontWeight.Medium, fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(restriction ?: Res.string.timeline_static_hint),
                        color = colors.subText, fontSize = 12.sp,
                    )
                }
                if (groupLabel != null) {
                    RevoDropdownMenuItem(groupLabel, onClick = {
                        dismiss()
                        tools.toggleGroup(state, index)
                    })
                }
                if (animated && layer.supportsPaint && marked == null) {
                    val drawing = remember(tools, index, selection) { tools.trackConversion(index, selection) }
                    RevoDropdownMenuItem(
                        stringResource(Res.string.timeline_to_layers), enabled = drawing != null,
                        onClick = {
                            dismiss()
                            conversion = drawing
                        },
                    )
                }
                for (role in TimelineMarker.entries) {
                    val clear = role == marked
                    val change = tools.toggleMarker(index, role)
                    RevoDropdownMenuItem(
                        stringResource(if (clear) role.clear else role.assign),
                        onClick = { if (tools.dispatch(state, change)) dismiss() },
                        selected = clear, enabled = change != null,
                    )
                }
                RevoDropdownMenuItem(
                    stringResource(Res.string.anim_delete_track_confirm),
                    enabled = state.canDeleteTrack(index),
                    onClick = {
                        dismiss()
                        if (tools.document === state.document && tools.timeline === state.animation.timeline) {
                            state.confirmTrackDeletion(index)
                        }
                    },
                )
                if (state.protectsLastTrack(setOf(index))) LastTrackHint()
            }
        }
        conversion?.let { frames ->
            TimelineFrameToolDialog(state, tools, selection, FrameTool.Layers, frames) { conversion = null }
        }
    }
}

@Composable
internal fun LastTrackHint() {
    Text(
        stringResource(Res.string.timeline_keep_last_track),
        Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = RevoTheme.colors.subText, fontSize = 12.sp,
    )
}

/** One continuous band across all exposures. Each time column remains a playhead target. */
@Composable
internal fun TimelineMarkerCell(
    role: TimelineMarker, layer: String, time: Int, current: Boolean, first: Boolean,
    enabled: Boolean, modifier: Modifier, seek: () -> Unit,
) {
    val badge = stringResource(role.badge)
    val position = stringResource(Res.string.timeline_time, time + 1)
    val highlight = if (current) Modifier.border(1.dp, RevoTheme.colors.accent) else Modifier
    Box(
        modifier.fillMaxHeight().then(highlight).semantics { contentDescription = "$layer · $badge · $position" }
            .clickable(enabled, onClick = seek),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxWidth().height(12.dp).background(role.color.copy(.48f)))
        if (first) {
            Text(
                badge, Modifier.background(role.color, RevoTheme.current.cardShape).padding(horizontal = 5.dp),
                color = if (role == TimelineMarker.Background) Color.Black else Color.White,
                fontWeight = FontWeight.SemiBold, fontSize = 11.sp, maxLines = 1,
            )
        }
    }
}
