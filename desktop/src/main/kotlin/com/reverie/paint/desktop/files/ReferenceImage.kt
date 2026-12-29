// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.model.ProjectReferences
import java.io.File
import java.io.IOException
import kotlin.math.sqrt

/** Safe on an independent I/O worker. The reference never enters the painting engine. */
@Throws(IOException::class)
internal fun readReference(
    file: File, budget: Long = ProjectReferences.MAX_BYTES.toLong(),
): ImageBitmap = fileIO(FileError.DAMAGED) {
    val extension = file.extension.lowercase()
    if (extension !in DocumentFiles.imageExtensions) fail(FileError.EXTENSION)
    checkFileSize(file)
    if (budget < 4 || file.length() > ProjectReferences.MAX_BYTES) fail(FileError.LIMIT)
    val image = readRaster(file, png = extension == "png", maxEdge = 2048)
    val size = image.width.toLong() * image.height * 4
    if (size <= budget) return@fileIO image.toComposeImageBitmap()
    val scale = sqrt(budget.toDouble() / size)
    val width = (image.width * scale).toInt().coerceAtLeast(1)
    val height = (image.height * scale).toInt().coerceAtLeast(1)
    if (width.toLong() * height * 4 > budget) fail(FileError.LIMIT)
    image.resizedRaster(width, height).toComposeImageBitmap()
}
