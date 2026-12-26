// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.asComposeImageBitmap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.MixingDispatch
import com.reverie.paint.studio.MixingFrame
import com.reverie.paint.studio.StudioMixingState.Companion.HEIGHT
import com.reverie.paint.studio.StudioMixingState.Companion.WIDTH
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** Palette and document commands run on the same serial executor but have separate histories. */
internal class DesktopMixing(
    private val engine: ScheduledExecutorService,
    private val post: (() -> Unit) -> Unit,
    private val report: (Throwable) -> Unit,
) : MixingDispatch {
    private val transfer by lazy(LazyThreadSafetyMode.NONE) { ByteArray(WIDTH * HEIGHT * 4) }
    private var nextFrame = System.nanoTime()

    override fun submit(commands: FloatArray, count: Int, publish: (MixingFrame?) -> Unit) {
        // Bound display transfers on high-rate pens without sleeping on the document thread.
        val now = System.nanoTime()
        val delay = (nextFrame - now).coerceAtLeast(0L)
        nextFrame = now + delay + 12_000_000L
        try {
            engine.schedule({
                val frame = try {
                    render(commands, count)
                } catch (failure: Exception) {
                    report(failure)
                    null
                } catch (failure: LinkageError) {
                    report(failure)
                    null
                }
                post { publish(frame) }
            }, delay, TimeUnit.NANOSECONDS)
        } catch (closed: RejectedExecutionException) {
            publish(null)
            report(closed)
        }
    }

    private fun render(commands: FloatArray, count: Int): MixingFrame {
        val result = Core.processMixingPalette(commands, count, transfer)
        check(result >= 0) { "Mixing palette rejected the command batch" }
        val bitmap = Bitmap()
        try {
            // The portable mixing surface writes RGBA, unlike the document's BGRA transfer.
            val info = ImageInfo(WIDTH, HEIGHT, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
            check(bitmap.installPixels(info, transfer, WIDTH * 4))
            val image = bitmap.setImmutable().asComposeImageBitmap()
            return MixingFrame(image, (result ushr 32).toInt(), result.toInt())
        } catch (failure: Throwable) {
            bitmap.close()
            throw failure
        }
    }
}
