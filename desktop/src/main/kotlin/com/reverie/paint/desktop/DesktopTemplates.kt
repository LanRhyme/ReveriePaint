// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.readRecentPreview
import com.reverie.paint.model.TemplateCatalog
import com.reverie.paint.studio.create.SaveTemplateDialog
import com.reverie.paint.studio.create.TemplateBrowser
import com.reverie.paint.studio.resources.*
import java.io.File
import javax.swing.JFileChooser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSnackbarHost
import top.reverienook.revo.ui.RevoSnackbarHostState

@Composable
internal fun DesktopTemplates(controller: DesktopController, modifier: Modifier, wide: Boolean) {
    val feedback = remember { RevoSnackbarHostState() }
    Box(modifier) {
        TemplateLibrary(controller, wide, feedback)
        RevoSnackbarHost(feedback, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }
}

@Composable
private fun TemplateLibrary(controller: DesktopController, wide: Boolean, feedback: RevoSnackbarHostState) {
    val store = controller.prefs.templateStore
    val session = controller.session
    val scope = rememberCoroutineScope()
    val writes = remember { Mutex() }
    val previewIo = remember { Dispatchers.IO.limitedParallelism(2) }
    var catalog by remember { mutableStateOf(TemplateCatalog()) }
    val importTitle = stringResource(Res.string.template_import)
    val exportTitle = stringResource(Res.string.template_export_folder)

    suspend fun refresh(importing: Boolean = false, change: () -> TemplateCatalog): TemplateCatalog? =
        writes.withLock {
            try {
                withContext(Dispatchers.IO) { change() }.also { catalog = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!importing) session.error = SessionError(Res.string.file_error, failure)
                null
            }
        }

    LaunchedEffect(store) { refresh { store.load() } }
    TemplateBrowser(
        catalog, Modifier.fillMaxSize(), wide,
        thumbnail = { item ->
            produceState<ImageBitmap?>(null, item.id) {
                value = withContext(previewIo) { readRecentPreview(File(item.filePath))?.image }
            }.value
        },
        onImport = { category ->
            controller.chooseFile({
                assetChooser(
                    controller.owner, controller.prefs.directory, importTitle, DocumentFiles.openExtensions, false,
                )
            }) { source ->
                scope.launch {
                    val updated = refresh(importing = true) { store.importFile(source, category) }
                    // The store prepends the committed template, even if the search hides it.
                    val imported = updated?.templates?.firstOrNull()
                    val text = if (imported == null) getString(Res.string.template_import_failed)
                    else getString(Res.string.template_import_success, imported.name)
                    feedback.dismiss()
                    feedback.showSnackbar(text)
                }
            }
        },
        onOpen = { item ->
            if (!controller.choosing && controller.modal == Modal.New && !session.state.busy) {
                session.open(File(item.filePath), asTemplate = true) { controller.modal = null }
            }
        },
        onExport = { items ->
            controller.chooseFile({
                val dialog = JFileChooser(controller.prefs.directory).apply {
                    dialogTitle = exportTitle
                    fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                }
                val approved = dialog.showOpenDialog(controller.owner) == JFileChooser.APPROVE_OPTION
                if (approved) dialog.selectedFile else null
            }) { destination ->
                scope.launch {
                    refresh {
                        store.export(items.mapTo(mutableSetOf()) { it.id }, destination)
                        store.load()
                    }
                }
            }
        },
        onEdit = { change -> scope.launch { refresh { store.edit(change) } } },
        emptyHint = stringResource(Res.string.template_desktop_empty),
        exportLabel = exportTitle, batchExportLabel = exportTitle,
    )
}

@Composable
internal fun DesktopSaveTemplate(controller: DesktopController, dpi: Int, dismiss: () -> Unit) {
    val session = controller.session
    val store = controller.prefs.templateStore
    val document = session.state.document
    val tags by produceState<List<String>?>(null, store) {
        try {
            value = withContext(Dispatchers.IO) { store.load().categories }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            dismiss()
            session.error = SessionError(Res.string.template_save_failed, failure)
        }
    }
    SaveTemplateDialog(
        session.source?.nameWithoutExtension.orEmpty(), document.width, document.height, dpi, document.layers.size,
        tags.orEmpty(), session.state.busy || tags == null, dismiss,
    ) { details ->
        session.saveTemplate(store, details, dismiss)
    }
}
