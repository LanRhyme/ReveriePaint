// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun PaintingClearHistoryConfirm(enabled: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    RevoConfirmDialog(
        title = stringResource(Res.string.canvas_memory_clear_history_title),
        message = stringResource(Res.string.canvas_memory_clear_history_desc),
        confirmText = stringResource(Res.string.canvas_memory_btn_clear_history),
        isDestructive = true,
        confirmEnabled = enabled,
        cancelText = stringResource(Res.string.common_cancel),
        icon = { Icon(painterResource(Res.drawable.ic_alert_triangle), null, Modifier.size(20.dp)) },
        onDismissRequest = onDismiss,
        onConfirm = { if (enabled) onConfirm() },
    )
}

/** Show JVM usage separately from native history depths. The heap figure excludes native tiles. */
@Composable
fun StudioMemoryDialog(
    heap: String, undo: Int, redo: Int, canClear: Boolean, onDismiss: () -> Unit, onClear: () -> Unit,
    onReleaseCache: (onDone: (String) -> Unit) -> Unit,
    busy: Boolean = false,
) {
    val colors = RevoTheme.colors
    val messages = remember { RevoSnackbarHostState() }
    var currentHeap by remember(heap) { mutableStateOf(heap) }
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    val enabled = !busy && canClear && (undo > 0 || redo > 0)
    if (confirming) {
        PaintingClearHistoryConfirm(enabled, { confirming = false }) {
            confirming = false
            onClear()
        }
        return
    }
    RevoDialogSurface(
        onDismissRequest = { if (!busy) onDismiss() }, maxWidth = 404.dp, containerColor = colors.panel,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.canvas_memory_dialog_title), Modifier.weight(1f),
                color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.Bold,
            )
            RevoIconButton(
                description = stringResource(Res.string.common_close), onClick = onDismiss,
                enabled = !busy, size = 32.dp,
            ) { tint, size ->
                Icon(painterResource(Res.drawable.ic_x), null, Modifier.size(size), tint)
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            PaintingMemoryRow(stringResource(Res.string.gear_jvm_heap), currentHeap)
            PaintingMemoryRow(stringResource(Res.string.canvas_history_undo_steps), undo.toString())
            PaintingMemoryRow(stringResource(Res.string.canvas_history_redo_steps), redo.toString())
            Text(
                stringResource(Res.string.canvas_memory_release_hint),
                color = colors.subText, fontSize = 12.sp, lineHeight = 17.sp,
            )
        }
        Spacer(Modifier.height(14.dp))
        PaintingMemoryActions(
            canClearHistory = enabled, isBusy = busy, onRequestClearHistory = { if (enabled) confirming = true },
            primaryLabel = stringResource(Res.string.canvas_memory_btn_release),
            onPrimary = {
                onReleaseCache { usage ->
                    currentHeap = usage
                    scope.launch {
                        val message = getString(Res.string.canvas_memory_toast_released_simple, usage)
                        messages.showSnackbar(message, durationMillis = 1800)
                    }
                }
            },
        )
        RevoSnackbarHost(messages)
    }
}

@Composable
fun PaintingMemoryRow(label: String, value: String) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), color = colors.subText, fontSize = 13.sp)
        Text(value, color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun PaintingMemoryActions(
    canClearHistory: Boolean, isBusy: Boolean, onRequestClearHistory: () -> Unit,
    primaryLabel: String, onPrimary: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val colors = RevoTheme.colors
        val stacked = maxWidth < 264.dp * LocalDensity.current.fontScale
        val actions: @Composable (Modifier) -> Unit = { modifier ->
            RevoTextButton(
                onClick = onRequestClearHistory,
                modifier = modifier,
                contentColor = if (canClearHistory) colors.error else colors.subText,
                enabled = canClearHistory && !isBusy,
            ) {
                Text(stringResource(Res.string.canvas_memory_btn_clear_history), fontSize = 13.sp)
            }
            RevoTextButton(
                onClick = onPrimary,
                modifier = modifier,
                primary = true,
                enabled = !isBusy,
            ) {
                Text(primaryLabel, fontSize = 13.sp)
            }
        }
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { actions(Modifier.fillMaxWidth()) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { actions(Modifier.weight(1f)) }
        }
    }
}
