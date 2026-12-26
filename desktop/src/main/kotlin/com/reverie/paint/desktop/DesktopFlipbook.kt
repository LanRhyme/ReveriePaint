// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.transfer
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.studio.Flipbook
import com.reverie.paint.studio.FrameSequence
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
