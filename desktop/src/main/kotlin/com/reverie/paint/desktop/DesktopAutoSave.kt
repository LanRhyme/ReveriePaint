// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.AutoSaveTrigger
import com.reverie.paint.model.autoSaveTrigger

/** Owned by the engine queue. Keep checkpoint activity separate from lifetime project statistics. */
internal class DesktopAutoSave(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private var baseline = nowMs()
    private var lastStroke: Long? = null
    private var lastFailure: Long? = null
    private var strokes = 0
    private var majorChange = false

    fun reset() {
        baseline = nowMs()
        lastStroke = null
        lastFailure = null
        strokes = 0
        majorChange = false
    }

    fun changed(stroke: Boolean) {
        if (stroke) {
            if (strokes < Int.MAX_VALUE) strokes++
            lastStroke = nowMs()
        } else {
            majorChange = true
        }
    }

    fun failed() {
        lastFailure = nowMs()
    }

    fun due(intervalMinutes: Int): AutoSaveTrigger? {
        val now = nowMs()
        // A full disk must not force a failed archive attempt on every tick.
        lastFailure?.let { if (now - it < 60_000L) return null }
        return autoSaveTrigger(
            now - baseline, lastStroke?.let { now - it } ?: Long.MAX_VALUE, intervalMinutes, strokes, majorChange,
        )
    }
}
