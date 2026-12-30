// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.reverie.paint.model.TransformPreviewPolicy
import com.reverie.paint.studio.DisplayTile
import com.reverie.paint.studio.StudioDocument
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.util.concurrent.Executor

internal class TiledPreview<T : Any>(
    val frames: DesktopFrames,
    val render: (T) -> List<DisplayTile>,
)

/** Requests are made on the EDT. At most one in-flight preview and one replacement are retained. */
internal class DesktopEditPreview<T : Any>(
    val original: StudioDocument,
    private val engine: Executor,
    private val publish: (() -> Unit) -> Unit,
    private val failed: (Throwable) -> Unit,
    private val maxSide: Int = 512,
    private val onFrame: () -> Unit = {},
    private val tiled: TiledPreview<T>? = null,
    private val onClose: () -> Unit = {},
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
                Result.success(renderFrame(plan))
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
                    result.getOrNull()?.invoke(false)
                } else {
                    // Even when rendering takes longer than the input interval, a continuous drag
                    // must still show progress. Only the most recent waiting request is started.
                    result.fold({
                        it(true)
                        onFrame()
                    }, failed)
                    if (replacement != null && replacement != plan) request(replacement)
                }
            }
        }
    }

    /** The EDT accepts or retires every worker result, including a late frame after dismissal. */
    private fun renderFrame(plan: T): (Boolean) -> Unit {
        if (tiled != null) {
            val next = tiled.render(plan)
            return { show ->
                if (show) tiled.frames.present(next)
                else next.forEach { it.bitmap.asSkiaBitmap().close() }
            }
        }
        val bitmap = render(plan)
        return { show ->
            if (show) image = bitmap.asComposeImageBitmap() else bitmap.close()
        }
    }

    /** Always sample the unmodified document. Only Apply writes pixels or pushes an undo record. */
    private fun render(plan: T): Bitmap {
        val (width, height) = TransformPreviewPolicy.previewSize(original.width, original.height, maxDim = maxSide)
        val pixels = checkNotNull(renderPixels(width, height, plan))
        return previewBitmap(width, height, pixels)
    }

    override fun close() {
        if (closed) return
        closed = true
        tiled?.frames?.present(emptyList())
        onClose()
        queued = null
        image = null
    }
}

internal fun previewBitmap(width: Int, height: Int, pixels: ByteArray): Bitmap {
    check(pixels.size == width * height * 4)
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    val bitmap = Bitmap()
    if (!bitmap.installPixels(info, pixels, width * 4)) {
        bitmap.close()
        error("Edit preview failed")
    }
    return bitmap.setImmutable()
}
