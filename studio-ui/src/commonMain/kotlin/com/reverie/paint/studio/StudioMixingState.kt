// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap

/** Output of one engine batch. The image is immutable and never written into by the worker. */
class MixingFrame(val image: ImageBitmap, val flags: Int, val picked: Int)

/** The worker owns [commands] until it calls [publish] on the UI thread. Null indicates a failed transfer. */
fun interface MixingDispatch {
    fun submit(commands: FloatArray, count: Int, publish: (MixingFrame?) -> Unit)
}

// Command IDs and six-float layout match MixingPalette.h and Android's processMixingPalette.
internal enum class MixingCommand(val id: Int) {
    Refresh(0), Paint(1), Blend(2), Move(3), Finish(4), Cancel(5), Clear(6), Undo(7), Redo(8), Pick(9),
}

/** One bounded input buffer and one worker buffer. No allocations per pointer sample. */
internal class MixingBatch {
    var count = 0
        private set
    val data = FloatArray(STRIDE * CAPACITY)

    fun reset() { count = 0 }

    fun append(command: MixingCommand, x: Float, y: Float, radius: Float, argb: Int, pigment: Boolean) {
        if (command == MixingCommand.Move && count >= CAPACITY - 8) {
            // Reserve the last slots for release, cancellation, and history actions.
            if (data[(count - 1) * STRIDE] != MixingCommand.Move.id.toFloat()) return
            count--
        }
        if (count == CAPACITY) {
            // A stalled engine and hundreds of discrete taps. Never leave a half-open stroke.
            reset()
            append(MixingCommand.Cancel, 0f, 0f, radius, 0, pigment)
        }
        val offset = count++ * STRIDE
        data[offset] = command.id.toFloat()
        data[offset + 1] = x
        data[offset + 2] = y
        data[offset + 3] = radius
        data[offset + 4] = (argb and 0xFFFFFF).toFloat()
        data[offset + 5] = if (pigment) 1f else 0f
    }

    private companion object {
        const val STRIDE = 6
        const val CAPACITY = 256
    }
}

@Stable
class StudioMixingState {
    companion object {
        const val WIDTH = 384
        const val HEIGHT = 256
    }

    var pigment by mutableStateOf(true)
    var radius by mutableFloatStateOf(24f)
    internal var tool by mutableStateOf(MixingCommand.Paint)
        private set
    internal var image by mutableStateOf<ImageBitmap?>(null)
        private set
    internal var flags by mutableIntStateOf(0)
        private set

    private var input = MixingBatch()
    private var worker = MixingBatch()
    private var busy = false
    private var pendingPick: ((Color) -> Unit)? = null
    private var ticket = 0L
    private var backend by mutableStateOf<MixingDispatch?>(null)

    var dispatch: MixingDispatch?
        get() = backend
        set(value) {
            if (backend === value) return
            invalidatePick()
            input.reset()
            if (busy) worker = MixingBatch() // A detached worker may still be reading the old array.
            busy = false
            image = null
            flags = 0
            backend = value
        }

    internal fun choose(next: MixingCommand) {
        invalidatePick()
        tool = next
    }

    internal fun invalidatePick() {
        ticket++
        pendingPick = null
    }

    internal fun send(
        command: MixingCommand,
        x: Float = 0f,
        y: Float = 0f,
        argb: Int = 0,
        onPicked: ((Color) -> Unit)? = null,
    ) {
        val target = backend ?: return
        if (!x.isFinite() || !y.isFinite()) return
        if (command != MixingCommand.Refresh) invalidatePick()
        if (command == MixingCommand.Pick) pendingPick = onPicked
        val size = if (radius.isFinite()) radius.coerceIn(3f, 56f) else 24f
        input.append(command, x, y, size, argb, pigment)
        if (!busy) flush(target)
    }

    private fun flush(target: MixingDispatch) {
        val submitted = input
        input = worker
        worker = submitted
        input.reset()
        busy = true
        val pick = pendingPick
        pendingPick = null
        val generation = ticket
        target.submit(submitted.data, submitted.count) { frame ->
            if (target !== backend || submitted !== worker) return@submit
            busy = false
            if (frame == null) {
                input.reset()
                invalidatePick()
                return@submit
            }
            image = frame.image
            flags = frame.flags
            if (pick != null && generation == ticket && frame.picked != 0) {
                pick(Color(frame.picked or 0xFF000000.toInt()))
                if (tool == MixingCommand.Pick) choose(MixingCommand.Paint)
            }
            if (input.count > 0) flush(target)
        }
    }
}
