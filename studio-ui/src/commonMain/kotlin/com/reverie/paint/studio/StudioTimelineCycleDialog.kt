// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun TimelineCycleButton(state: StudioState, timeline: RasterTimeline, tools: TimelineTools) {
    val selection = state.animation.selection.forTrack(tools)
    var open by remember(tools, selection) { mutableStateOf(false) }
    val enabled = state.timelineReady()
    ActionIcon(
        Icons.Rounded.RepeatOne, stringResource(Res.string.timeline_cycles), enabled,
        selected = timeline.cycles.isNotEmpty(),
    ) { open = true }
    if (open && enabled) {
        TimelineCycleDialog(timeline, timeline.cycleRange(selection), dismiss = { open = false }) {
            if (tools.dispatch(state, it)) open = false
        }
    }
}

@Composable
internal fun TimelineCycleLength(count: Int, fps: Int) {
    Text(
        stringResource(Res.string.timeline_cycle_length, count, playbackSeconds(count, fps)),
        color = RevoTheme.colors.accent, fontSize = 12.sp,
    )
}

@Composable
private fun TimelineCycleDialog(
    timeline: RasterTimeline, range: IntRange, dismiss: () -> Unit, submit: (TimelineEdit.Cycles) -> Unit,
) {
    DismissBeforeLeaving(dismiss)
    val cycles = timeline.cycles
    val colors = RevoTheme.colors
    var editing by remember {
        mutableStateOf(cycles.firstOrNull { it.startFrame == range.first && it.endFrame == range.last })
    }
    var removal by remember { mutableStateOf<AnimationCycle?>(null) }
    var first by remember(editing) { mutableStateOf(((editing?.startFrame ?: range.first) + 1).toString()) }
    var last by remember(editing) { mutableStateOf(((editing?.endFrame ?: range.last) + 1).toString()) }
    var plays by remember(editing) { mutableStateOf((editing?.plays ?: 2).toString()) }
    val pending = removal
    if (pending != null) {
        RevoConfirmDialog(
            title = stringResource(Res.string.timeline_cycle_remove),
            message = cycleLabel(pending),
            confirmText = stringResource(Res.string.common_delete),
            cancelText = stringResource(Res.string.cancel),
            onConfirm = { submit(TimelineEdit.Cycles(cycles - pending)) },
            onDismissRequest = { removal = null },
            isDestructive = true,
        )
        return
    }
    val plan = remember(first, last, plays, editing) {
        timeline.planCycle(first.frameTime(), last.frameTime(), plays.toIntOrNull(), editing)
    }
    val scroll = rememberLazyListState()
    LaunchedEffect(editing) { scroll.scrollToItem(0) }
    RevoDialogSurface(dismiss, maxWidth = 456.dp) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false), state = scroll,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        stringResource(Res.string.timeline_cycles), fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp, color = colors.text,
                    )
                    Text(stringResource(Res.string.timeline_cycle_hint), color = colors.subText, fontSize = 13.sp)
                    val current = editing
                    if (current != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(cycleLabel(current), Modifier.weight(1f), color = colors.accent, fontSize = 13.sp)
                            RevoTextButton({ editing = null }) { Text(stringResource(Res.string.timeline_cycle_add)) }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimelineFrameInput(Res.string.timeline_start, first, Modifier.weight(1f)) { first = it }
                        TimelineFrameInput(Res.string.timeline_end, last, Modifier.weight(1f)) { last = it }
                    }
                    CyclePlays(plays) { plays = it }
                    if (plan.error != null) {
                        Text(stringResource(plan.error), color = colors.error, fontSize = 13.sp)
                    } else if (plan.count != null) {
                        Text(
                            stringResource(Res.string.timeline_range, timeline.first + 1, timeline.last + 1),
                            color = colors.subText, fontSize = 13.sp,
                        )
                        TimelineCycleLength(plan.count, timeline.fps)
                    }
                    if (cycles.isNotEmpty()) {
                        Text(
                            stringResource(Res.string.timeline_cycle_existing, cycles.size),
                            color = colors.subText, fontSize = 12.sp,
                        )
                    }
                }
            }
            items(cycles, key = { it.startFrame }) { cycle ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RevoTextButton({ editing = cycle }, Modifier.weight(1f), primary = editing == cycle) {
                        Text(cycleLabel(cycle))
                    }
                    ActionIcon(
                        Icons.Rounded.DeleteOutline,
                        stringResource(Res.string.timeline_cycle_delete, cycle.startFrame + 1, cycle.endFrame + 1),
                    ) { removal = cycle }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        TimelineCommitRow(plan.change, dismiss, submit)
    }
}

@Composable
internal fun cycleLabel(cycle: AnimationCycle) = stringResource(
    Res.string.timeline_cycle_item, cycle.startFrame + 1, cycle.endFrame + 1, cycle.plays,
)

@Composable
private fun CyclePlays(plays: String, update: (String) -> Unit) {
    val n = plays.toIntOrNull() ?: 0
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ActionIcon(Icons.Rounded.Remove, stringResource(Res.string.timeline_cycle_less), n > 2) {
            update((n - 1).coerceAtMost(AnimationCycleModel.MAX_PLAYS).toString())
        }
        TimelineFrameInput(Res.string.timeline_cycle_plays, plays, Modifier.weight(1f), update)
        ActionIcon(
            Icons.Rounded.Add, stringResource(Res.string.timeline_cycle_more), n < AnimationCycleModel.MAX_PLAYS,
        ) { update((n + 1).coerceAtLeast(2).toString()) }
    }
}
