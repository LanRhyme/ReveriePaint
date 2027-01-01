// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.BrushPressure
import com.reverie.paint.studio.brushPressure
import com.reverie.paint.studio.RasterBrushSettings
import com.reverie.paint.studio.forStroke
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
import java.io.IOException
import java.util.concurrent.ScheduledExecutorService

/** Lazy rows cancel when scrolled off screen. Only one preview can queue ahead of a drawing command.
 * The dispatcher borrows the session's worker and must never shut it down. */
internal class DesktopBrushPreviews(engine: ScheduledExecutorService, private val painting: () -> Boolean) {
    private val dispatcher = engine.asCoroutineDispatcher()
    private val lock = Mutex()
    private val format = ImageInfo(360, 56, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    private data class Key(
        val name: String, val settings: StudioPresetSettings? = null, val raster: RasterBrushSettings? = null,
    )
    private val cache = LinkedHashMap<Key, ImageBitmap>(128, .75f, true)

    // Engine thread only. A visible row can still own its bitmap after eviction.
    fun clear() = cache.clear()

    suspend fun render(name: String, settings: StudioPresetSettings?): ImageBitmap? {
        if (name !in Core.presetNames || settings != null && settings.filename != name) return null
        return preview(Key(name, settings)) {
            val edits = settings?.run {
                floatArrayOf(size, opacity, preset.flow, preset.angle, preset.spacing).withPressure(preset.pressure)
            }
            Core.renderPresetPreview(name, edits ?: floatArrayOf(), settings?.preset?.dynamics?.encoded.orEmpty())
        }
    }

    suspend fun renderRaster(
        name: String, settings: RasterBrushSettings?, surfaces: DesktopRasterSurface,
    ): ImageBitmap? = preview(Key(name, raster = settings)) {
        try {
            surfaces.renderStampPreview(name, settings)
        } catch (_: IOException) {
            // A custom texture can disappear between restoring a library and scrolling to this row.
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private suspend fun preview(key: Key, draw: () -> ByteArray?): ImageBitmap? {
        // Wait for fast scrolls and continuous slider drags to settle before loading a paintop.
        delay(if (key.settings == null && key.raster == null) 60L else 170L)
        return lock.withLock {
            while (withContext(dispatcher) { painting() }) delay(40L)
            withContext(dispatcher) {
                cache[key]?.let { return@withContext it }
                val pixels = draw() ?: return@withContext null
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

/** Sample the same response as StrokeSamples on the worker. The default strip needs no curve payload. */
private fun FloatArray.withPressure(pressure: BrushPressure?): FloatArray {
    if (pressure == null || pressure == BrushPressure.Default) return this
    val steps = 256 // BrushPreviewPressure::Steps
    val result = copyOf(size + steps + 1)
    for (i in 0..steps) {
        result[size + i] = if (pressure.enabled) BrushPressure.response(i.toDouble() / steps, pressure.curve).toFloat()
        else 1f
    }
    return result
}

/** Called on the session worker with the same material cache as a document or scratchpad stroke. */
internal fun DesktopRasterSurface.renderStampPreview(name: String, settings: RasterBrushSettings?): ByteArray? {
    if (settings?.valid == false) return null
    val source = DesktopBundledStamps.read(name) ?: return null
    val tip = source.tip
    val preset = (settings?.preset ?: source.preset)?.forStroke() ?: return null
    val response = preset.nativeResponse()
    val config = floatArrayOf(
        preset.diameter, preset.opacity, preset.flow, settings?.angle ?: tip.angle, settings?.spacing ?: tip.spacing,
    ).withPressure(preset.input.brushPressure())
    return Core.renderStampPreview(
        config, tip.width, tip.height, tip.mask, prepare(preset.surface, pipe = source.pipe),
        settings?.scatter ?: source.scatter, settings?.scatterBothAxes ?: source.bothAxes,
        response?.sizeMinimum ?: -1f, response?.opacityMinimum ?: -1f, response?.flowMinimum ?: -1f,
        response?.stampPacket(),
    )
}
