// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileFilter
import javax.swing.filechooser.FileNameExtensionFilter
import javax.swing.plaf.basic.BasicFileChooserUI

/** Only change the extension of the default title. A user may have typed a different stem or path. */
internal class AnimationFileChooser(directory: File?, private val artwork: String) : JFileChooser(directory) {
    private var suggestion: String? = null

    fun suggest(extension: String) {
        val name = "$artwork.$extension"
        suggestion = name
        selectedFile = File(currentDirectory, name)
    }

    override fun setFileFilter(filter: FileFilter?) {
        // JFileChooser clears a selection not matching the new format *before* firing its filter event.
        // Read the editor as well, since typed text only becomes selectedFile on approval.
        val previous = suggestion
        val editor = ui as? BasicFileChooserUI
        val name = if (previous != null) editor?.fileName?.takeIf(String::isNotBlank) ?: selectedFile?.name else null
        super.setFileFilter(filter)
        if (previous == null || filter !is FileNameExtensionFilter) return
        if (name == previous) suggest(filter.extensions.first())
        else if (name != null && editor != null && editor.fileName != name) editor.fileName = name
    }
}
