// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.roundToInt

/**
 * The host reads off-thread and delivers on the UI thread. Keep one decoded frame and one in-flight
 * request. Scrubbing replaces the pending destination instead of queuing all intermediate bitmaps.
 */
@Stable
internal class TimelapsePlayback(
    val count: Int,
    private val read: (index: Int, deliver: (ImageBitmap?) -> Unit) -> Unit,
) {
    var position by mutableIntStateOf(0)
        private set
    var playing by mutableStateOf(count > 1)
        private set
    var looping by mutableStateOf(false)
    var speed by mutableFloatStateOf(1f)
        private set
    var failed by mutableStateOf(false)
        private set
    var frame by mutableStateOf<ImageBitmap?>(null)
        private set
    var displayed by mutableIntStateOf(-1)
        private set
    val ready get() = frame != null
    val visible get() = frame.takeIf { displayed == position || playing }
    private var active = false
    private var busy = false
    private var sequence = 0L
    private var loading = false
    private var remainder = 0.0

    fun start(blocked: Boolean) {
        active = true
        block(blocked)
    }

    fun close() {
        active = false
        sequence++
        loading = false
        frame = null
        displayed = -1
        pause()
    }

    fun block(value: Boolean) {
        busy = value
        if (value) pause() else load()
    }

    fun pause() {
        playing = false
        remainder = 0.0
    }

    fun toggle() {
        if (playing) return pause()
        if (busy || failed || count <= 1) return
        if (position == count - 1) seek(0)
        playing = !failed
    }

    fun seek(index: Int) {
        if (busy || count <= 0) return
        pause()
        position = index.coerceIn(0, count - 1)
        failed = false
        load()
    }

    fun setMultiplier(value: Float) {
        if (value.isFinite()) speed = (value.coerceIn(.25f, 128f) * 4f).roundToInt() / 4f
    }

    /** Android replay uses 12 fps at 1×. Advance by elapsed time even above the display refresh rate. */
    fun tick(elapsedNanos: Long) {
        if (!playing || !ready || elapsedNanos <= 0L) return
        remainder += elapsedNanos.coerceAtMost(250_000_000L) * 12.0 * speed / 1_000_000_000.0
        val steps = remainder.toInt()
        if (steps == 0) return
        remainder -= steps
        val next = position.toLong() + steps
        if (looping) {
            position = (next % count).toInt()
        } else {
            position = next.coerceAtMost(count - 1L).toInt()
            if (position == count - 1) pause()
        }
        load()
    }

    private fun load() {
        if (!active || busy || loading || failed || count <= 0 || displayed == position) return
        loading = true
        val index = position
        val ticket = ++sequence
        fun deliver(image: ImageBitmap?) {
            if (!active || ticket != sequence || !loading) return
            loading = false
            // Keep playback moving under slow I/O. A paused seek must only present its exact target.
            if (image != null && image.width > 0 && image.height > 0) {
                if (index == position || playing) {
                    frame = image
                    displayed = index
                }
            } else if (index == position) {
                pause()
                failed = true
                displayed = -1
                frame = null
            }
            if (position != index) load()
        }
        try {
            read(index, ::deliver)
        } catch (_: Exception) {
            deliver(null)
        }
    }
}
