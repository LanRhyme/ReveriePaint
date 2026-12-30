// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun AnimationExportDialog(
    state: StudioState, draft: AnimationExportDraft, dismiss: () -> Unit, export: (AnimationExportRequest) -> Unit,
) {
    val colors = RevoTheme.colors
    val scroll = rememberScrollState()
    var picking by remember { mutableStateOf(false) }
    StudioInputDialogEffect(state)
    DismissBeforeLeaving { if (picking) picking = false else dismiss() }
    if (picking) {
        StudioColorPicker(
            state, stringResource(Res.string.export_anim_bg_color), Color(draft.background ?: -1),
            onConfirm = {
                draft.background = it.toArgb()
                picking = false
            },
            onDismiss = { picking = false },
        )
        return
    }

    val plan = draft.plan()
    RevoDialogSurface(dismiss, maxWidth = 546.dp) {
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    stringResource(Res.string.export_anim_select_format), color = colors.text,
                    fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
                )
                val rate = stringResource(Res.string.flipbook_fps, draft.fps)
                Text("$rate · ${stringResource(draft.mode.title)}", color = colors.subText, fontSize = 13.sp)
            }
            ExportFormatGrid(draft.formats, draft.format.format) { choice ->
                draft.format = draft.formats.first { it.format == choice }
            }
            Text(stringResource(draft.format.hint), color = colors.subText, fontSize = 12.sp)
            if (draft.format != AnimationOutput.Wav) ExportScale(draft)
            FrameRange(draft)
            if (draft.format != AnimationOutput.Wav) {
                BackgroundChoice(draft) { picking = true }
                FormatSettings(draft)
            }
        }
        Spacer(Modifier.height(10.dp))
        ExportSummary(draft, plan)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
            RevoButton({ plan.request?.let(export) }, enabled = plan.request != null) {
                Text(stringResource(Res.string.lapse_save))
            }
        }
    }
}

@Composable
private fun ExportScale(draft: AnimationExportDraft) {
    val (width, height) = draft.dimensions
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(Res.string.export_anim_scale_ratio), color = RevoTheme.colors.text, fontSize = 13.sp)
        Text(
            stringResource(Res.string.export_dimensions_pixels_format, width, height),
            color = RevoTheme.colors.subText, fontSize = 13.sp,
        )
    }
    RevoSegmentedBar(
        draft.scales.map { stringResource(Res.string.theme_value_percent, (it * 100).toInt()) },
        draft.scale, { draft.scale = it },
    )
}

@Composable
private fun FrameRange(draft: AnimationExportDraft) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(Res.string.export_anim_frame_range), color = RevoTheme.colors.text, fontSize = 13.sp)
        if (draft.range != ExportRange.Custom) {
            val selection = draft.selection
            Text(
                stringResource(Res.string.timeline_range, selection.first + 1, selection.last + 1),
                color = RevoTheme.colors.subText, fontSize = 13.sp,
            )
        }
    }
    FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (mode in draft.ranges) {
            RevoChip(stringResource(mode.title), { draft.range = mode }, selected = draft.range == mode)
        }
    }
    if (draft.range == ExportRange.Custom) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimelineFrameInput(Res.string.timeline_start, draft.first, Modifier.weight(1f)) { draft.first = it }
            TimelineFrameInput(Res.string.timeline_end, draft.last, Modifier.weight(1f)) { draft.last = it }
        }
    }
}

@Composable
private fun BackgroundChoice(draft: AnimationExportDraft, pick: () -> Unit) {
    if (draft.format.alpha) {
        RevoSettingCard {
            RevoSettingSwitch(stringResource(Res.string.transparent), draft.transparent, { draft.transparent = it })
        }
        if (draft.transparent) return
    }
    val colors = RevoTheme.colors
    val paper = draft.background?.let { Color(it) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.export_anim_bg_color), color = colors.text, fontSize = 13.sp)
            RevoTextButton(pick) {
                if (paper != null) {
                    Box(Modifier.size(18.dp).background(paper, CircleShape).border(1.dp, colors.subText, CircleShape))
                    Spacer(Modifier.width(5.dp))
                }
                Text(paper?.paletteHex() ?: stringResource(Res.string.export_anim_bg_default))
            }
        }
        if (paper != null) RevoTextButton({ draft.background = null }) {
            Text(stringResource(Res.string.export_anim_bg_reset))
        }
    }
}

@Composable
private fun FormatSettings(draft: AnimationExportDraft) {
    when (draft.format) {
        AnimationOutput.Gif -> {
            RevoSettingCard {
                RevoSettingSwitch(stringResource(Res.string.flipbook_loop), draft.loop, { draft.loop = it })
                RevoSettingSwitch(
                    stringResource(Res.string.export_anim_gif_dither), draft.dither, { draft.dither = it },
                    summary = stringResource(Res.string.export_anim_gif_dither_tip),
                )
            }
            if (draft.loop) {
                TimelineFrameInput(Res.string.export_anim_gif_loop, draft.repeats, Modifier.fillMaxWidth()) {
                    draft.repeats = it
                }
                Text(
                    stringResource(Res.string.export_anim_gif_loop_tip),
                    fontSize = 12.sp, color = RevoTheme.colors.subText,
                )
            }
        }
        AnimationOutput.Webp -> {
            RevoSettingCard {
                RevoSettingSwitch(stringResource(Res.string.anim_out_lossless), draft.lossless, { draft.lossless = it })
            }
            if (!draft.lossless) {
                StudioIntegerSlider(stringResource(Res.string.lapse_quality), draft.quality.toFloat(), 0f..100f) {
                    draft.quality = it.toInt()
                }
            }
        }
        else -> Unit
    }
}

@Composable
private fun ExportSummary(draft: AnimationExportDraft, plan: AnimationExportPlan) {
    val text = when (plan.error) {
        null -> when (draft.format) {
            AnimationOutput.Zip -> stringResource(Res.string.lapse_zip_count, plan.frames)
            AnimationOutput.Wav -> stringResource(Res.string.anim_out_seconds, plan.seconds)
            else -> stringResource(Res.string.lapse_video_count, plan.frames, plan.seconds)
        }
        Res.string.lapse_bad_range -> stringResource(Res.string.lapse_bad_range, draft.lastAllowed + 1)
        else -> stringResource(plan.error)
    }
    val colors = RevoTheme.colors
    Text(text, color = if (plan.error == null) colors.accent else colors.error, fontSize = 12.sp)
}
