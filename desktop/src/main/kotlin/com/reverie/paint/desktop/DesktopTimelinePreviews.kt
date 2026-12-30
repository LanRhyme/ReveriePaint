// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.Point2D
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.TimelineThumbnail
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/** All three readers share the painting queue. No temporary seek, frame edit or mutable tile escapes it. */
internal class DesktopTimelinePreviews(
    private val state: StudioState, private val engine: Executor,
    private val publish: (() -> Unit) -> Unit, private val current: (Long) -> Boolean,
) {
    private data class Projection(val image: ImageBitmap, val center: Point2D?)

    fun motion(layer: Long, pose: LayerPose?, deliver: (ImageBitmap?, Point2D?) -> Unit) {
        val time = state.animation.timeline?.current
        read(768, 768, { revision, image, pixels ->
            if (!Core.renderMotionPreview(revision, layer, pose, pixels, image.width, image.height)) null
            else Projection(image.toComposeImageBitmap(), if (pose == null) Core.motionCenter(layer) else null)
        }) { result ->
            val frame = result.takeIf { time == state.animation.timeline?.current }
            deliver(frame?.image, frame?.center)
        }
    }

    fun thumbnail(layer: Long, time: Int, deliver: (TimelineThumbnail?) -> Unit) =
        key(layer, time, 96, 72, deliver)

    fun shift(layer: Long, time: Int, deliver: (ImageBitmap?) -> Unit) =
        key(layer, time, 1280, 1280) { deliver(it?.image) }

    private fun key(layer: Long, time: Int, width: Int, height: Int, deliver: (TimelineThumbnail?) -> Unit) {
        read(width, height, { revision, image, pixels ->
            when (Core.renderTimelineKeyPreview(revision, layer, time, pixels, image.width, image.height)) {
                0 -> TimelineThumbnail(null, blank = true)
                1 -> TimelineThumbnail(image.toComposeImageBitmap(), blank = false)
                else -> null
            }
        }, deliver)
    }

    private fun <T> read(
        maxWidth: Int, maxHeight: Int, render: (Long, BufferedImage, IntArray) -> T?, deliver: (T?) -> Unit,
    ) {
        val revision = state.animation.thumbnailRevision
        val (w, h) = state.document.let { it.width to it.height }
        val scale = minOf(maxWidth.toFloat() / w.coerceAtLeast(1), maxHeight.toFloat() / h.coerceAtLeast(1))
        val cap = (maxOf(w, h) * scale).toInt().coerceAtLeast(1)
        try {
            engine.execute {
                val result = if (w < 1 || h < 1 || !current(revision)) null else try {
                    val (width, height) = AnimationPlaybackModel.proxySize(w, h, cap)
                    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
                    render(revision, image, (image.raster.dataBuffer as DataBufferInt).data)
                } catch (_: RuntimeException) {
                    null
                } catch (_: LinkageError) {
                    null
                }
                publish { deliver(result.takeIf { revision == state.animation.thumbnailRevision }) }
            }
        } catch (_: RejectedExecutionException) {
            deliver(null)
        }
    }
}
