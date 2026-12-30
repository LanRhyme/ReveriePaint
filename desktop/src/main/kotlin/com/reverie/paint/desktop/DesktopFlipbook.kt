// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.transfer
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.model.ONION_FUTURE_RGB
import com.reverie.paint.model.ONION_PAST_RGB
import com.reverie.paint.studio.Flipbook
import com.reverie.paint.studio.FrameProjection
import com.reverie.paint.studio.FrameSequence
import com.reverie.paint.studio.LayerEdit
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import kotlin.math.sqrt

/** On the engine thread, bound all immutable playback images together to about 24 MiB. */
internal fun prepareFlipbook(sequence: FrameSequence): Flipbook {
    require(sequence.playable)
    val info = Core.info()
    val cap = sqrt(6_000_000.0 / sequence.layers.size).toInt().coerceAtMost(960)
    val (width, height) = AnimationPlaybackModel.proxySize(info.width, info.height, cap)
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val argb = (image.raster.dataBuffer as DataBufferInt).data
    val frames = sequence.layers.map { index ->
        transfer(Core.renderAnimationFrame(index, sequence.background, argb, width, height))
        image.toComposeImageBitmap()
    }
    return Flipbook(sequence, frames)
}

/** Pack the JNI inputs when the frame changes. All in-progress stroke batches reuse this plan. */
internal class DesktopFrameProjection(private val plan: FrameProjection) {
    private val timeline = plan.background == FrameProjection.TIMELINE_KEYS ||
        plan.background == FrameProjection.TIMELINE_EXPOSURES
    private val packed = IntArray(plan.ghosts.size * 2).also { pairs ->
        plan.ghosts.forEachIndexed { i, frame ->
            val past = if (timeline) frame.layer < 0 else frame.layer < plan.active
            val tint = if (past) ONION_PAST_RGB else ONION_FUTURE_RGB
            pairs[i * 2] = frame.layer
            pairs[i * 2 + 1] = (frame.opacity shl 24) or tint
        }
    }

    fun transformView() = intArrayOf(plan.active, plan.background, plan.tint) + packed

    fun begin(rects: IntArray, force: Boolean) =
        Core.beginFrameTiles(rects, force, plan.active, plan.background, plan.tint, packed)

    fun previewOpacity(rects: IntArray, change: LayerEdit.Opacity) =
        Core.beginOpacityTiles(rects, change.index, change.value, plan.active, plan.background, plan.tint, packed)

    fun pick(x: Int, y: Int) = when (plan.background) {
        FrameProjection.SOLO_LAYER, FrameProjection.SOLO_RAW, FrameProjection.SOLO_MASK ->
            Core.pickSolo(x, y, plan.active, plan.background)
        FrameProjection.TIMELINE_KEYS, FrameProjection.TIMELINE_EXPOSURES -> Core.pick(x, y)
        else -> Core.pickFrame(x, y, plan.background)
    }
}
