// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.ImportedPalette
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.readPalette
import com.reverie.paint.desktop.files.writePalette
import java.awt.Window
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

internal data class ExportPalette(val name: String, val colors: List<String>)

private fun assetPicker(directory: File?, title: String, extensions: List<String>) = JFileChooser(directory).apply {
    dialogTitle = title
    isAcceptAllFileFilterUsed = false
    fileFilter = FileNameExtensionFilter(extensions.joinToString { "*.$it" }, *extensions.toTypedArray())
}

internal fun chooseBrushAssets(owner: Window?, directory: File?, title: String, extensions: List<String>): List<File>? {
    val chooser = assetPicker(directory, title, extensions).apply { isMultiSelectionEnabled = true }
    if (chooser.showOpenDialog(owner) != JFileChooser.APPROVE_OPTION) return null
    return chooser.selectedFiles.toList().ifEmpty { listOfNotNull(chooser.selectedFile) }.ifEmpty { null }
}

internal fun assetChooser(
    owner: Window?,
    directory: File?,
    title: String,
    extensions: List<String>,
    save: Boolean,
    suggestedName: String? = null,
): File? {
    val chooser = assetPicker(directory, title, extensions).apply {
        if (save) selectedFile = File(currentDirectory, suggestedName ?: "ReveriePaint.${extensions.first()}")
    }
    val result = if (save) chooser.showSaveDialog(owner) else chooser.showOpenDialog(owner)
    if (result != JFileChooser.APPROVE_OPTION) return null
    val file = chooser.selectedFile ?: return null
    if (save && file.extension.isEmpty()) return File(file.parentFile, "${file.name}.${extensions.first()}")
    if (file.extension.lowercase() !in extensions) fail(FileError.EXTENSION)
    return file
}

internal fun transferPalette(file: File, palette: ExportPalette?): ImportedPalette? {
    if (palette == null) return readPalette(file)
    writePalette(file, palette.name, palette.colors)
    return null
}
