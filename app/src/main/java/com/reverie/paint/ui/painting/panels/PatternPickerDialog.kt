/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.reverie.paint.core.FillPattern
import com.reverie.paint.core.ImageImportHelper
import com.reverie.paint.core.PatternLibrary
import com.reverie.paint.studio.FillPatternEntry
import com.reverie.paint.studio.FillPatternLibrary
import com.reverie.paint.studio.PaintingFillPatternPicker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun PatternPickerDialog(
    onSelect: (FillPattern) -> Unit,
    onDismiss: () -> Unit,
    onUseColor: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var request by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        request?.complete(uri)
    }
    val library = remember(context, importer) {
        FillPatternLibrary<FillPattern>(
            list = {
                withContext(Dispatchers.IO) {
                    PatternLibrary.list(context).map { file ->
                        FillPatternEntry(file.absolutePath, file.nameWithoutExtension, deletable = file.canWrite())
                    }
                }
            },
            thumbnail = { id ->
                withContext(Dispatchers.IO) { PatternLibrary.thumbnail(File(id))?.asImageBitmap() }
            },
            load = { id -> withContext(Dispatchers.IO) { PatternLibrary.load(context, File(id)) } },
            preview = { pattern ->
                withContext(Dispatchers.IO) {
                    val bytes = pattern.png
                    requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)).asImageBitmap()
                }
            },
            scaled = { pattern, percent, smooth ->
                withContext(Dispatchers.IO) { PatternLibrary.scaled(pattern, percent, smooth) }
            },
            delete = { id -> withContext(Dispatchers.IO) { PatternLibrary.delete(File(id)) } },
            importPattern = {
                val pending = CompletableDeferred<Uri?>()
                request = pending
                val uri = try {
                    importer.launch("image/*")
                    pending.await()
                } finally {
                    request = null
                }
                if (uri == null) null else withContext(Dispatchers.IO) {
                    val raw = ImageImportHelper.getFileName(context, uri).orEmpty()
                    val name = ImageImportHelper.sanitizeFileName(raw, fallback = "pattern")
                    PatternLibrary.import(context, uri, "$name.png")
                }
            },
        )
    }
    PaintingFillPatternPicker(library, onSelect, onDismiss, onUseColor)
}
