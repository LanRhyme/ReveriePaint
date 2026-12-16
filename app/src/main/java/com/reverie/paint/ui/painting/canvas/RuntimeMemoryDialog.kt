// SPDX-License-Identifier: GPL-3.0-or-later

package com.reverie.paint.ui.painting.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.model.MemoryPressureLevel
import com.reverie.paint.model.RuntimeMemoryPolicy.formatBytes
import com.reverie.paint.model.RuntimeMemorySnapshot
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReIconButton
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.blendColors

@Composable
internal fun RuntimeMemoryDialog(
    snapshot: RuntimeMemorySnapshot,
    isBusy: Boolean,
    canClearHistory: Boolean,
    onDismiss: () -> Unit,
    onReleaseCache: () -> Unit,
    onRequestClearHistory: () -> Unit,
) {
    val (status, tint) = when (snapshot.pressureLevel) {
        MemoryPressureLevel.NORMAL -> R.string.canvas_memory_status_normal to Morandi.accent
        MemoryPressureLevel.ELEVATED ->
            R.string.canvas_memory_status_elevated to blendColors(Morandi.accent, Morandi.error, 0.55f)
        MemoryPressureLevel.CRITICAL -> R.string.canvas_memory_status_critical to Morandi.error
    }
    ReDialogSurface(
        onDismissRequest = onDismiss,
        maxWidth = 404.dp,
        containerColor = Morandi.panel,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.canvas_memory_dialog_title),
                modifier = Modifier.weight(1f),
                color = Morandi.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            ReIconButton(R.drawable.ic_x, stringResource(R.string.common_close), onDismiss, enabled = !isBusy)
        }
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            MemorySummary(snapshot, stringResource(status), tint)
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                MemoryRow(stringResource(R.string.canvas_memory_row_canvas_tiles), formatBytes(snapshot.kritaRealBytes))
                MemoryRow(stringResource(R.string.canvas_memory_row_history), formatBytes(snapshot.kritaHistoryBytes))
                MemoryRow(stringResource(R.string.canvas_memory_row_pool), formatBytes(snapshot.kritaPoolBytes))
                MemoryRow(stringResource(R.string.canvas_memory_row_playback), formatBytes(snapshot.playbackCacheBytes))
                MemoryRow(stringResource(R.string.canvas_memory_row_swap), formatBytes(snapshot.kritaSwapBytes))
            }
            Text(
                stringResource(R.string.canvas_memory_release_hint),
                color = Morandi.subText,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
        Spacer(Modifier.height(14.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 264.dp * LocalDensity.current.fontScale
            val actions: @Composable (Modifier) -> Unit = { modifier ->
                ReTextButton(
                    stringResource(R.string.canvas_memory_btn_clear_history),
                    onClick = onRequestClearHistory,
                    modifier = modifier,
                    textColor = if (canClearHistory) Morandi.error else Morandi.subText,
                    enabled = canClearHistory && !isBusy,
                    fontSize = 13.sp,
                )
                ReTextButton(
                    stringResource(R.string.canvas_memory_btn_release),
                    onClick = onReleaseCache,
                    modifier = modifier,
                    primary = true,
                    enabled = !isBusy,
                    fontSize = 13.sp,
                )
            }
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { actions(Modifier.fillMaxWidth()) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { actions(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun MemorySummary(snapshot: RuntimeMemorySnapshot, status: String, tint: Color) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Morandi.panelHi, RoundedCornerShape(Theme.corners.card))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.canvas_memory_row_app),
                modifier = Modifier.weight(1f),
                fontSize = 12.sp,
                color = Morandi.subText,
            )
            Text(
                status,
                modifier = Modifier.background(tint.copy(alpha = 0.14f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                color = tint,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            if (snapshot.appRssBytes > 0L) formatBytes(snapshot.appRssBytes) else "—",
            color = Morandi.text,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(12.dp))
        val total = snapshot.sysTotalBytes
        val available = snapshot.sysAvailBytes
        MemoryRow(
            stringResource(R.string.canvas_memory_row_system),
            if (total > 0L) "${formatBytes(available)} / ${formatBytes(total)}" else "—",
        )
        if (total > 0L) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { (available.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(5.dp),
                color = tint,
                trackColor = Morandi.subText.copy(alpha = 0.16f),
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
        }
    }
}

@Composable
private fun MemoryRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), color = Morandi.subText, fontSize = 13.sp)
        Text(value, color = Morandi.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
