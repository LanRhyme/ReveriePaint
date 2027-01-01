// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.exp

/** Discrete actions never repeat, continuous adjustments run faster than history edits. */
enum class ShortcutRepeat(val intervalMs: Long) { NONE(0L), FAST(50L), SLOW(200L) }

const val TEMPORARY_TOOL_HOLD_MS = 280L

data class ShortcutBehavior(
    val autoRepeat: Boolean = true,
    val holdTemporary: Boolean = true,
    val threshold: Int = TEMPORARY_TOOL_HOLD_MS.toInt(),
) {
    companion object {
        val holdRange = 120..600
    }
}

/** Short taps select a tool permanently unless it was used for a stroke while the key was held. */
fun releaseTemporaryTool(heldMs: Long, threshold: Int, used: Boolean, force: Boolean): Boolean =
    force || used || heldMs >= threshold

/** Keep one physical press alive until both the key and any in-progress stroke have ended. */
class TemporaryToolPress(private val started: Long, private val nativeStart: Long?) {
    var used = false
    private var duration: Long? = null
    val released get() = duration != null

    fun release(time: Long, nativeTime: Long?) {
        if (released) return
        // A stalled UI can dispatch down and up together. Never subtract timestamps from different clocks.
        duration = if (nativeStart != null && nativeStart > 0 && nativeTime != null && nativeTime >= nativeStart) {
            nativeTime - nativeStart
        } else {
            (time - started).coerceAtLeast(0L)
        }
    }

    fun shouldRestore(threshold: Int, force: Boolean = false) =
        releaseTemporaryTool(duration ?: 0L, threshold, used, force)
}

/** Use total horizontal travel since contact so reversing a drag also works past either size limit. */
fun shortcutBrushSize(initial: Double, deltaPx: Float, density: Float): Double =
    initial * exp((deltaPx / (120f * density)).toDouble())
