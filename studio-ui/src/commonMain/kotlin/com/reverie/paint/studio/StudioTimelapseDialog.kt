// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.home.galleryFileSize
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

@Composable
private fun TimelapseStats.label() = stringResource(Res.string.lapse_stats, count, galleryFileSize(bytes))

@Composable
internal fun TimelapseExportEntry(state: StudioState, dismiss: () -> Unit) {
    val open = state.timelapse.onOpen ?: return
    val stats = state.timelapse.stats
    val text = when {
        stats.count > 0 -> stats.label()
        state.timelapse.settings.enabled -> stringResource(Res.string.lapse_empty)
        else -> stringResource(Res.string.lapse_disabled)
    }
    SettingsCard {
        ExportSecondaryButton(
            painterResource(Res.drawable.ic_play), stringResource(Res.string.gallery_action_replay),
            !state.busy, false, Modifier.fillMaxWidth(), emphasize = true,
        ) {
            dismiss()
            open(null)
        }
        Text(text, color = RevoTheme.colors.subText, fontSize = 12.sp)
    }
}

private enum class ReplayPage { Player, Export, Compact, Clear }

/** The caller owns an immutable frame index for this dialog. [read] delivers on the UI thread. */
@Composable
fun TimelapseDialog(
    title: String,
    stats: TimelapseStats,
    read: (index: Int, deliver: (ImageBitmap?) -> Unit) -> Unit,
    onExport: (TimelapseExportOptions) -> Unit,
    onCompact: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    error: String? = null,
    progress: Float? = null,
    mp4Available: Boolean = true,
    onCancel: (() -> Unit)? = null,
) {
    val latestRead by rememberUpdatedState(read)
    val player = remember(title, stats) { TimelapsePlayback(stats.count) { i, show -> latestRead(i, show) } }
    var page by remember(player) { mutableStateOf(ReplayPage.Player) }
    val close = { if (!busy) onDismiss() }
    DisposableEffect(player) {
        player.start(busy)
        onDispose(player::close)
    }
    LaunchedEffect(player, busy, error) {
        player.block(busy)
        if (error != null) player.pause()
        if (busy) page = ReplayPage.Player
    }
    fun show(next: ReplayPage) {
        player.pause()
        page = next
    }
    val back = { page = ReplayPage.Player }
    when (if (busy) ReplayPage.Player else page) {
        ReplayPage.Player -> {
            DismissBeforeLeaving(close)
            TimelapsePlayer(
                title, stats, player, busy, error, progress, onCancel, close,
                compact = { show(ReplayPage.Compact) }, clear = { show(ReplayPage.Clear) },
            ) { show(ReplayPage.Export) }
        }
        ReplayPage.Export -> {
            DismissBeforeLeaving(back)
            TimelapseExportDialog(stats.count, mp4Available, back) {
                back()
                onExport(it)
            }
        }
        ReplayPage.Compact, ReplayPage.Clear -> {
            DismissBeforeLeaving(back)
            val clear = page == ReplayPage.Clear
            val heading = if (clear) Res.string.lapse_clear else Res.string.lapse_compact
            val warning = if (clear) Res.string.lapse_clear_confirm else Res.string.lapse_compact_confirm
            RevoConfirmDialog(
                title = stringResource(heading), message = stringResource(warning, stats.label()),
                confirmText = stringResource(if (clear) Res.string.common_delete else Res.string.confirm),
                cancelText = stringResource(Res.string.cancel),
                onDismissRequest = back, isDestructive = true,
                onConfirm = {
                    back()
                    if (clear) onClear() else onCompact()
                },
            )
        }
    }
}

@Composable
private fun TimelapsePlayer(
    title: String, stats: TimelapseStats, player: TimelapsePlayback, busy: Boolean, error: String?,
    progress: Float?, cancel: (() -> Unit)?, close: () -> Unit, compact: () -> Unit, clear: () -> Unit,
    export: () -> Unit,
) {
    val colors = RevoTheme.colors
    val available = stats.count > 0
    val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val preview = (height - 328.dp).coerceIn(120.dp, 400.dp)
    LaunchedEffect(player, player.playing, player.ready, busy) {
        if (!player.playing || !player.ready || busy) return@LaunchedEffect
        var then = withFrameNanos { it }
        while (player.playing) {
            val now = withFrameNanos { it }
            player.tick(now - then)
            then = now
        }
    }
    RevoDialogSurface(close, maxWidth = 720.dp, dismissOnBackdropTap = !busy) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(Res.string.gallery_action_replay), color = colors.text, fontWeight = FontWeight.Bold)
            Text(title, color = colors.subText, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
            if (available) {
                Text(stats.label(), color = colors.subText, fontSize = 12.sp)
                Box(
                    Modifier.fillMaxWidth().height(preview).background(colors.bg).scrub(player),
                    contentAlignment = Alignment.Center,
                ) {
                    val image = player.visible
                    when {
                        image != null -> Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        player.failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                stringResource(Res.string.lapse_read_failed, player.position + 1), color = colors.error,
                            )
                            RevoTextButton({ player.seek(player.position) }, enabled = !busy) {
                                Text(stringResource(Res.string.lapse_retry))
                            }
                        }
                        !busy -> RevoLoadingDots()
                    }
                }
                TimelapseControls(player, busy)
            } else if (!busy && error == null) {
                Text(stringResource(Res.string.lapse_empty), color = colors.subText)
            }
        }
        if (error != null) {
            Text(error, color = colors.error, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))
        if (busy) {
            var requested by remember { mutableStateOf(false) }
            RevoLinearProgressIndicator(progress?.takeIf { it.isFinite() })
            if (cancel != null) {
                RevoTextButton({ requested = true; cancel() }, Modifier.align(Alignment.End), enabled = !requested) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        } else {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (available) {
                    RevoTextButton(compact, enabled = stats.count >= 10) {
                        Text(stringResource(Res.string.lapse_compact))
                    }
                    RevoTextButton(clear, contentColor = colors.error) { Text(stringResource(Res.string.lapse_clear)) }
                }
                RevoTextButton(close) { Text(stringResource(Res.string.close)) }
                if (available) RevoButton(export) { Text(stringResource(Res.string.lapse_export)) }
            }
        }
    }
}

private fun Modifier.scrub(player: TimelapsePlayback) = pointerInput(player) {
    var position = 0f
    detectHorizontalDragGestures(
        onDragStart = {
            player.pause()
            position = player.position.toFloat()
        },
    ) { change, delta ->
        change.consume()
        position = (position + delta * (player.count - 1) / size.width.coerceAtLeast(1))
            .coerceIn(0f, (player.count - 1).toFloat())
        player.seek(position.roundToInt())
    }
}
