/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.FillPattern
import com.reverie.paint.model.PatternScale
import com.reverie.paint.ui.components.ReChip
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.theme.Morandi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun PatternScaleDialog(
    pattern: FillPattern, busy: Boolean, failed: Boolean,
    onCancel: () -> Unit, onApply: (Float, Boolean) -> Unit,
) {
    var percent by remember(pattern) { mutableFloatStateOf(100f) }
    var smooth by remember(pattern) { mutableStateOf(false) }
    // Preview the imported pixels instead of enlarging the library's 128 px thumbnail.
    val preview by produceState<ImageBitmap?>(null, pattern) {
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeByteArray(pattern.png, 0, pattern.png.size)?.asImageBitmap()
        }
    }
    val (width, height) = PatternScale.size(pattern.width, pattern.height, percent)
    ReDialogSurface(
        onDismissRequest = { if (!busy) onCancel() },
        dismissOnBackdropTap = !busy,
        modifier = Modifier.widthIn(max = 400.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.pattern_scale_title),
                color = Morandi.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Image(
                preview ?: pattern.thumbnail.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .clip(RoundedCornerShape(10.dp)),
                filterQuality = if (smooth) FilterQuality.Low else FilterQuality.None,
            )
            Text(
                stringResource(R.string.pattern_scale_value, percent.roundToInt(), width, height),
                color = Morandi.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            ReSlider(
                value = percent,
                onValue = { percent = it },
                enabled = !busy,
                valueRange = PatternScale.MIN_PERCENT..PatternScale.maxPercent(pattern.width, pattern.height),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(false, true).forEach { filtered ->
                    ReChip(
                        text = stringResource(
                            if (filtered) R.string.pattern_scale_smooth else R.string.pattern_scale_crisp,
                        ),
                        selected = smooth == filtered,
                        onTap = { if (!busy) smooth = filtered },
                    )
                }
            }
            Text(
                stringResource(if (smooth) R.string.pattern_scale_smooth_hint else R.string.pattern_scale_crisp_hint),
                color = Morandi.subText,
                fontSize = 12.sp,
            )
            Text(
                stringResource(R.string.pattern_scale_hint),
                color = Morandi.subText,
                fontSize = 12.sp,
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Morandi.accent)
            if (failed) Text(stringResource(R.string.pattern_scale_failed), color = Morandi.error, fontSize = 12.sp)
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReTextButton(
                    text = stringResource(R.string.common_reset),
                    onClick = { percent = 100f },
                    enabled = !busy,
                    textColor = Morandi.accent,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.common_cancel),
                        onClick = onCancel,
                        enabled = !busy,
                        textColor = Morandi.subText,
                    )
                    ReTextButton(
                        text = stringResource(R.string.common_apply),
                        onClick = { onApply(percent, smooth) },
                        primary = true,
                        enabled = !busy,
                    )
                }
            }
        }
    }
}
