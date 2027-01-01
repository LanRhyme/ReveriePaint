// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.TimelineTask
import com.reverie.paint.desktop.files.checkGalleryDocument
import com.reverie.paint.studio.StudioMessage
import com.reverie.paint.studio.resources.*
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

internal data class GalleryImportResult(
    val files: List<File>, val duplicates: Int, val invalid: List<String>, val overflow: Int,
)

/** Snapshot the destination before opening the worker queue. No document or preference changes during validation. */
internal class GalleryImport(private val files: List<File>, prefs: DesktopPreferences) {
    val folder = prefs.galleryFolders.current
    private val existing = prefs.gallery
    private val capacity = prefs.gallerySpace
    val total get() = files.size
    var checked by mutableIntStateOf(0)
    @Volatile var cancelled = false

    fun finish(prefs: DesktopPreferences, result: GalleryImportResult): GalleryImportResult? {
        if (cancelled) return null
        val before = prefs.gallery
        val added = prefs.addGalleryFiles(result.files, folder)
        if (added.size == result.files.size) return result
        // Reconcile a destination that changed after validation without misreporting valid files as damaged.
        val skipped = result.files - added.toSet()
        if (folder.isNotEmpty() && folder !in prefs.galleryFolders.folders) {
            return result.copy(files = added, invalid = result.invalid + skipped.map { it.name })
        }
        val indexed = before.toSet()
        val duplicates = skipped.count { it in indexed }
        return result.copy(
            files = added, duplicates = result.duplicates + duplicates,
            overflow = result.overflow + skipped.size - duplicates,
        )
    }

    fun checkFiles(progress: (Int) -> Unit = {}): GalleryImportResult {
        val validation = TimelineTask(stopRequested = { cancelled })
        val seen = existing.toMutableSet()
        val accepted = mutableListOf<File>()
        val invalid = mutableListOf<String>()
        var duplicates = 0
        var overflow = 0
        for ((index, source) in files.withIndex()) {
            if (cancelled) break
            val file = source.absoluteFile.normalize()
            when {
                !seen.add(file) -> duplicates++
                accepted.size >= capacity -> overflow++
                else -> try {
                    require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
                    val version = FileVersion.observe(file)
                    checkGalleryDocument(file, validation)
                    if (cancelled) break
                    version.checkCurrent()
                    accepted.add(file)
                } catch (_: Exception) {
                    if (cancelled) break
                    invalid.add(file.name)
                }
            }
            if (index % (total / 100).coerceAtLeast(1) == 0) progress(index + 1)
        }
        return GalleryImportResult(accepted, duplicates, invalid, overflow)
    }
}

private fun DesktopController.pickGalleryFiles(title: String): List<File>? {
    val types = DocumentFiles.openExtensions
    val chooser = JFileChooser(prefs.directory).apply {
        dialogTitle = title
        isAcceptAllFileFilterUsed = false
        isMultiSelectionEnabled = true
        fileFilter = FileNameExtensionFilter(types.joinToString { "*.$it" }, *types.toTypedArray())
    }
    if (chooser.showOpenDialog(owner) != JFileChooser.APPROVE_OPTION) return null
    return chooser.selectedFiles.toList().ifEmpty { listOfNotNull(chooser.selectedFile) }
}

/** The gallery menu and Home drops add references to the current virtual stack. */
@Composable
internal fun galleryImporter(
    controller: DesktopController, active: Boolean, notify: (String) -> Unit,
): () -> Unit {
    val prefs = controller.prefs
    val title = stringResource(Res.string.gallery_import_title)
    var pending by remember(controller) { mutableStateOf<GalleryImport?>(null) }
    var report by remember(controller) { mutableStateOf<GalleryImportResult?>(null) }
    var dropped by remember(controller) { mutableStateOf(emptyList<File>()) }
    var brushes by remember(controller) { mutableStateOf(emptyList<BrushDropGroup>()) }
    LaunchedEffect(controller, dropped) {
        val files = dropped
        if (files.isNotEmpty()) {
            brushes = withContext(Dispatchers.IO) { groupDroppedBrushes(files, bundledKrita) }
            dropped = emptyList()
        }
    }
    val start: (List<File>) -> Unit = { files ->
        if (active && files.isNotEmpty() && controller.canImportGallery && pending == null && report == null) {
            val batch = GalleryImport(files, prefs)
            pending = batch
            controller.session.checkGallery(batch) { result ->
                pending = null
                report = batch.finish(prefs, result)
            }
        }
    }
    val currentStart by rememberUpdatedState(start)
    LaunchedEffect(controller.session.error) {
        if (controller.session.error != null) pending = null
    }
    fun hasRequests() = pending != null || report != null || dropped.isNotEmpty() || brushes.isNotEmpty()
    val displaying = hasRequests()
    val acceptsDrop = active && controller.canImportGallery && !displaying
    val tab = controller.homeTab
    val folder = prefs.galleryFolders.current
    DisposableEffect(controller, acceptsDrop, tab, folder, displaying) {
        controller.homeImportDialog = displaying
        if (acceptsDrop) controller.fileDrops.gallery = { files ->
            if (controller.homeTab == tab && prefs.galleryFolders.current == folder &&
                controller.canImportGallery && !hasRequests()
            ) {
                val (presets, documents) = splitHomeDrop(files)
                dropped = presets
                if (documents.isNotEmpty()) currentStart(documents)
            }
        }
        onDispose {
            controller.homeImportDialog = false
            controller.fileDrops.gallery = null
        }
    }
    // Mixed drops validate the documents first. Never stack the brush prompt on an import report.
    if (brushes.isNotEmpty() && pending == null && report == null && controller.canImportGallery) {
        val group = brushes.first()
        val request = group.files
        fun dismiss() {
            if (brushes.firstOrNull() === group) brushes = brushes.drop(1)
        }
        key(group) {
            if (group.format != BrushDropFormat.Library) {
                val bundle = group.format == BrushDropFormat.StampBundle
                val titleRes = if (bundle) Res.string.stamp_bundle_import else Res.string.abr_import_brushes
                val importTitle = stringResource(titleRes)
                val question = if (bundle) Res.string.stamp_bundle_drop else Res.string.abr_confirm_stamps
                RevoConfirmDialog(
                    importTitle, stringResource(question, request.size),
                    stringResource(Res.string.confirm), stringResource(Res.string.cancel),
                    onConfirm = {
                        if (brushes.firstOrNull() === group && controller.canImportGallery) {
                            dismiss()
                            if (bundle) controller.importStampBundles(importTitle, request)
                            else controller.importAbrStamps(importTitle, request)
                        }
                    },
                    onDismissRequest = ::dismiss,
                )
            } else if (bundledKrita) {
                DroppedBrushDialog(request, controller.state.presets.catalog, dismiss = ::dismiss) { name, message ->
                    if (brushes.firstOrNull() === group && controller.canImportGallery) {
                        dismiss()
                        controller.importDroppedBrushes(request, name) { notify(message) }
                    }
                }
            } else {
                StudioMessage(
                    stringResource(Res.string.file_error),
                    stringResource(Res.string.brush_library_unavailable),
                    ::dismiss,
                )
            }
        }
    }
    pending?.takeIf { controller.state.busy }?.let { batch ->
        val cancel = {
            batch.cancelled = true
            pending = null
        }
        RevoDialogSurface(cancel, maxWidth = 380.dp) {
            Text(title, color = RevoTheme.colors.text)
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(Res.string.gallery_import_checking, batch.checked, batch.total),
                color = RevoTheme.colors.subText,
            )
            LinearProgressIndicator(
                progress = { batch.checked.toFloat() / batch.total },
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), color = RevoTheme.colors.accent,
            )
            RevoTextButton(cancel, Modifier.align(Alignment.End)) { Text(stringResource(Res.string.cancel)) }
        }
    }
    report?.let { result ->
        val message = stringResource(Res.string.gallery_import_added, result.files.size)
        if (result.duplicates == 0 && result.invalid.isEmpty() && result.overflow == 0) {
            LaunchedEffect(result) {
                report = null
                notify(message)
            }
        } else {
            val lines = mutableListOf(message)
            if (result.duplicates > 0) lines += stringResource(Res.string.gallery_import_duplicates, result.duplicates)
            if (result.overflow > 0) lines += stringResource(Res.string.gallery_import_full, result.overflow)
            if (result.invalid.isNotEmpty()) {
                lines += stringResource(Res.string.gallery_import_invalid, result.invalid.size)
                lines += result.invalid.take(8)
                if (result.invalid.size > 8) lines += "…"
            }
            StudioMessage(title, lines.joinToString("\n")) { report = null }
        }
    }
    return {
        if (controller.homeTab == 1 && controller.canImportGallery && !displaying) {
            controller.showFileDialog({ controller.pickGalleryFiles(title) }, start)
        }
    }
}
