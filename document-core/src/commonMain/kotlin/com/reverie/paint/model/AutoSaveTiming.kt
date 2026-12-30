// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

enum class AutoSaveTrigger { Periodic, Idle }

/** Call only for a dirty, idle document. Durations must come from the same monotonic clock. */
fun autoSaveTrigger(
    elapsedMs: Long,
    sinceStrokeEndMs: Long,
    intervalMinutes: Int,
    strokes: Int,
    majorChange: Boolean,
): AutoSaveTrigger? = when {
    intervalMinutes <= 0 -> null
    elapsedMs >= intervalMinutes * 60_000L && sinceStrokeEndMs >= 8_000L -> AutoSaveTrigger.Periodic
    elapsedMs >= 60_000L && sinceStrokeEndMs >= 15_000L && (majorChange || strokes >= 60) -> AutoSaveTrigger.Idle
    else -> null
}
