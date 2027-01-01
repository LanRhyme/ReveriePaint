/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.graphics.Bitmap
import android.net.Uri
import com.reverie.paint.model.CustomToolIcon
import com.reverie.paint.model.Tool
import com.reverie.paint.model.ToolIconPack
import com.reverie.paint.model.read
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal suspend fun PaintViewModel.previewToolIconPack(uri: Uri): ToolIconPack.Preview<Bitmap> =
    withContext(Dispatchers.IO) {
        val stream = appContext.contentResolver.openInputStream(uri) ?: throw IOException()
        stream.use { input ->
            ToolIconPack(Tool.toolbarEntries.map { it.id }).read(input, appContext.cacheDir) { bytes ->
                ensureActive()
                decodeCustomToolIcon(pngOnly = true) { bytes.inputStream() }
            }
        }
    }

/** Publish one settings change only after every previewed icon has been written successfully. */
internal suspend fun PaintViewModel.saveToolIconImages(images: Map<String, Bitmap>, tint: Boolean) {
    if (images.isEmpty()) return
    val files = mutableMapOf<String, File>()
    var published = false
    var replaced = emptyList<String>()
    try {
        withContext(Dispatchers.IO) {
            val dir = customToolIconsDir()
            for ((id, image) in images) {
                ensureActive()
                val file = File.createTempFile("icon-", ".png", dir)
                files[id] = file
                file.outputStream().use { out ->
                    if (!image.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException()
                }
            }
        }
        val current = customToolIcons
        replaced = files.keys.mapNotNull { (current[it] as? CustomToolIcon.Image)?.fileName }.distinct()
        val additions = files.mapValues { CustomToolIcon.Image(it.value.name, tint) }
        publishCustomToolIcons(current + additions)
        published = true
        for ((id, image) in images) {
            CustomToolIconBitmapCache.put(files.getValue(id).name, image)
        }
    } finally {
        withContext(NonCancellable + Dispatchers.IO) {
            if (published) {
                replaced.forEach { deleteUnusedTempIconFile(it) }
            } else {
                files.values.forEach { it.delete() }
            }
        }
    }
}
