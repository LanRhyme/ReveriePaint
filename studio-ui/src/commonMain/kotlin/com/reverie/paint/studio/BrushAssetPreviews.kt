// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One immutable source per asset kind and library. Only the composition thread touches the LRU. */
internal class BrushAssetPreviews(
    val custom: Map<String, String> = emptyMap(),
    val read: suspend (String) -> ImageBitmap? = { null },
    // Match Android's 12 MiB per kind for RGBA previews. Also bound tiny icons and their keys.
    private val maxPixels: Long = 12L * 1024 * 1024 / 4,
) {
    private val images = linkedMapOf<String, ImageBitmap>()
    private var pixels = 0L
    private var generation = 0L

    private val ImageBitmap.area get() = width.toLong() * height

    fun peek(name: String): ImageBitmap? = images.remove(name)?.also { images[name] = it }

    suspend fun load(name: String): ImageBitmap? {
        val request = generation
        val image = readBrushPreview(name, read) ?: return null
        if (request != generation || image.area !in 1L..maxPixels) return image
        images.remove(name)?.let { pixels -= it.area }
        while (pixels + image.area > maxPixels || images.size >= 128) {
            pixels -= images.remove(images.keys.first())!!.area
        }
        images[name] = image
        pixels += image.area
        return image
    }

    fun clear() {
        generation++
        images.clear()
        pixels = 0L
    }
}

/** Retry once on the next frame, but never retain failures or finish work for a disposed tile. */
internal suspend fun readBrushPreview(name: String, read: suspend (String) -> ImageBitmap?): ImageBitmap? {
    suspend fun attempt(): ImageBitmap? = try {
        read(name)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    val result = attempt() ?: run {
        withFrameNanos { }
        attempt()
    }
    currentCoroutineContext().ensureActive()
    return result
}
