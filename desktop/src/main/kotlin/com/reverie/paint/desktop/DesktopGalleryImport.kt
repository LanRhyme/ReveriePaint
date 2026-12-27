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
import com.reverie.paint.desktop.files.checkGalleryDocument
import com.reverie.paint.studio.StudioMessage
import com.reverie.paint.studio.resources.*
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import org.jetbrains.compose.resources.stringResource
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
        val added = prefs.addGalleryFiles(result.files, folder)
        if (added.size == result.files.size) return result
        return result.copy(
            files = added,
            invalid = result.invalid + (result.files - added.toSet()).map { it.name },
        )
    }

    fun checkFiles(progress: (Int) -> Unit = {}): GalleryImportResult {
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
                    checkGalleryDocument(file)
                    version.checkCurrent()
                    accepted.add(file)
                } catch (_: Exception) {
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

/** Both the gallery menu and an external multi-file drop add references to the current virtual stack. */
@Composable
internal fun galleryImporter(
    controller: DesktopController, active: Boolean, notify: (String) -> Unit,
): () -> Unit {
    val prefs = controller.prefs
    val title = stringResource(Res.string.gallery_import_title)
    var pending by remember(controller) { mutableStateOf<GalleryImport?>(null) }
    var report by remember(controller) { mutableStateOf<GalleryImportResult?>(null) }
    val start: (List<File>) -> Unit = { files ->
        if (active && files.isNotEmpty() && controller.canImportGallery && report == null) {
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
    val acceptsDrop = active && report == null
    DisposableEffect(controller, acceptsDrop) {
        if (acceptsDrop) controller.galleryDrop = { currentStart(it) }
        onDispose { controller.galleryDrop = null }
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
        if (controller.canImportGallery) controller.showFileDialog({ controller.pickGalleryFiles(title) }, start)
    }
}
