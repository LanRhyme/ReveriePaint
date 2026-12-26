// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.DocumentFiles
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

internal fun paletteChooser(
    owner: Window?,
    directory: File?,
    title: String,
    extract: Boolean,
    palette: ExportPalette?,
): File? {
    val extensions = if (extract) DocumentFiles.exportExtensions else listOf("gpl")
    val chooser = JFileChooser(directory).apply {
        dialogTitle = title
        isAcceptAllFileFilterUsed = false
        fileFilter = FileNameExtensionFilter(extensions.joinToString { "*.$it" }, *extensions.toTypedArray())
        if (palette != null) selectedFile = File(currentDirectory, "ReveriePaint.gpl")
    }
    val result = if (palette != null) chooser.showSaveDialog(owner) else chooser.showOpenDialog(owner)
    if (result != JFileChooser.APPROVE_OPTION) return null
    val file = chooser.selectedFile ?: return null
    if (palette != null && file.extension.isEmpty()) return File(file.parentFile, "${file.name}.gpl")
    if (file.extension.lowercase() !in extensions) fail(FileError.EXTENSION)
    return file
}

internal fun transferPalette(file: File, palette: ExportPalette?): ImportedPalette? {
    if (palette == null) return readPalette(file)
    writePalette(file, palette.name, palette.colors)
    return null
}
