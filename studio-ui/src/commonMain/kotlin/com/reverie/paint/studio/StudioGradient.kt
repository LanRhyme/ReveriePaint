// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.EditableGradient
import com.reverie.paint.model.GradientColorStop
import top.reverienook.revo.ui.RevoGradientStop
import kotlin.math.nextDown

/** Shape, opacity and dynamic endpoints stay live until the user accepts the gradient. */
@Composable
internal fun ObserveGradientStyle(state: StudioState) {
    if (!state.gradientDraft.active) return
    val gradient = state.gradient
    LaunchedEffect(state, gradient, gradient.effectiveStops(state)) { state.onGradientStyleChanged() }
}

/** An empty list follows the studio colors. Opacity and direction are applied separately when painting. */
data class StudioGradient(
    val kind: Int = 0,
    val repeat: Int = 0,
    val reverse: Boolean = false,
    val stops: List<GradientColorStop> = emptyList(),
    val opacity: Float = 1f,
    // Like Android these are session options, not part of the exported gradient stops.
    val blendMode: LayerMode = LayerMode.Normal,
    val dither: Boolean = true,
) {
    companion object {
        val blendModes = listOf(
            LayerMode.Normal, LayerMode.Multiply, LayerMode.Screen, LayerMode.Overlay,
            LayerMode.SoftLight, LayerMode.HardLight, LayerMode.Dodge, LayerMode.Burn,
        )

        const val MAX_STOPS = EditableGradient.MAX_STOPS
        internal const val MIN_GAP = EditableGradient.MIN_GAP

        fun validStops(stops: List<GradientColorStop>) = EditableGradient.validStops(stops)
    }

    fun effectiveStops(state: StudioState): List<GradientColorStop> {
        if (validStops(stops)) return stops
        val foreground = state.color.toArgb()
        val end = if (state.fadeToTransparent) foreground and 0x00ffffff else state.secondaryColor.toArgb()
        return listOf(GradientColorStop(0f, foreground), GradientColorStop(1f, end))
    }
}

/**
 * RevoGradientEditor requires fixed endpoints. Extend the edge colors for display only,
 * and strip those extra handles from edits so an imported ramp keeps its original extent.
 */
internal class GradientTrack(val stops: List<GradientColorStop>) {
    private val leading = if (stops.first().position > 0f) 1 else 0
    private val trailing = if (stops.last().position < 1f) 1 else 0
    val capacity = StudioGradient.MAX_STOPS + leading + trailing
    val handles = buildList {
        if (leading == 1) add(RevoGradientStop(0f, Color(stops.first().colorArgb)))
        for (stop in stops) add(RevoGradientStop(stop.position, Color(stop.colorArgb)))
        if (trailing == 1) add(RevoGradientStop(1f, Color(stops.last().colorArgb)))
    }

    fun handle(index: Int) = index + leading
    fun index(handle: Int) = (handle - leading).coerceAtLeast(0)

    fun distributed() = stops.mapIndexed { i, stop -> stop.copy(position = i.toFloat() / stops.lastIndex) }

    private fun before(position: Float): Float {
        val end = position - StudioGradient.MIN_GAP
        return if (end + StudioGradient.MIN_GAP > position) end.nextDown() else end
    }

    fun mirrored(): List<GradientColorStop> {
        // Subtraction can round tightly spaced imports closer than MIN_GAP. Maintain spacing on both edges.
        val result = mutableListOf<GradientColorStop>()
        var min = 0f
        for (stop in stops.asReversed()) {
            val position = maxOf(min, 1f - stop.position)
            result.add(stop.copy(position = position))
            min = position + StudioGradient.MIN_GAP
        }
        var max = 1f
        for (i in result.indices.reversed()) {
            if (result[i].position <= max) break
            result[i] = result[i].copy(position = max)
            max = before(max)
        }
        return result
    }

    fun edits(handles: List<RevoGradientStop>): List<GradientColorStop>? {
        if (handles.size - leading - trailing !in 2..StudioGradient.MAX_STOPS) return null
        return handles.subList(leading, handles.size - trailing)
            .map { GradientColorStop(it.position, it.color.toArgb()) }
            .takeIf { StudioGradient.validStops(it) }
    }

    /** The position slider also edits the first and last real stops, including closely spaced imports. */
    fun move(index: Int, position: Float): List<GradientColorStop> {
        if (index !in stops.indices || !position.isFinite()) return stops
        val gap = StudioGradient.MIN_GAP
        val min = stops.getOrNull(index - 1)?.let { it.position + gap } ?: 0f
        val max = stops.getOrNull(index + 1)?.let { before(it.position) } ?: 1f
        val next = position.coerceIn(min, max.coerceAtLeast(stops[index].position))
        return stops.toMutableList().also { it[index] = it[index].copy(position = next) }
    }

    /** Try the selected segment first, then the largest gap, including empty space before or after the ramp. */
    fun insertion(selected: Int): Pair<Int, Float>? {
        if (stops.size >= StudioGradient.MAX_STOPS) return null
        var widest = 0f
        var fallback: Pair<Int, Float>? = null
        for (i in 0..stops.size) {
            val left = stops.getOrNull(i - 1)?.position ?: 0f
            val right = stops.getOrNull(i)?.position ?: 1f
            val mid = (left + right) / 2f
            if (left + StudioGradient.MIN_GAP > mid || mid + StudioGradient.MIN_GAP > right) continue
            if (i == selected + 1) return i to mid
            if (right - left > widest) {
                widest = right - left
                fallback = i to mid
            }
        }
        return fallback
    }
}
