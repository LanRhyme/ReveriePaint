// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme
import java.util.Locale

/** A read-only canvas overlay. Do not install pointer or keyboard handlers over the painting surface. */
@Composable
internal fun DesktopPerformanceHud(modifier: Modifier, monitor: (DesktopTileMeter?) -> Unit) {
    val meter = remember(monitor) { DesktopTileMeter() }
    DisposableEffect(meter) {
        monitor(meter)
        onDispose { monitor(null) }
    }
    var sample by remember(meter) { mutableStateOf(meter.sample()) }
    var heap by remember(meter) { mutableStateOf(jvmHeapUsage()) }
    LaunchedEffect(meter) {
        while (true) {
            delay(1000)
            sample = meter.sample()
            heap = jvmHeapUsage()
        }
    }

    val colors = RevoTheme.colors
    val shape = RoundedCornerShape(RevoTheme.corners.md)
    val duration = remember(sample) {
        if (sample.frames == 0L) "—" else "%.2f".format(Locale.ROOT, sample.lastRenderNs / 1_000_000.0)
    }
    @Composable
    fun line(text: String) {
        Text(
            text, color = colors.text, fontSize = 11.sp, lineHeight = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    Column(modifier.background(colors.panelHi.copy(alpha = .94f), shape).padding(horizontal = 10.dp, vertical = 6.dp)) {
        line(stringResource(Res.string.desktop_hud_tile_frames, sample.framesPerSecond, sample.frames))
        line(stringResource(Res.string.desktop_hud_last_render, duration))
        line("${stringResource(Res.string.gear_jvm_heap)}  $heap")
    }
}
