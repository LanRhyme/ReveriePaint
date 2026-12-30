// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.*
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.studio.resources.*

val Command.isFrameNavigation get() = this == Command.FirstFrame || this == Command.LastFrame ||
    this == Command.PreviousFrame || this == Command.NextFrame

internal val AnimationPlaybackMode.title get() = when (this) {
    AnimationPlaybackMode.LOOP -> Res.string.flipbook_loop
    AnimationPlaybackMode.PING_PONG -> Res.string.flipbook_pingpong
    AnimationPlaybackMode.ONCE -> Res.string.flipbook_once
}

fun StudioState.cyclePlaybackMode() {
    val project = animation.timeline != null
    val mode = (if (project) animation.mode else flipbook.mode).nextMode()
    if (project) animation.mode = mode else flipbook.mode = mode
    actions.show(mode.title, Res.drawable.ic_clock)
}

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
class FlipbookOptions internal constructor(internal val maxFps: Int, initialFps: Int) {
    constructor() : this(30, 12)

    var display by mutableStateOf(FrameDisplay())
    val pin get() = display.pin
    var mode by mutableStateOf(AnimationPlaybackMode.LOOP)
    var fps by mutableIntStateOf(initialFps.coerceIn(1, maxFps))
        private set

    fun setSpeed(value: Int) {
        fps = value.coerceIn(1, maxFps)
    }
}

/** Only made for a settled document and retained while its modal preview is open. */
class Flipbook(val sequence: FrameSequence, val frames: List<ImageBitmap>) {
    init {
        require(frames.isNotEmpty() && frames.size == sequence.layers.size)
    }
}

private val RasterTimeline.exposures get() = last.toLong() - first + 1

/** Each entry is an unframed proxy. A single held drawing may be seen through many camera poses. */
class TimelinePreview(
    val timeline: RasterTimeline,
    val frames: List<ImageBitmap>,
    val sourceWidth: Int = frames.firstOrNull()?.width ?: 0,
    val sourceHeight: Int = frames.firstOrNull()?.height ?: 0,
    val cameraEnabled: Boolean = true,
) {
    init {
        require(sourceWidth > 0 && sourceHeight > 0)
        require(frames.size.toLong() == timeline.exposures)
        require(frames.all { it.width > 0 && it.height > 0 })
    }
}

/** Scoped to one dialog. Never bind an imported timeline to the open drawing's flipbook settings. */
internal class TimelinePlayback(val timeline: RasterTimeline) {
    private val times = timeline.playbackTimes()
    val options = FlipbookOptions(240, timeline.fps)
    val cursor = PlaybackCursor(times.size).apply {
        // A repeated pose opens on its first occurrence, clamped to the custom playback range.
        jump(times.indexOf(timeline.current.coerceIn(timeline.first, timeline.last)))
    }
    val time get() = times[cursor.position]
    val frameIndex get() = time - timeline.first
    val repeated = times.size.toLong() > timeline.exposures
}

/** Keep preview shortcuts local. Seeking a snapshot must never change the active paint layer. */
internal class PlaybackKeys(
    private val state: StudioState,
    private val cursor: PlaybackCursor,
    private val options: FlipbookOptions = state.flipbook,
) {
    private val keyboard = StudioKeyboard(state)

    fun handle(event: KeyEvent): Boolean {
        if (event.type == KeyEventType.KeyUp) keyboard.release(event.key)
        val command = event.studioChord()?.let(state.shortcuts::owner) as? Command ?: return false
        if (!command.isFrameNavigation && command != Command.PlayPause && command != Command.CyclePlayback) {
            return false
        }
        if (event.type == KeyEventType.KeyDown && keyboard.accept(event.key, command)) {
            when (command) {
                Command.PlayPause -> cursor.toggle(options.mode)
                Command.CyclePlayback -> options.mode = options.mode.nextMode()
                Command.FirstFrame -> cursor.jump(0)
                Command.LastFrame -> cursor.jump(cursor.count - 1)
                Command.PreviousFrame -> cursor.jump(cursor.position - 1)
                Command.NextFrame -> cursor.jump(cursor.position + 1)
                else -> return false
            }
        }
        return true
    }
}

@Stable
internal class PlaybackCursor(val count: Int) {
    init {
        require(count > 0)
    }

    var position by mutableIntStateOf(0)
        private set
    var playing by mutableStateOf(count > 1)
        private set
    var direction = 1
        private set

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
