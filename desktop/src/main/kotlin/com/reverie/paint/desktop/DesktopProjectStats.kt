// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.model.PaintingActivityClock

/** Accessed only by the engine queue. Statistics describe work performed, including work later undone. */
internal class DesktopProjectStats(private val creation: DesktopCreationStats? = null) {
    // Mixing affects future strokes and file metadata, independently of the pixel undo history.
    data class Version(val revision: Long, val pigmentMixing: Boolean)

    private val clock = PaintingActivityClock()
    private var created = 0L
    private var seconds = 0L
    private var strokes = 0
    private var lastRevision = 0L
    var pigmentMixing: Boolean? = null
    var dpi = 300
        private set

    fun version(revision: Long) = Version(revision, pigmentMixing == true)

    fun load(input: RasterMetadata, revision: Long, now: Long = System.currentTimeMillis()) {
        clock.reset()
        pigmentMixing = input.pigmentMixing
        dpi = input.dpi ?: 300
        created = input.createdTime ?: now
        strokes = input.strokeCount ?: 0
        seconds = input.elapsedSeconds ?: 0L
        lastRevision = revision
    }

    fun changed(revision: Long, stroke: Boolean, now: Long = System.currentTimeMillis()) {
        if (lastRevision == revision) return
        lastRevision = revision
        if (stroke) {
            if (strokes < Int.MAX_VALUE) strokes++
            creation?.recordSession(now, strokes = 1)
        }
        clock.activity(now)
    }

    fun tick(now: Long = System.currentTimeMillis()) {
        val delta = clock.tick(now)
        seconds += minOf(delta, Long.MAX_VALUE - seconds)
        if (delta > 0) creation?.recordSession(now, seconds = delta)
    }

    fun snapshot() = RasterMetadata(dpi, created, strokes, seconds, pigmentMixing = pigmentMixing)
}
