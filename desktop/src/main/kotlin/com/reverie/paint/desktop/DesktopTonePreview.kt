// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.StudioDocument
import com.reverie.paint.studio.StudioTone
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.util.concurrent.Executor
import kotlin.math.roundToInt

/** Requests are made on the EDT. At most one in-flight preview and one replacement are retained. */
internal class DesktopTonePreview(
    val original: StudioDocument,
    private val engine: Executor,
    private val publish: (() -> Unit) -> Unit,
    private val failed: (Throwable) -> Unit,
) : AutoCloseable {
    var image by mutableStateOf<ImageBitmap?>(null)
        private set
    private var queued: StudioTone? = null
    private var rendering = false
    private var closed = false

    fun request(tone: StudioTone) {
        if (closed) return
        if (rendering) {
            queued = tone
            return
        }
        rendering = true
        engine.execute {
            val result = try {
                Result.success(render(tone))
            } catch (failure: Exception) {
                Result.failure(failure)
            } catch (failure: LinkageError) {
                Result.failure(failure)
            }
            publish {
                rendering = false
                val replacement = queued
                queued = null
                if (closed || (replacement != null && replacement != tone)) {
                    result.getOrNull()?.close()
                    if (!closed && replacement != null) request(replacement)
                } else {
                    result.fold({ image = it.asComposeImageBitmap() }, failed)
                }
            }
        }
    }

    /** Always sample the unmodified document. Only Apply writes pixels or pushes an undo record. */
    private fun render(tone: StudioTone): Bitmap {
        val scale = minOf(1f, 512f / maxOf(original.width, original.height))
        val width = (original.width * scale).roundToInt().coerceAtLeast(1)
        val height = (original.height * scale).roundToInt().coerceAtLeast(1)
        val pixels = checkNotNull(
            Core.renderTonePreview(width, height, tone.table(), tone.luminance, tone.opacity),
        )
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
        val bitmap = Bitmap()
        if (!bitmap.installPixels(info, pixels, width * 4)) {
            bitmap.close()
            error("Tone preview failed")
        }
        return bitmap.setImmutable()
    }

    override fun close() {
        closed = true
        queued = null
        image = null
    }
}
