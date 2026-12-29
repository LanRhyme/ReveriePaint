// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.PatternScale
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

private class PatternPreview<T>(val pattern: T, val bitmap: ImageBitmap)

/** Shared picker for both the bucket and whole-layer fills. Only Apply replaces the active pattern. */
@Composable
fun <T : Any> PaintingFillPatternPicker(
    library: FillPatternLibrary<T>,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    onUseColor: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val select by rememberUpdatedState(onSelect)
    val dismiss by rememberUpdatedState(onDismiss)
    var files by remember { mutableStateOf<List<FillPatternEntry>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var selected by remember { mutableStateOf<PatternPreview<T>?>(null) }
    var pendingDelete by remember { mutableStateOf<FillPatternEntry?>(null) }
    suspend fun refresh() {
        files = library.list().filter { it.id.isNotBlank() }.distinctBy { it.id }
    }
    suspend fun perform(failure: StringResource, block: suspend () -> Unit) {
        error = null
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = failure
        } finally {
            busy = false
        }
    }
    LaunchedEffect(Unit) {
        perform(Res.string.pattern_import_failed) { refresh() }
    }
    fun submit(failure: StringResource, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch { perform(failure, block) }
    }
    fun load(importing: Boolean, read: suspend () -> T?) {
        submit(Res.string.pattern_import_failed) {
            val pattern = read() ?: return@submit
            if (importing) refresh()
            // Use the original pixels for the scale dialog. A thumbnail cannot reveal interpolation artifacts.
            val preview = library.preview(pattern)
            PatternScale.maxPercent(preview.width, preview.height)
            selected = PatternPreview(pattern, preview)
        }
    }

    val preview = selected
    if (preview != null) {
        PaintingFillPatternScale(
            preview.bitmap, busy, error != null,
            onCancel = { selected = null; error = null },
            onApply = { percent, smooth ->
                submit(Res.string.pattern_scale_failed) {
                    val prepared = library.scaled(preview.pattern, percent, smooth)
                    select(prepared)
                    dismiss()
                }
            },
        )
        return
    }

    val colors = RevoTheme.colors
    val remove = library.delete
    val importer = library.importPattern
    RevoDialogSurface(
        onDismissRequest = { if (!busy) dismiss() },
        dismissOnBackdropTap = !busy,
        maxWidth = 480.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(Res.string.pattern_title), color = colors.text,
                fontSize = 18.sp, fontWeight = FontWeight.Bold,
            )
            Text(stringResource(Res.string.pattern_hint), color = colors.subText, fontSize = 13.sp)
            if (importer != null) {
                RevoTextButton(
                    onClick = { load(importing = true, importer) }, primary = true, enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(Res.string.pattern_import)) }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.accent)
            error?.let { Text(stringResource(it), color = colors.error, fontSize = 13.sp) }
            if (files.isEmpty() && !busy && error == null) {
                Text(
                    stringResource(Res.string.pattern_empty), color = colors.subText, fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(88.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(files, key = { it.id }) { file ->
                        PatternThumbnail(
                            file = file, thumbnail = library.thumbnail, enabled = !busy,
                            onClick = { load(importing = false) { library.load(file.id) } },
                            onDelete = if (file.deletable && remove != null) ({ pendingDelete = file }) else null,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = if (onUseColor != null) Arrangement.SpaceBetween else Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onUseColor != null) {
                    RevoTextButton(
                        onClick = { onUseColor(); dismiss() }, enabled = !busy, contentColor = colors.accent,
                    ) { Text(stringResource(Res.string.pattern_use_color)) }
                }
                RevoTextButton(onClick = onDismiss, enabled = !busy, contentColor = colors.subText) {
                    Text(stringResource(Res.string.common_close))
                }
            }
        }
    }
    val target = pendingDelete
    if (target != null && remove != null) {
        RevoConfirmDialog(
            title = stringResource(Res.string.pattern_delete_title),
            message = stringResource(Res.string.pattern_delete_confirm),
            confirmText = stringResource(Res.string.common_delete),
            cancelText = stringResource(Res.string.common_cancel),
            isDestructive = true,
            onConfirm = {
                pendingDelete = null
                submit(Res.string.pattern_delete_failed) {
                    check(remove(target.id))
                    refresh()
                }
            },
            onDismissRequest = { pendingDelete = null },
            icon = { Icon(painterResource(Res.drawable.ic_alert_triangle), null, tint = colors.error) },
        )
    }
}

@Composable
private fun PatternThumbnail(
    file: FillPatternEntry,
    thumbnail: suspend (String) -> ImageBitmap?,
    enabled: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val preview by produceState<ImageBitmap?>(null, file.id) {
        try {
            value = thumbnail(file.id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = null
        }
    }
    val haptic = LocalHapticFeedback.current
    val colors = RevoTheme.colors
    Column(
        modifier = Modifier.combinedClickable(
            enabled = enabled, onClick = onClick,
            onLongClick = if (onDelete == null) null else ({
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onDelete()
            }),
        ).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).background(colors.panelHi), contentAlignment = Alignment.Center) {
            preview?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
            if (onDelete != null) {
                PaintingRailIcon(
                    painterResource(Res.drawable.ic_trash), stringResource(Res.string.pattern_delete_name, file.name),
                    onClick = onDelete, modifier = Modifier.align(Alignment.TopEnd)
                        .background(colors.panel.copy(alpha = .9f)),
                    size = 28.dp, iconSize = 16.dp, enabled = enabled,
                )
            }
        }
        // Keep thumbnail rows aligned when Latin glyphs resolve to a shorter fallback font.
        val labelHeight = with(LocalDensity.current) { 20.sp.toDp() }
        Text(
            file.name.take(24), color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp).heightIn(min = labelHeight).wrapContentHeight(),
        )
    }
}
