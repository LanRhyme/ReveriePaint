// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.studio.StudioGradient
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.StudioTool
import java.util.Properties
import kotlin.math.roundToInt

/** One immutable UI snapshot per preview or confirmation. No Compose state crosses the worker boundary. */
internal class GradientStroke(state: StudioState, tool: StudioTool) {
    val start = state.gradientDraft.start
    val end = state.gradientDraft.end
    val kind: Int
    val repeat: Int
    val positions: FloatArray
    val colors: IntArray

    fun sameRamp(other: GradientStroke?) = other != null && start == other.start && kind == other.kind &&
        repeat == other.repeat && positions.contentEquals(other.positions) && colors.contentEquals(other.colors)

    init {
        val config = state.gradient
        kind = when {
            tool == StudioTool.RadialGradient -> 1
            config.kind == 1 -> 0
            else -> config.kind
        }
        repeat = config.repeat
        val stops = config.effectiveStops(state)
        val opacity = config.opacity.coerceIn(.01f, 1f)
        positions = FloatArray(stops.size)
        colors = IntArray(stops.size)
        for (i in stops.indices) {
            val stop = stops[if (config.reverse) stops.lastIndex - i else i]
            positions[i] = if (config.reverse) 1f - stop.position else stop.position
            val alpha = ((stop.colorArgb ushr 24) * opacity).roundToInt()
            colors[i] = (alpha shl 24) or (stop.colorArgb and 0x00ffffff)
        }
    }
}

internal fun Properties.storeGradient(config: StudioGradient) {
    setProperty("grad_op", config.opacity.toString())
    setProperty("gradient_shape", config.kind.toString())
    setProperty("gradient_repeat", config.repeat.toString())
    setProperty("gradient_reversed", config.reverse.toString())
    setProperty("gradient_stops", config.stops.joinToString(",") { "${it.position}:${it.colorArgb}" })
}

internal fun Properties.restoreGradient(tool: StudioTool): StudioGradient {
    val saved = getProperty("gradient_shape")?.toIntOrNull()
    val kind = saved?.takeIf { it in 0..4 } ?: if (tool == StudioTool.RadialGradient) 1 else 0
    return StudioGradient(
        kind = kind,
        // Older desktops used the brush opacity for both tools.
        opacity = (getProperty("grad_op") ?: getProperty("opacity"))?.toFloatOrNull()
            ?.takeIf { it in .01f..1f } ?: 1f,
        repeat = getProperty("gradient_repeat")?.toIntOrNull()?.takeIf { it in 0..2 } ?: 0,
        reverse = getProperty("gradient_reversed")?.toBooleanStrictOrNull() ?: false,
        stops = restoreStops(getProperty("gradient_stops").orEmpty()),
    )
}

private fun restoreStops(text: String): List<GradientColorStop> {
    if (text.isEmpty() || text.length > 4096) return emptyList()
    val stops = text.split(',', limit = StudioGradient.MAX_STOPS + 1).map {
        val position = it.substringBefore(':').toFloatOrNull() ?: return emptyList()
        val argb = it.substringAfter(':', "").toIntOrNull() ?: return emptyList()
        GradientColorStop(position, argb)
    }
    return if (StudioGradient.validStops(stops)) stops else emptyList()
}
