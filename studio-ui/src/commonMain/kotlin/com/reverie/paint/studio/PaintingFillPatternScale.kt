// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.PatternScale
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

@Composable
internal fun PaintingFillPatternScale(
    preview: ImageBitmap, busy: Boolean, failed: Boolean,
    onCancel: () -> Unit, onApply: (Float, Boolean) -> Unit,
) {
    var percent by remember(preview) { mutableFloatStateOf(100f) }
    var smooth by remember(preview) { mutableStateOf(false) }
    val colors = RevoTheme.colors
    val range = PatternScale.MIN_PERCENT..PatternScale.maxPercent(preview.width, preview.height)
    val (width, height) = PatternScale.size(preview.width, preview.height, percent)
    RevoDialogSurface(
        onDismissRequest = { if (!busy) onCancel() },
        dismissOnBackdropTap = !busy,
        maxWidth = 400.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(Res.string.pattern_scale_title), color = colors.text,
                fontSize = 18.sp, fontWeight = FontWeight.Bold,
            )
            Image(
                preview, contentDescription = null,
                modifier = Modifier.fillMaxWidth().height(96.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.md)),
                filterQuality = if (smooth) FilterQuality.Low else FilterQuality.None,
            )
            val value = stringResource(Res.string.pattern_scale_value, percent.roundToInt(), width, height)
                .replace("%%", "%")
            if (busy) {
                Text(value, fontSize = 13.sp, color = colors.subText)
            } else {
                PaintNumberField(
                    NumberInputSpec(
                        percent.toString().removeSuffix(".0"), range.start.toDouble()..range.endInclusive.toDouble(),
                        decimals = 2, unit = "%",
                    ),
                    display = value, fontSize = 13.sp,
                ) { if (it.isFinite()) percent = it.toFloat().coerceIn(range) }
            }
            RevoSlider(
                value = percent, onValueChange = { percent = it.coerceIn(range) },
                enabled = !busy, valueRange = range, modifier = Modifier.height(20.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(false, true).forEach { filtered ->
                    RevoChip(
                        text = stringResource(
                            if (filtered) Res.string.pattern_scale_smooth else Res.string.pattern_scale_crisp,
                        ),
                        selected = smooth == filtered,
                        onClick = { if (!busy) smooth = filtered },
                    )
                }
            }
            Text(
                stringResource(
                    if (smooth) Res.string.pattern_scale_smooth_hint else Res.string.pattern_scale_crisp_hint,
                ),
                color = colors.subText, fontSize = 12.sp,
            )
            Text(stringResource(Res.string.pattern_scale_hint), color = colors.subText, fontSize = 12.sp)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.accent)
            if (failed) Text(stringResource(Res.string.pattern_scale_failed), color = colors.error, fontSize = 12.sp)
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoTextButton(onClick = { percent = 100f }, enabled = !busy, contentColor = colors.accent) {
                    Text(stringResource(Res.string.common_reset))
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RevoTextButton(onClick = onCancel, enabled = !busy, contentColor = colors.subText) {
                        Text(stringResource(Res.string.common_cancel))
                    }
                    RevoTextButton(onClick = { onApply(percent, smooth) }, primary = true, enabled = !busy) {
                        Text(stringResource(Res.string.common_apply))
                    }
                }
            }
        }
    }
}
