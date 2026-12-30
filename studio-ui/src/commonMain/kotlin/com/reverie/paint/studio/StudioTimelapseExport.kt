// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

private val scales = listOf(1f, .5f, .25f)

@Composable
internal fun TimelapseExportDialog(
    count: Int, mp4Available: Boolean, dismiss: () -> Unit, export: (TimelapseExportOptions) -> Unit,
) {
    val formats = remember(mp4Available) {
        TimelapseFormat.entries.filter { mp4Available || it != TimelapseFormat.MP4 }
    }
    var format by remember(formats) { mutableStateOf(formats.first()) }
    var start by remember { mutableStateOf("1") }
    var end by remember(count) { mutableStateOf(count.toString()) }
    var scale by remember { mutableIntStateOf(0) }
    var duration by remember { mutableIntStateOf(0) }
    var rate by remember { mutableIntStateOf(12) }
    var hold by remember { mutableStateOf(true) }
    var watermark by remember { mutableStateOf(false) }
    val zip = format == TimelapseFormat.ZIP
    val ranges = TimelapseExportOptions.durations
    val fps = rate.coerceIn(format.rates)
    val options = TimelapseExportOptions(
        format, if (zip) 0 else ranges[duration], fps, scales[scale],
        start.frameTime() ?: -1, end.frameTime() ?: -1, !zip && hold, watermark,
    )
    val valid = options.valid(count)
    val colors = RevoTheme.colors
    RevoDialogSurface(dismiss, maxWidth = 510.dp) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(Res.string.lapse_export), color = colors.text, fontWeight = FontWeight.Bold)
            RevoSegmentedBar(
                formats.map { if (it == TimelapseFormat.ZIP) stringResource(Res.string.lapse_zip) else it.name },
                formats.indexOf(format), { format = formats[it] },
            )
            if (!mp4Available) {
                Text(stringResource(Res.string.lapse_no_video), fontSize = 12.sp, color = colors.subText)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimelineFrameInput(Res.string.timeline_start, start, Modifier.weight(1f)) { start = it }
                TimelineFrameInput(Res.string.timeline_end, end, Modifier.weight(1f)) { end = it }
            }
            Text(stringResource(Res.string.lapse_scale), fontSize = 13.sp, color = colors.text)
            RevoSegmentedBar(
                scales.map { stringResource(Res.string.theme_value_percent, (it * 100).roundToInt()) },
                scale, { scale = it },
            )
            if (!zip) {
                Text(stringResource(Res.string.lapse_duration), fontSize = 13.sp, color = colors.text)
                RevoSegmentedBar(
                    ranges.map {
                        if (it == 0) stringResource(Res.string.lapse_original)
                        else stringResource(Res.string.duration_secs, it)
                    },
                    duration, { duration = it },
                )
                val speed = stringResource(Res.string.flipbook_fps, fps)
                Text(speed, fontSize = 13.sp, color = colors.text)
                RevoSlider(
                    fps.toFloat(), { rate = it.roundToInt() },
                    Modifier.fillMaxWidth().semantics { contentDescription = speed },
                    format.rates.first.toFloat()..format.rates.last.toFloat(),
                )
            }
            val holdLabel = stringResource(Res.string.lapse_hold)
            val watermarkLabel = stringResource(Res.string.lapse_watermark)
            RevoSettingGroup {
                if (!zip) item(key = holdLabel) { RevoSettingSwitch(holdLabel, hold, { hold = it }) }
                item(key = watermarkLabel) { RevoSettingSwitch(watermarkLabel, watermark, { watermark = it }) }
            }
        }
        Spacer(Modifier.height(8.dp))
        val summary = when {
            !valid -> stringResource(Res.string.lapse_bad_range, count)
            zip -> stringResource(Res.string.lapse_zip_count, options.outputFrames)
            else -> stringResource(
                Res.string.lapse_video_count, options.outputFrames, playbackSeconds(options.outputFrames, fps),
            )
        }
        Text(summary, color = if (valid) colors.accent else colors.error, fontSize = 12.sp)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
            RevoButton({ export(options) }, enabled = valid) { Text(stringResource(Res.string.lapse_save)) }
        }
    }
}
