// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.desktop.files.readRecentPreview
import com.reverie.paint.model.CanvasTemplate
import com.reverie.paint.studio.home.ArtworkAnimation
import com.reverie.paint.studio.home.HomeArtwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Window-local equivalent of Android's gallery thumbnail cache. A card may outlive eviction.
 * The UI thread owns the LRU. Only the bounded preview decode runs on the IO dispatcher.
 */
internal class DesktopGalleryThumbnails(
    private val maxEntries: Int = 48, // 48 RGBA previews at 384 × 384 occupy at most 27 MiB.
    private val read: (File) -> ImageBitmap? = { readRecentPreview(it)?.image },
) {
    private data class Entry(
        val modified: Long, val size: Long?, val animation: ArtworkAnimation?, val image: ImageBitmap,
    )

    private val entries = LinkedHashMap<File, Entry>(maxEntries, .75f, true)
    val previewIo = Dispatchers.IO.limitedParallelism(2)
    private var generation by mutableIntStateOf(0)

    // A memory trim must not restart visible decoders. Mounted cards still own their images.
    fun releaseUnused() = entries.clear()

    fun clear() {
        releaseUnused()
        generation++
    }

    fun retain(files: List<File>) {
        // Use the whole gallery index here. The first scan batch only contains twelve items.
        entries.keys.retainAll(files.toSet())
    }

    fun invalidate(file: File) {
        entries.remove(file.absoluteFile.normalize())
        generation++
    }

    @Composable
    fun thumbnail(item: HomeArtwork): ImageBitmap? =
        thumbnail(item.key, item.modified, item.fileSize, item.animation)

    // Each template import owns a new UUID file. Renaming and moving categories only edit the index.
    @Composable
    fun thumbnail(item: CanvasTemplate): ImageBitmap? =
        thumbnail(item.filePath, item.createdAt, size = null, animation = null)

    @Composable
    private fun thumbnail(path: String, modified: Long, size: Long?, animation: ArtworkAnimation?): ImageBitmap? {
        if (path.isBlank()) return null
        val request = generation
        return key(this, path, modified, size, animation, request) {
            val file = remember { File(path).absoluteFile.normalize() }
            val hit = remember {
                entries[file]?.takeIf {
                    it.modified == modified && it.size == size && it.animation == animation
                }
            }
            hit?.image ?: produceState<ImageBitmap?>(null) {
                val image = withContext(previewIo) { read(file) } ?: return@produceState
                // A refresh or successful overwrite can precede disposal of this card's coroutine.
                if (request != generation) return@produceState
                entries[file] = Entry(modified, size, animation, image)
                if (entries.size > maxEntries) entries.remove(entries.keys.first())
                value = image
            }.value
        }
    }
}
