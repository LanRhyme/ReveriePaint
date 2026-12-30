// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

private val TimelinePrompt.title get() = when (this) {
    TimelinePrompt.Seek -> Res.string.timeline_jump
    TimelinePrompt.Settings -> Res.string.timeline_settings
    TimelinePrompt.Transfer -> Res.string.timeline_transfer
    TimelinePrompt.Delete -> Res.string.timeline_delete
    TimelinePrompt.Tag -> Res.string.timeline_tag
    TimelinePrompt.Hold -> Res.string.timeline_hold
}

internal fun String.frameTime() = toIntOrNull()?.takeIf { it in 1..MAX_TIMELINE_TIME + 1 }?.minus(1)

@Composable
internal fun TimelineFrameInput(
    title: StringResource, value: String, modifier: Modifier = Modifier, change: (String) -> Unit,
) {
    TimelineFrameInput(title, value, modifier, 7, change)
}

@Composable
internal fun TimelineFrameInput(
    title: StringResource, value: String, modifier: Modifier, digits: Int, change: (String) -> Unit,
) {
    val label = stringResource(title)
    RevoTextInput(
        value, { if (it.length <= digits && it.all { digit -> digit in '0'..'9' }) change(it) }, label,
        modifier.semantics { contentDescription = label }, label = label,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
internal fun TimelineEditDialog(
    prompt: TimelinePrompt,
    timeline: RasterTimeline,
    tools: TimelineTools,
    dismiss: () -> Unit,
    submit: (TimelineEdit) -> Unit,
) {
    DismissBeforeLeaving(dismiss)
    val colors = RevoTheme.colors
    var target by remember(prompt) {
        val initial = when (prompt) {
            TimelinePrompt.Transfer -> tools.insertion?.plus(1)
            TimelinePrompt.Hold -> tools.track?.lastHold
            else -> timeline.current + 1
        }
        mutableStateOf(initial?.toString().orEmpty())
    }
    var tag by remember { mutableIntStateOf(tools.exposure?.tag ?: 0) }
    RevoDialogSurface(dismiss, maxWidth = 440.dp) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(prompt.title), color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            if (prompt != TimelinePrompt.Settings && prompt != TimelinePrompt.Seek) {
                val source = if (prompt == TimelinePrompt.Hold) tools.track?.frames?.last() else tools.exposure
                if (source != null) {
                    Text(
                        stringResource(Res.string.timeline_source, tools.layer?.name.orEmpty(), source.time + 1),
                        color = colors.subText, fontSize = 13.sp,
                    )
                }
            }
            when (prompt) {
                TimelinePrompt.Settings -> PlaybackSettings(timeline, dismiss, submit)
                TimelinePrompt.Seek -> {
                    val time = target.frameTime()
                    TimelineFrameInput(Res.string.timeline_target, target) { target = it }
                    val edit = time?.takeUnless { it == timeline.current }?.let { TimelineEdit.Seek(it) }
                    TimelineCommitRow(edit, dismiss, submit, Res.string.confirm)
                }
                TimelinePrompt.Transfer -> {
                    val time = target.frameTime()
                    val move = tools.transfer(time, copy = false)
                    val copy = tools.transfer(time, copy = true)
                    TimelineFrameInput(Res.string.timeline_target, target) { target = it }
                    if (time != null && tools.track?.frameAt(time)?.time == time) {
                        Text(stringResource(Res.string.timeline_occupied), color = colors.subText, fontSize = 13.sp)
                    } else if (time != null && (move == null || copy == null)) {
                        Text(stringResource(Res.string.timeline_limit), color = colors.subText, fontSize = 13.sp)
                    }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
                        RevoTextButton({ copy?.let(submit) }, enabled = copy != null) {
                            Text(stringResource(Res.string.timeline_copy))
                        }
                        RevoButton({ move?.let(submit) }, enabled = move != null) {
                            Text(stringResource(Res.string.timeline_move))
                        }
                    }
                }
                TimelinePrompt.Hold -> {
                    TimelineFrameInput(Res.string.timeline_hold_length, target) { target = it }
                    val change = tools.hold(target.toIntOrNull())
                    if (change == null && target.toIntOrNull() != tools.track?.lastHold) {
                        Text(stringResource(Res.string.timeline_limit), color = colors.subText, fontSize = 13.sp)
                    }
                    TimelineCommitRow(change, dismiss, submit)
                }
                TimelinePrompt.Tag -> {
                    RevoSegmentedBar(
                        count = 4, selectedIndex = tag, onSelect = { tag = it },
                        modifier = Modifier.fillMaxWidth().height(58.dp),
                    ) { index, selected ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            val swatch = timelineTagColor(index, if (selected) colors.onAccent else colors.subText)
                            Box(Modifier.size(11.dp).background(swatch, CircleShape))
                            Text(
                                stringResource(timelineTagTitle(index)), fontSize = 12.sp,
                                color = if (selected) colors.onAccent else colors.text,
                            )
                        }
                    }
                    TimelineCommitRow(tools.tag(tag), dismiss, submit)
                }
                TimelinePrompt.Delete -> TimelineCommitRow(tools.remove(), dismiss, submit, Res.string.common_delete)
            }
        }
    }
}

@Composable
private fun PlaybackSettings(timeline: RasterTimeline, dismiss: () -> Unit, submit: (TimelineEdit) -> Unit) {
    val auto = remember(timeline) { timeline.automaticRange() }
    var fps by remember { mutableStateOf(timeline.fps.toString()) }
    var first by remember { mutableStateOf((timeline.first + 1).toString()) }
    var last by remember { mutableStateOf((timeline.last + 1).toString()) }
    var custom by remember { mutableStateOf(timeline.customRange) }
    TimelineFrameInput(Res.string.timeline_fps, fps) { fps = it }
    RevoSegmentedBar(
        listOf(stringResource(Res.string.timeline_auto), stringResource(Res.string.timeline_custom)),
        if (custom) 1 else 0, { custom = it == 1 },
    )
    if (custom) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimelineFrameInput(Res.string.timeline_start, first, Modifier.weight(1f)) { first = it }
            TimelineFrameInput(Res.string.timeline_end, last, Modifier.weight(1f)) { last = it }
        }
    } else {
        Text(stringResource(Res.string.timeline_range, auto.first + 1, auto.last + 1), color = RevoTheme.colors.subText)
    }
    val settings = timelineSettings(
        fps.toIntOrNull(), if (custom) first.frameTime() else auto.first,
        if (custom) last.frameTime() else auto.last, custom,
    )
    val change = settings?.takeIf { timeline.fitsPlayback(it.first, it.last) }
    if (change == null) {
        val reason = if (settings == null) Res.string.timeline_invalid_range else Res.string.timeline_cycle_limit
        Text(stringResource(reason), color = RevoTheme.colors.subText, fontSize = 13.sp)
    }
    TimelineCommitRow(change, dismiss, submit)
}

@Composable
internal fun <T : TimelineEdit> TimelineCommitRow(
    change: T?,
    dismiss: () -> Unit,
    submit: (T) -> Unit,
    label: StringResource = Res.string.common_apply,
) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
        RevoButton({ change?.let(submit) }, enabled = change != null) { Text(stringResource(label)) }
    }
}
