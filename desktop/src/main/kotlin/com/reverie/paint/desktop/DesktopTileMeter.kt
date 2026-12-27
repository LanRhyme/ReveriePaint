// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import kotlin.math.roundToInt

/** Count completed non-empty tile renders, independent of Compose redraws and the monitor refresh rate. */
internal class DesktopTileMeter(private var sampledAtNs: Long = System.nanoTime()) {
    data class Reading(val frames: Long, val framesPerSecond: Int, val lastRenderNs: Long)

    private var frames = 0L
    private var sampledFrames = 0L
    private var lastRenderNs = 0L

    // The worker only increments counters. Allocate the snapshot on the UI thread once per second.
    @Synchronized
    fun record(durationNs: Long) {
        frames++
        lastRenderNs = durationNs
    }

    @Synchronized
    fun sample(now: Long = System.nanoTime()): Reading {
        val elapsed = now - sampledAtNs
        if (elapsed <= 0L) return Reading(frames, 0, lastRenderNs)
        val rate = ((frames - sampledFrames) * 1_000_000_000.0 / elapsed).roundToInt()
        sampledAtNs = now
        sampledFrames = frames
        return Reading(frames, rate, lastRenderNs)
    }
}
