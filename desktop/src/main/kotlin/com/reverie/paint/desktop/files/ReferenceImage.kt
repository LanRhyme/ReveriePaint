// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.io.File
import java.io.IOException

/** Safe on an independent I/O worker. The reference never enters the painting engine. */
@Throws(IOException::class)
internal fun readReference(file: File): ImageBitmap = fileIO(FileError.DAMAGED) {
    val extension = file.extension.lowercase()
    if (extension !in DocumentFiles.exportExtensions) fail(FileError.EXTENSION)
    checkFileSize(file)
    readRaster(file, png = extension == "png", maxEdge = 2048).toComposeImageBitmap()
}
