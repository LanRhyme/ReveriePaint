// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.FramesToLayersOps
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

internal enum class FrameTool : FrameMenuPrompt { Inbetween, Color, Layers }

private val FrameTool.title get() = when (this) {
    FrameTool.Inbetween -> Res.string.timeline_inbetween
    FrameTool.Color -> Res.string.timeline_propagate
    FrameTool.Layers -> Res.string.timeline_to_layers
}

@Composable
internal fun TimelineFrameTools(source: TimelineTools, open: (FrameTool) -> Unit) {
    val frames = remember(source) { TimelineDrawings(source) }
    val hasNext = frames.after != null
    val adjacent = hasNext || frames.before != null
    val generate = frames.inbetween() != null
    val color = frames.propagate(true) != null || frames.propagate(false) != null
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (hasNext) {
            RevoTextButton({ open(FrameTool.Inbetween) }, enabled = generate) {
                Text(stringResource(FrameTool.Inbetween.title))
            }
        }
        if (adjacent) {
            RevoTextButton({ open(FrameTool.Color) }, enabled = color) { Text(stringResource(FrameTool.Color.title)) }
        }
        RevoTextButton({ open(FrameTool.Layers) }) { Text(stringResource(FrameTool.Layers.title)) }
    }
    val reason = when {
        adjacent && source.layer?.alphaLocked == true -> Res.string.timeline_unlock_alpha
        hasNext && !generate -> Res.string.timeline_limit
        else -> null
    }
    if (reason != null) Text(stringResource(reason), color = RevoTheme.colors.subText, fontSize = 13.sp)
}

@Composable
internal fun TimelineFrameToolDialog(
    state: StudioState, source: TimelineTools, selection: TimelineSelection?, tool: FrameTool, dismiss: () -> Unit,
) {
    val frames = remember(source, selection) { TimelineDrawings(source, selection) }
    TimelineFrameToolDialog(state, source, selection, tool, frames, dismiss)
}

@Composable
internal fun TimelineFrameToolDialog(
    state: StudioState, source: TimelineTools, selection: TimelineSelection?, tool: FrameTool,
    frames: TimelineDrawings, dismiss: () -> Unit,
) {
    DismissBeforeLeaving(dismiss)
    val submit = { edit: TimelineEdit ->
        if (selection == state.animation.selection.forTrack(source) && source.dispatch(state, edit)) dismiss()
    }
    when (tool) {
        FrameTool.Inbetween -> InbetweenDialog(frames, state.color.toArgb(), dismiss, submit)
        FrameTool.Color -> PropagateDialog(frames, dismiss, submit)
        FrameTool.Layers -> FramesToLayersDialog(frames, frames.layerName, dismiss, submit)
    }
}

@Composable
private fun FrameToolDialog(
    tool: FrameTool, edit: TimelineEdit?, dismiss: () -> Unit, submit: (TimelineEdit) -> Unit,
    body: @Composable ColumnScope.() -> Unit,
) {
    RevoDialogSurface(dismiss, maxWidth = 456.dp) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(tool.title), fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp, color = RevoTheme.colors.text,
            )
            body()
        }
        Spacer(Modifier.height(10.dp))
        TimelineCommitRow(edit, dismiss, submit)
    }
}

@Composable
private fun InbetweenDialog(frames: TimelineDrawings, color: Int, dismiss: () -> Unit, submit: (TimelineEdit) -> Unit) {
    val first = frames.current ?: return
    val second = frames.after ?: return
    val middle = frames.target ?: return
    var target by remember(frames) { mutableStateOf((middle + 1).toString()) }
    var progress by remember(frames) { mutableIntStateOf(50) }
    val time = target.frameTime()
    val edit = frames.inbetween(color, if (time == middle) -1 else time, progress / 100f)
    val colors = RevoTheme.colors
    FrameToolDialog(FrameTool.Inbetween, edit, dismiss, submit) {
        Text(stringResource(Res.string.timeline_inbetween_pair, first + 1, second + 1), color = colors.text)
        if (frames.ripple) {
            Text(stringResource(Res.string.timeline_inbetween_push, middle + 1), color = colors.subText)
        } else {
            TimelineFrameInput(Res.string.timeline_target, target) { target = it }
            if (edit == null) {
                Text(stringResource(Res.string.timeline_inbetween_inside), color = colors.error, fontSize = 13.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.timeline_inbetween_progress), Modifier.weight(1f),
                color = colors.text, fontSize = 13.sp,
            )
            Text(stringResource(Res.string.theme_value_percent, progress).replace("%%", "%"), color = colors.accent)
        }
        RevoSlider(progress.toFloat(), { progress = it.roundToInt() }, Modifier.fillMaxWidth(), 1f..99f)
    }
}

@Composable
private fun PropagateDialog(frames: TimelineDrawings, dismiss: () -> Unit, submit: (TimelineEdit) -> Unit) {
    var previous by remember(frames) { mutableStateOf(frames.before != null) }
    val edit = frames.propagate(previous) ?: return
    FrameToolDialog(FrameTool.Color, edit, dismiss, submit) {
        if (frames.before != null && frames.after != null) {
            RevoSegmentedBar(
                listOf(
                    stringResource(Res.string.timeline_color_previous),
                    stringResource(Res.string.timeline_color_next),
                ),
                if (previous) 0 else 1, { previous = it == 0 },
            )
        }
        Text(
            stringResource(Res.string.timeline_propagate_pair, edit.fromTime + 1, edit.toTime + 1),
            color = RevoTheme.colors.text,
        )
        Text(stringResource(Res.string.timeline_propagate_hint), fontSize = 13.sp, color = RevoTheme.colors.subText)
    }
}

@Composable
private fun FramesToLayersDialog(
    frames: TimelineDrawings, source: String, dismiss: () -> Unit, submit: (TimelineEdit) -> Unit,
) {
    val group = stringResource(Res.string.timeline_to_layers_group)
    val template = stringResource(Res.string.timeline_to_layers_name)
    val edit = remember(frames, group, template) { frames.layers(group, template) }
    val colors = RevoTheme.colors
    FrameToolDialog(FrameTool.Layers, edit, dismiss, submit) {
        if (edit != null) {
            Text(stringResource(Res.string.timeline_to_layers_count, source, edit.times.size), color = colors.text)
            Text(edit.groupName, color = colors.accent)
            val examples = listOf(edit.times.first(), edit.times.last()).distinct().joinToString(" … ") {
                edit.frameName(FramesToLayersOps.frameNumberLabel(it))
            }
            Text(examples, color = colors.subText, fontSize = 13.sp)
        } else if (frames.count > FramesToLayersOps.MAX_OUTPUT_LAYERS) {
            Text(
                stringResource(Res.string.timeline_to_layers_limit, FramesToLayersOps.MAX_OUTPUT_LAYERS),
                color = colors.error,
            )
        } else {
            Text(stringResource(Res.string.timeline_to_layers_depth), color = colors.error)
        }
    }
}
