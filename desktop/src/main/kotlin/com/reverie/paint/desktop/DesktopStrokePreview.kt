// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.RenderScheduleMode

/** One per stroke. Only the engine worker reads or updates the preview schedule. */
internal class DesktopStrokePreview(mode: RenderScheduleMode) {
    private val intervalNs = mode.minRenderIntervalMs * 1_000_000L
    private var dirty = false
    private var hasFrame = false
    private var lastFrameNs = 0L

    // Keep skipped changes until a later tick, including when the pointer has stopped moving.
    fun take(changed: Boolean, busy: Boolean, now: Long = System.nanoTime()): Boolean {
        if (changed) dirty = true
        if (!dirty || busy) return false
        if (hasFrame && now - lastFrameNs < intervalNs) return false
        dirty = false
        return true
    }

    // An empty tile update must not delay the first visible frame.
    fun rendered(now: Long = System.nanoTime()) {
        hasFrame = true
        lastFrameNs = now
    }
}
