// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.studio.home.HomeArtwork
import com.reverie.paint.studio.resources.*

/** Recording is opt-in. The host persists changes before publishing them back to this state. */
data class TimelapseSettings(
    val enabled: Boolean = false,
    val intervalMillis: Long = 200L,
    val maxFrames: Int = 3000,
    val resolution: Int = 1080,
    val quality: Int = 85,
) {
    fun normalized() = copy(
        intervalMillis = intervalMillis.coerceIn(100L, 5000L),
        maxFrames = maxFrames.coerceIn(100, 20_000),
        resolution = resolution.coerceIn(480, 3840),
        quality = quality.coerceIn(50, 100),
    )
}

data class TimelapseStats(val count: Int = 0, val bytes: Long = 0)

@Stable
class StudioTimelapseState {
    var settings by mutableStateOf(TimelapseSettings())
    var stats by mutableStateOf(TimelapseStats())
    var onSettings by mutableStateOf<((TimelapseSettings) -> Unit)?>(null)
    var onOpen by mutableStateOf<((HomeArtwork?) -> Unit)?>(null)

    /** An optional, cached gallery lookup. Never scan the filesystem on the UI thread. */
    var hasReplay by mutableStateOf<((HomeArtwork) -> Boolean)?>(null)

    internal fun replay(item: HomeArtwork, folder: Boolean): (() -> Unit)? {
        val open = onOpen ?: return null
        if (folder || hasReplay?.invoke(item) == false) return null
        return { open(item) }
    }
}

fun StudioState.timelapseRecordingFailed() {
    actions.show(Res.string.lapse_record_failed, Res.drawable.ic_alert_triangle)
}

enum class TimelapseFormat { MP4, GIF, ZIP }

internal val TimelapseFormat.rates get() = when (this) {
    TimelapseFormat.GIF -> 8..24
    TimelapseFormat.MP4 -> 12..60
    TimelapseFormat.ZIP -> 12..12
}

/** Source indices are zero-based and inclusive. A ZIP always contains one PNG per selected frame. */
data class TimelapseExportOptions(
    val format: TimelapseFormat = TimelapseFormat.MP4,
    val durationSec: Int = 0,
    val fps: Int = 12,
    val scale: Float = 1f,
    val start: Int = 0,
    val end: Int,
    val holdEndFrames: Boolean = format != TimelapseFormat.ZIP,
    val showWatermark: Boolean = false,
) {
    fun valid(count: Int): Boolean {
        if (start !in 0 until count || end !in start until count || scale !in .1f..1f) return false
        if (format == TimelapseFormat.ZIP) return durationSec == 0 && !holdEndFrames
        return fps in format.rates && durationSec in durations
    }

    val outputFrames: Int get() {
        val selected = end - start + 1
        if (format == TimelapseFormat.ZIP) return selected
        val frames = if (durationSec == 0) selected else durationSec * fps
        return frames + if (holdEndFrames) fps else 0
    }

    companion object {
        internal val durations = listOf(0, 15, 30, 60)
    }
}
