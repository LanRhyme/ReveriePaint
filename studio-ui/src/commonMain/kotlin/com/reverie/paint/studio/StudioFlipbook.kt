// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AnimationPlaybackModel

/** Layer indices are bottom-first. A pinned bottom layer remains beneath every frame. */
data class FrameSequence(val layers: List<Int>, val background: Int) {
    val playable get() = layers.isNotEmpty()

    fun playbackOrder(mode: AnimationPlaybackMode): List<Int> {
        if (mode != AnimationPlaybackMode.PING_PONG || layers.size <= 2) return layers
        return layers + layers.subList(1, layers.lastIndex).asReversed()
    }

    companion object {
        fun from(document: StudioDocument, pin: Boolean): FrameSequence {
            if (!document.independentFrames) return FrameSequence(emptyList(), -1)
            val selected = document.layers.indices.filter { document.layers[it].visible }
            val hasBase = pin && selected.size > 1 && selected.first() == 0
            return if (hasBase) FrameSequence(selected.drop(1), 0) else FrameSequence(selected, -1)
        }
    }
}

@Stable
class FlipbookOptions {
    var display by mutableStateOf(FrameDisplay())
    val pin get() = display.pin
    var mode by mutableStateOf(AnimationPlaybackMode.LOOP)
    var fps by mutableIntStateOf(12)
        private set

    fun setSpeed(value: Int) {
        fps = value.coerceIn(1, 30)
    }
}

/** Only made for a settled document and retained while its modal preview is open. */
class Flipbook(val sequence: FrameSequence, val frames: List<ImageBitmap>) {
    init {
        require(frames.isNotEmpty() && frames.size == sequence.layers.size)
    }
}

@Stable
internal class PlaybackCursor(private val count: Int) {
    init {
        require(count > 0)
    }

    var position by mutableIntStateOf(0)
        private set
    var playing by mutableStateOf(count > 1)
        private set
    private var direction = 1

    fun pause() {
        playing = false
    }

    fun jump(next: Int) {
        pause()
        position = next.coerceIn(0, count - 1)
        direction = 1
    }

    fun toggle(mode: AnimationPlaybackMode) {
        if (playing) return pause()
        if (mode == AnimationPlaybackMode.ONCE && position == count - 1) jump(0)
        playing = count > 1
    }

    fun advance(mode: AnimationPlaybackMode) {
        if (!playing) return
        val next = AnimationPlaybackModel.stepPlaybackFrame(position, 0, count - 1, mode, direction)
        position = next.nextFrame
        direction = next.nextDirection
        playing = !next.shouldStop
    }
}
