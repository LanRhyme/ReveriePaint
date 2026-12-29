// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.readReference
import com.reverie.paint.model.ProjectReferences
import com.reverie.paint.studio.PaintingReferenceAlbum
import com.reverie.paint.studio.ReferenceImage
import com.reverie.paint.studio.resources.*
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

private val ReferenceImage.bytes get() = bitmap.width.toLong() * bitmap.height * 4

/** Paths are only used for deduplication during one picker visit. Never put them in the cache or the artwork. */
internal class DesktopReferenceAlbum(
    val images: List<ReferenceImage>,
    val selected: List<ReferenceImage> = images,
    private val sources: Map<File, ReferenceImage> = emptyMap(),
) {
    fun selecting(next: List<ReferenceImage>) = DesktopReferenceAlbum(images, next.toList(), sources)

    fun canApply(next: List<ReferenceImage>): Boolean =
        next.size <= ProjectReferences.MAX_IMAGES && next.sumOf { it.bytes } <= ProjectReferences.MAX_BYTES

    /** Worker only. Keep the old draft intact until every selected file has decoded successfully. */
    fun append(files: List<File>): DesktopReferenceAlbum {
        var budget = ProjectReferences.MAX_BYTES - selected.sumOf { it.bytes }
        if (budget < 0) fail(FileError.LIMIT)
        val next = selected.toMutableList()
        val known = sources.toMutableMap()
        for (file in files) {
            if (next.size == ProjectReferences.MAX_IMAGES) break
            val path = file.absoluteFile.normalize()
            val image = known.getOrPut(path) { ReferenceImage(file.name, readReference(file, budget)) }
            if (image in next) continue
            if (image.bytes > budget) fail(FileError.LIMIT)
            next.add(image)
            budget -= image.bytes
        }
        // A deselected thumbnail may be checked again. Bound that history separately from the selected previews.
        var history = ProjectReferences.MAX_BYTES.toLong()
        val retained = images.filter { image ->
            if (image in next || image.bytes > history) false else {
                history -= image.bytes
                true
            }
        }.take(ProjectReferences.MAX_IMAGES)
        val available = next + retained
        return DesktopReferenceAlbum(available, next, known.filterValues { it in available })
    }
}

private fun DesktopController.pickReferences(): List<File>? {
    val types = DocumentFiles.imageExtensions
    val chooser = JFileChooser(prefs.directory).apply {
        dialogTitle = labels.reference
        isAcceptAllFileFilterUsed = false
        isMultiSelectionEnabled = true
        fileFilter = FileNameExtensionFilter(types.joinToString { "*.$it" }, *types.toTypedArray())
    }
    if (chooser.showOpenDialog(owner) != JFileChooser.APPROVE_OPTION) return null
    return chooser.selectedFiles.toList().ifEmpty { listOfNotNull(chooser.selectedFile) }.takeIf { it.isNotEmpty() }
}

internal fun DesktopController.addReferenceFiles(
    album: Modal.ReferenceAlbum, selected: List<ReferenceImage>, choose: () -> List<File>? = { pickReferences() },
) {
    if (modal !== album || state.reference !== album.owner || choosing || state.busy) return
    val pending = Modal.ReferenceAlbum(album.owner, album.draft.selecting(selected), album.returnToPreview)
    modal = pending
    if (selected.size >= ProjectReferences.MAX_IMAGES) {
        session.error = SessionError(Res.string.reference_album_max_hint)
        return
    }
    showFileDialog(choose) { files ->
        if (modal !== pending || state.reference !== album.owner || files.isEmpty()) return@showFileDialog
        prefs.directory = files.first().parentFile
        transferAsset({ pending.draft.append(files) }) { result ->
            if (modal === pending && state.reference === album.owner) {
                modal = Modal.ReferenceAlbum(album.owner, result, album.returnToPreview)
            }
        }
    }
}

@Composable
internal fun DesktopReferencePicker(controller: DesktopController, album: Modal.ReferenceAlbum) {
    if (controller.state.reference !== album.owner) {
        LaunchedEffect(album) { if (controller.modal === album) controller.modal = null }
        return
    }
    if (controller.choosing || controller.state.busy) return
    key(album) {
        PaintingReferenceAlbum(
            images = album.draft.images,
            initialSelection = album.draft.selected,
            onDismiss = { controller.finishAlbum(album, null) },
            onConfirm = { controller.finishAlbum(album, it) },
            onOpenFiles = { controller.addReferenceFiles(album, it) },
        )
    }
}
