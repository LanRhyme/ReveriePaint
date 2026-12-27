// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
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
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DesktopTemplates(controller: DesktopController, modifier: Modifier, wide: Boolean) {
    val store = controller.prefs.templateStore
    val session = controller.session
    val scope = rememberCoroutineScope()
    val writes = remember { Mutex() }
    val previewIo = remember { Dispatchers.IO.limitedParallelism(2) }
    var catalog by remember { mutableStateOf(TemplateCatalog()) }
    val importTitle = stringResource(Res.string.template_import)
    val exportTitle = stringResource(Res.string.template_export_folder)

    suspend fun refresh(change: () -> TemplateCatalog) {
        writes.withLock {
            try {
                catalog = withContext(Dispatchers.IO) { change() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                session.error = SessionError(Res.string.file_error, failure)
            }
        }
    }
    LaunchedEffect(store) { refresh(store::load) }
    TemplateBrowser(
        catalog, modifier, wide,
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
                scope.launch { refresh { store.importFile(source, category) } }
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
