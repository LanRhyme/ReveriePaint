/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.createNewPalette
import com.reverie.paint.core.updateBrushColor
import com.reverie.paint.core.updateHomePaletteMode
import com.reverie.paint.model.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.max
import com.reverie.paint.studio.home.ColorInspirationCard
import com.reverie.paint.studio.home.HomePalette
import com.reverie.paint.studio.home.extractArtworkPalette

@Composable
internal fun ArtworkInspirationCard(
    vm: PaintViewModel,
    colors: HomePalette,
    backdrop: Modifier?,
    project: Project?,
    isEditing: Boolean,
) {
    val context = LocalContext.current
    val saved = stringResource(R.string.home_palette_saved_toast)
    val applied = stringResource(R.string.home_palette_color_applied)
    ColorInspirationCard(
        colors = colors,
        backdrop = backdrop,
        mode = vm.homePaletteMode,
        onMode = vm::updateHomePaletteMode,
        artworkKey = project?.let { "${it.filePath}:${it.previewPath}:${it.lastModified}" },
        artworkName = project?.name,
        loadColors = { project?.let { withContext(Dispatchers.IO) { extractPaletteFromProject(it) } } },
        onSave = { name, colors ->
            vm.createNewPalette(name, colors)
            Toast.makeText(context, saved.format(name), Toast.LENGTH_SHORT).show()
        },
        onSelect = { hex, _ ->
            vm.updateBrushColor(hex)
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            manager?.setPrimaryClip(ClipData.newPlainText("hex", hex))
            Toast.makeText(context, applied.format(hex), Toast.LENGTH_SHORT).show()
        },
        isEditing = isEditing,
    )
}

private fun extractPaletteFromProject(project: Project): List<String>? {
    var bmp = runCatching {
        val src = project.filePath.takeIf { it.isNotBlank() }?.let(::File)
        if (src != null && src.isFile && src.extension.lowercase() in setOf("revp", "kra")) {
            ZipFile(src).use { zip ->
                val entry = zip.getEntry("preview.png")
                    ?: zip.getEntry("mergedimage.png")
                    ?: zip.getEntry("thumbnail.png")
                entry?.let {
                    val bytes = zip.getInputStream(it).use { s -> s.readBytes() }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    val longEdge = max(bounds.outWidth, bounds.outHeight)
                    while (longEdge / (sample * 2) >= 64) sample *= 2
                    BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                }
            }
        } else {
            null
        }
    }.getOrNull()

    if (bmp == null && project.previewPath.isNotBlank()) {
        val file = File(project.previewPath)
        if (file.isFile) {
            bmp = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                val longEdge = max(bounds.outWidth, bounds.outHeight)
                while (longEdge / (sample * 2) >= 64) sample *= 2
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
            }.getOrNull()
        }
    }

    val bitmap = bmp ?: return null
    try {
        return extractArtworkPalette(bitmap.width, bitmap.height, bitmap::getPixel)
    } finally {
        bitmap.recycle()
    }
}
