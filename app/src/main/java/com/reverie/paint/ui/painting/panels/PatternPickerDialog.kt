/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.FillPattern
import com.reverie.paint.core.PatternLibrary
import com.reverie.paint.ui.components.ReConfirmDialog
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.theme.Morandi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun PatternPickerDialog(
    onSelect: (FillPattern) -> Unit,
    onDismiss: () -> Unit,
    onUseColor: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<FillPattern?>(null) }
    var fileToDelete by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(Unit) {
        files = withContext(Dispatchers.IO) { PatternLibrary.list(context) }
        busy = false
    }
    fun load(block: () -> FillPattern) {
        busy = true
        failed = false
        scope.launch {
            try {
                val pattern = withContext(Dispatchers.IO) { block() }
                files = withContext(Dispatchers.IO) { PatternLibrary.list(context) }
                selected = pattern
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) load { PatternLibrary.import(context, uri) }
    }
    fileToDelete?.let { target ->
        ReConfirmDialog(
            title = stringResource(R.string.pattern_delete_title),
            message = stringResource(R.string.pattern_delete_confirm),
            confirmText = stringResource(R.string.common_delete),
            cancelText = stringResource(R.string.common_cancel),
            isDestructive = true,
            onConfirm = {
                val toDel = target
                fileToDelete = null
                scope.launch {
                    withContext(Dispatchers.IO) { PatternLibrary.delete(toDel) }
                    files = withContext(Dispatchers.IO) { PatternLibrary.list(context) }
                }
            },
            onDismiss = { fileToDelete = null },
        )
    }
    selected?.let { pattern ->
        PatternScaleDialog(pattern, busy, failed,
            onCancel = { selected = null; failed = false },
            onApply = { percent, smooth ->
                busy = true
                failed = false
                scope.launch {
                    try {
                        val prepared = withContext(Dispatchers.IO) {
                            PatternLibrary.scaled(pattern, percent, smooth)
                        }
                        onSelect(prepared)
                        onDismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        busy = false
                    }
                }
            })
        return
    }
    ReDialogSurface(
        onDismissRequest = { if (!busy) onDismiss() },
        dismissOnBackdropTap = !busy,
        modifier = Modifier.widthIn(max = 480.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.pattern_title),
                color = Morandi.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.pattern_hint),
                color = Morandi.subText,
                fontSize = 13.sp,
            )
            ReTextButton(
                text = stringResource(R.string.pattern_import),
                onClick = { importer.launch("image/*") },
                primary = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Morandi.accent)
            if (failed) Text(stringResource(R.string.pattern_import_failed), color = Morandi.error, fontSize = 13.sp)
            if (files.isEmpty() && !busy) {
                Text(
                    stringResource(R.string.pattern_empty),
                    color = Morandi.subText,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(88.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(files, key = { it.absolutePath }) { file ->
                        PatternThumbnail(
                            file = file,
                            enabled = !busy,
                            onClick = { load { PatternLibrary.load(context, file) } },
                            onLongClick = { fileToDelete = file },
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (onUseColor != null) Arrangement.SpaceBetween else Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onUseColor != null) {
                    ReTextButton(
                        text = stringResource(R.string.pattern_use_color),
                        onClick = { onUseColor(); onDismiss() },
                        enabled = !busy,
                        textColor = Morandi.accent,
                    )
                }
                ReTextButton(
                    text = stringResource(R.string.common_close),
                    onClick = onDismiss,
                    enabled = !busy,
                    textColor = Morandi.subText,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PatternThumbnail(
    file: File,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val preview by produceState<ImageBitmap?>(null, file.absolutePath) {
        value = withContext(Dispatchers.IO) { runCatching { PatternLibrary.thumbnail(file)?.asImageBitmap() }.getOrNull() }
    }
    val haptic = LocalHapticFeedback.current
    Column(
        modifier = Modifier
            .combinedClickable(
                enabled = enabled,
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
            )
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Morandi.panelHi), contentAlignment = Alignment.Center) {
            preview?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
        }
        Text(file.nameWithoutExtension.take(24), color = Morandi.text, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}
