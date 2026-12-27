// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.create

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.TemplateManager
import com.reverie.paint.core.loadProject
import com.reverie.paint.model.CanvasTemplate
import com.reverie.paint.model.TemplateCatalog
import com.reverie.paint.studio.create.TemplateBrowser
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Composable
fun TemplateStudioSection(vm: PaintViewModel, modifier: Modifier = Modifier, isWide: Boolean = true) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val writes = remember { Mutex() }
    var catalog by remember { mutableStateOf(TemplateCatalog()) }
    var importCategory by remember { mutableStateOf(TemplateManager.CATEGORY_UNCATEGORIZED) }
    var opening by remember { mutableStateOf(false) }
    val saveFailed = stringResource(R.string.template_save_failed)
    val importFailed = stringResource(R.string.template_import_failed)

    suspend fun refresh() {
        catalog = withContext(Dispatchers.IO) { TemplateManager.catalog(context) }
    }

    LaunchedEffect(Unit) { writes.withLock { refresh() } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            writes.withLock {
                val item = TemplateManager.importExternalTemplate(context, uri, importCategory, vm = vm)
                val message = if (item != null) {
                    refresh()
                    context.resources.getString(R.string.template_import_success, item.name)
                } else importFailed
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    TemplateBrowser(
        catalog, modifier, isWide,
        thumbnail = { rememberTemplateThumbnail(it)?.asImageBitmap() },
        onImport = { category ->
            importCategory = category
            picker.launch(
                arrayOf("application/octet-stream", "application/x-krita", "image/vnd.adobe.photoshop", "*/*"),
            )
        },
        onOpen = { template ->
            if (!opening) {
                opening = true
                scope.launch {
                    try {
                        val project = writes.withLock {
                            TemplateManager.createProjectFromTemplate(context, vm, template)
                        }
                        if (project != null) vm.loadProject(project)
                        else Toast.makeText(context, saveFailed, Toast.LENGTH_SHORT).show()
                    } finally {
                        opening = false
                    }
                }
            }
        },
        onExport = { selected ->
            val files = selected.map { File(it.filePath) }
            if (files.size == 1) shareTemplateFile(context, files.single())
            else if (files.isNotEmpty()) shareTemplateFilesBatch(context, files)
        },
        onEdit = { change ->
            scope.launch {
                writes.withLock {
                    val updated = withContext(Dispatchers.IO) { TemplateManager.edit(context, change) }
                    if (updated == null) Toast.makeText(context, saveFailed, Toast.LENGTH_SHORT).show()
                    else catalog = updated
                }
            }
        },
    )
}

private fun shareTemplateFile(context: Context, file: File) {
    try {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, context.getString(R.string.template_share_title)))
    } catch (e: Exception) {
        Toast.makeText(
            context,
            context.getString(R.string.template_share_failed, e.message ?: ""),
            Toast.LENGTH_SHORT,
        ).show()
    }
}

private fun shareTemplateFilesBatch(context: Context, files: List<File>) {
    try {
        val uris = ArrayList<Uri>()
        for (f in files) {
            uris.add(
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    f
                )
            )
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val title = context.resources.getQuantityString(R.plurals.template_batch_share_title, uris.size, uris.size)
        context.startActivity(Intent.createChooser(intent, title))
    } catch (e: Exception) {
        Toast.makeText(
            context,
            context.getString(R.string.template_batch_share_failed, e.message ?: ""),
            Toast.LENGTH_SHORT,
        ).show()
    }
}

/** TemplateManager resolves embedded previews once. Decode only visible cards and bound the bitmap size. */
@Composable
private fun rememberTemplateThumbnail(template: CanvasTemplate): Bitmap? {
    val path = template.previewPath
    if (path.isBlank()) return null
    return produceState<Bitmap?>(null, template.id, path) {
        value = withContext(Dispatchers.IO) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
            BitmapFactory.decodeFile(path, options)
            val edge = maxOf(options.outWidth, options.outHeight)
            if (edge <= 0) return@withContext null
            while (edge / options.inSampleSize > 512) options.inSampleSize *= 2
            options.inJustDecodeBounds = false
            BitmapFactory.decodeFile(path, options)
        }
    }.value
}
