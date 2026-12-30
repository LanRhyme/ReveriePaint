// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.studio.resources.*

/** A dialog owns its clock, including for a read-only project opened from the gallery. */
interface TimelinePreviewAudio {
    val missingSource: Boolean
    val deviceUnavailable: Boolean

    fun play(startIndex: Int, direction: Int, fps: Int, mode: AnimationPlaybackMode)
    fun stop()

    /** Zero while preparing. Null delegates timing to the display, including after device failure. */
    fun elapsedNanos(): Long?
}

/** Count elapsed frame boundaries once. The device clock may update less often than the display. */
internal class PlaybackTime(private val fps: Int) {
    private var lastAudio = 0L
    private var remainder = 0L

    fun advance(elapsedNanos: Long, audioNanos: Long?): Int {
        val time = if (audioNanos == null) {
            // Ignore long display suspends. An active sound device supplies its own monotonic time.
            elapsedNanos.coerceIn(0L, 250_000_000L)
        } else {
            val next = maxOf(audioNanos, lastAudio)
            val delta = next - lastAudio
            lastAudio = next
            delta
        }
        // Use only elapsed intervals, never an absolute timestamp times the frame rate.
        remainder += time.coerceAtMost(60_000_000_000L) * fps
        val count = (remainder / 1_000_000_000L).toInt()
        remainder %= 1_000_000_000L
        return count
    }
}

fun StudioState.timelineAudioChanged(added: Boolean) {
    val message = if (added) Res.string.anim_audio_imported else Res.string.anim_audio_removed
    actions.show(message, Res.drawable.ic_layers)
}
