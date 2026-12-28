// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.reverie.paint.model.TransformPreviewPolicy
import com.reverie.paint.studio.StudioDocument
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.util.concurrent.Executor

/** Requests are made on the EDT. At most one in-flight preview and one replacement are retained. */
internal class DesktopEditPreview<T : Any>(
    val original: StudioDocument,
    private val engine: Executor,
    private val publish: (() -> Unit) -> Unit,
    private val failed: (Throwable) -> Unit,
    private val maxSide: Int = 512,
    private val onFrame: () -> Unit = {},
    private val renderPixels: (Int, Int, T) -> ByteArray?,
) : AutoCloseable {
    var image by mutableStateOf<ImageBitmap?>(null)
        private set
    private var queued: T? = null
    var rendering = false
        private set
    private var closed = false

    fun request(plan: T) {
        if (closed) return
        if (rendering) {
            queued = plan
            return
        }
        rendering = true
        engine.execute {
            val result = try {
                Result.success(render(plan))
            } catch (failure: Exception) {
                Result.failure(failure)
            } catch (failure: LinkageError) {
                Result.failure(failure)
            }
            publish {
                rendering = false
                val replacement = queued
                queued = null
                if (closed) {
                    result.getOrNull()?.close()
                } else {
                    // Even when rendering takes longer than the input interval, a continuous drag
                    // must still show progress. Only the most recent waiting request is started.
                    result.fold({
                        image = it.asComposeImageBitmap()
                        onFrame()
                    }, failed)
                    if (replacement != null && replacement != plan) request(replacement)
                }
            }
        }
    }

    /** Always sample the unmodified document. Only Apply writes pixels or pushes an undo record. */
    private fun render(plan: T): Bitmap {
        val (width, height) = TransformPreviewPolicy.previewSize(original.width, original.height, maxDim = maxSide)
        val pixels = checkNotNull(renderPixels(width, height, plan))
        check(pixels.size == width * height * 4)
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
        val bitmap = Bitmap()
        if (!bitmap.installPixels(info, pixels, width * 4)) {
            bitmap.close()
            error("Edit preview failed")
        }
        return bitmap.setImmutable()
    }

    override fun close() {
        closed = true
        queued = null
        image = null
    }
}
