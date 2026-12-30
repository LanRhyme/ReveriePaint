// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.TimelineBatch.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun TimelineBatchDialog(
    batch: TimelineBatchTools, page: BatchPrompt, count: Int, open: (FrameTool) -> Unit,
    dismiss: () -> Unit, submit: (TimelineEdit.Batch) -> Unit,
) {
    DismissBeforeLeaving(dismiss)
    val title = when (page) {
        BatchPrompt.Frame -> Res.string.timeline_frame_menu
        BatchPrompt.Timing -> Res.string.timeline_timing
        BatchPrompt.Delete -> Res.string.timeline_batch_delete
    }
    var confirm by remember(batch, page) {
        mutableStateOf(if (page == BatchPrompt.Delete) batch.edit(Delete) else null)
    }
    val colors = RevoTheme.colors
    RevoDialogSurface(dismiss, maxWidth = 448.dp) {
        Column(
            Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
            val source = batch.source
            val name = source.layer?.name.orEmpty()
            if (page == BatchPrompt.Frame) {
                val time = source.timeline?.current ?: 0
                Text(stringResource(Res.string.timeline_frame_target, name, time + 1), color = colors.text)
                source.exposure?.let {
                    Text(stringResource(Res.string.timeline_key, it.time + 1), color = colors.subText, fontSize = 13.sp)
                }
            } else {
                Text(name, color = colors.text)
                Text(stringResource(Res.string.timeline_selected, count), color = colors.subText)
            }
            val pending = confirm
            when {
                pending != null -> ConfirmFrameAction(batch, pending, dismiss, submit)
                page == BatchPrompt.Frame -> FrameMenu(batch, open, dismiss) { edit ->
                    when (edit.action) {
                        Cut, Clear, RippleDelete -> confirm = edit
                        Paste -> if (batch.occupied) confirm = edit else submit(edit)
                        else -> submit(edit)
                    }
                }
                page == BatchPrompt.Timing -> BatchTiming(batch, count, dismiss, submit)
                else -> RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
            }
        }
    }
}

@Composable
private fun ConfirmFrameAction(
    batch: TimelineBatchTools, edit: TimelineEdit.Batch, dismiss: () -> Unit, submit: (TimelineEdit.Batch) -> Unit,
) {
    val last = batch.source.track?.frames?.size == 1
    val warning = when (edit.action) {
        Cut -> if (last) Res.string.timeline_cut_last else Res.string.timeline_cut_confirm
        Paste -> Res.string.timeline_overwrite
        Clear -> Res.string.timeline_clear_confirm
        RippleDelete -> if (last) Res.string.timeline_delete_all else Res.string.timeline_ripple_confirm
        Delete -> if (batch.deletesAll) Res.string.timeline_delete_all else Res.string.timeline_delete_confirm
        else -> return
    }
    Text(stringResource(warning), color = RevoTheme.colors.text)
    val label = when (edit.action) {
        Cut -> Res.string.timeline_cut
        Paste -> Res.string.timeline_paste
        Clear -> Res.string.timeline_clear
        else -> Res.string.common_delete
    }
    TimelineCommitRow(edit, dismiss, submit, label)
}

@Composable
private fun FrameMenu(
    batch: TimelineBatchTools, open: (FrameTool) -> Unit, dismiss: () -> Unit, request: (TimelineEdit.Batch) -> Unit,
) {
    @Composable
    fun action(label: StringResource, command: TimelineBatch) {
        val edit = batch.edit(command)
        RevoTextButton({ edit?.let(request) }, enabled = edit != null) { Text(stringResource(label)) }
    }
    val colors = RevoTheme.colors
    if (batch.source.track == null) {
        Text(stringResource(Res.string.timeline_static_paste), color = colors.subText, fontSize = 13.sp)
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (batch.source.track != null) {
            action(Res.string.timeline_copy, Copy)
            action(Res.string.timeline_cut, Cut)
            action(Res.string.timeline_clear, Clear)
        }
        action(Res.string.timeline_paste, Paste)
    }
    if (batch.source.track != null && batch.source.editable) TimelineFrameTools(batch.source, open)
    val duration = batch.duration
    if (duration != null && batch.source.editable) {
        var length by remember(batch) { mutableStateOf(duration.toString()) }
        TimelineFrameInput(Res.string.timeline_ripple_duration, length) { length = it }
        Text(stringResource(Res.string.timeline_ripple_hint), color = colors.subText, fontSize = 13.sp)
        action(Res.string.timeline_ripple_delete, RippleDelete)
        val change = batch.edit(RippleDuration, length.toIntOrNull() ?: 0)
        TimelineCommitRow(change, dismiss, request)
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
        }
    }
}

@Composable
private fun BatchTiming(
    batch: TimelineBatchTools, count: Int, dismiss: () -> Unit, submit: (TimelineEdit.Batch) -> Unit,
) {
    var action by remember { mutableStateOf(Shift) }
    var positive by remember { mutableStateOf(true) }
    var amount by remember { mutableStateOf("1") }
    val modes = listOf(Shift, AdjustExposure, SetDuration)
    val labels = listOf(Res.string.timeline_move, Res.string.timeline_adjust, Res.string.timeline_interval)
    RevoSegmentedBar(labels.map { stringResource(it) }, modes.indexOf(action), { action = modes[it] })
    val hint = when (action) {
        Shift -> Res.string.timeline_shift_hint
        AdjustExposure -> Res.string.timeline_adjust_hint
        else -> Res.string.timeline_interval_hint
    }
    Text(stringResource(hint), color = RevoTheme.colors.subText, fontSize = 13.sp)
    if (action != SetDuration) {
        val directions = if (action == Shift) {
            listOf(Res.string.timeline_move_left, Res.string.timeline_move_right)
        } else listOf(Res.string.timeline_shorten, Res.string.timeline_extend)
        RevoSegmentedBar(directions.map { stringResource(it) }, if (positive) 1 else 0, { positive = it == 1 })
    }
    TimelineFrameInput(Res.string.timeline_steps, amount) { amount = it }
    val step = amount.toIntOrNull() ?: 0
    val change = batch.edit(action, if (positive || action == SetDuration) step else -step)
    if (change == null) {
        val message = if (action == SetDuration && count < 2) Res.string.timeline_need_two
            else Res.string.timeline_batch_invalid
        Text(stringResource(message), color = RevoTheme.colors.subText, fontSize = 13.sp)
    }
    TimelineCommitRow(change, dismiss, submit)
}
