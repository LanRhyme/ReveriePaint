// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.StudioPresetSettings
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.util.concurrent.ScheduledExecutorService

/** Lazy rows cancel when scrolled off screen. Only one preview can queue ahead of a drawing command.
 * The dispatcher borrows the session's worker and must never shut it down. */
internal class DesktopBrushPreviews(engine: ScheduledExecutorService, private val painting: () -> Boolean) {
    private val dispatcher = engine.asCoroutineDispatcher()
    private val lock = Mutex()
    private val format = ImageInfo(360, 56, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    private data class Key(val name: String, val settings: StudioPresetSettings?)
    private val cache = LinkedHashMap<Key, ImageBitmap>(128, .75f, true)

    // Engine thread only. A visible row can still own its bitmap after eviction.
    fun clear() = cache.clear()

    suspend fun render(name: String, settings: StudioPresetSettings?): ImageBitmap? {
        if (name !in Core.presetNames || settings != null && settings.filename != name) return null
        val key = Key(name, settings)
        // Wait for fast scrolls and continuous slider drags to settle before loading a paintop.
        delay(if (settings == null) 60L else 170L)
        return lock.withLock {
            while (withContext(dispatcher) { painting() }) delay(40L)
            withContext(dispatcher) {
                cache[key]?.let { return@withContext it }
                val edits = settings?.run { floatArrayOf(size, opacity, preset.flow, preset.angle, preset.spacing) }
                val pixels = Core.renderPresetPreview(
                    name, edits ?: floatArrayOf(), settings?.preset?.dynamics?.encoded.orEmpty(),
                ) ?: return@withContext null
                val bitmap = Bitmap()
                if (pixels.size != format.width * format.height * 4 ||
                    !bitmap.installPixels(format, pixels, format.width * 4)
                ) {
                    bitmap.close()
                    return@withContext null
                }
                val strip = bitmap.setImmutable().asComposeImageBitmap()
                cache[key] = strip
                if (cache.size > 128) cache.remove(cache.keys.first())
                strip
            }
        }
    }
}
