// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.PressureCurveMath
import com.reverie.paint.model.PressureSmoothingMath
import com.reverie.paint.model.SpeedPressureSource
import com.reverie.paint.model.StrokePressureInput

/** The optional desktop controls edit the same preferences as the canvas. */
class PressureTestSettings(
    val enabled: Boolean,
    val influence: Float,
    val smoothing: Float,
    val fingerOnly: Boolean = true,
    val source: SpeedPressureSource? = null,
    val onEnabled: (Boolean) -> Unit,
)

/** Keep recent test marks in a bounded ring. Android continues to test the unmodified pointer pressure. */
internal class PressureTestInk(desktop: Boolean, private val capacity: Int = 8192) {
    private val coordinates = FloatArray(capacity * 3)
    private val starts = BooleanArray(capacity)
    private var oldest = 0
    private var total by mutableLongStateOf(0L)
    private val preview = if (desktop) Preview(capacity) else null
    val size get() = minOf(total, capacity.toLong()).toInt()

    fun clear() {
        oldest = 0
        total = 0L
        preview?.processed = 0L
    }

    fun add(
        point: Offset, pressure: Float, start: Boolean, time: Long, isStylus: Boolean = false,
        source: SpeedPressureSource? = null,
    ) {
        if (!point.x.isFinite() || !point.y.isFinite()) return
        val slot = (total % capacity).toInt()
        starts[slot] = start
        coordinates[slot * 3] = point.x
        coordinates[slot * 3 + 1] = point.y
        coordinates[slot * 3 + 2] = pressure
        preview?.let {
            it.times[slot] = time
            // Replaying a curve edit must not reinterpret a pen’s earlier full-pressure contacts.
            it.eligible[slot] = (source ?: it.source).allowsSimulation(pressure.toDouble(), isStylus, true)
        }
        total++
        if (total > capacity) oldest = (slot + 1) % capacity
    }

    private fun slot(index: Int) = (oldest + index) % capacity
    fun startsStroke(index: Int) = index == 0 || starts[slot(index)]
    fun input(index: Int): Float = preview?.inputs?.get(slot(index)) ?: coordinates[slot(index) * 3 + 2]
    fun simulated(index: Int): Boolean {
        val cache = checkNotNull(preview)
        return cache.speed > 0f && (!cache.fingerOnly || cache.eligible[slot(index)])
    }
    fun output(index: Int): Float = checkNotNull(preview).outputs[slot(index)]
    fun position(index: Int): Offset {
        val at = slot(index) * 3
        return Offset(coordinates[at], coordinates[at + 1])
    }

    /** Process each new sample once. Replay stored events only when a setting changes. */
    fun project(points: List<Offset>, settings: PressureTestSettings, density: Float) {
        val cache = checkNotNull(preview)
        val speed = if (settings.enabled) settings.influence else 0f
        val scale = 1f / density
        val first = total - size
        if (cache.points != points || cache.smoothing != settings.smoothing ||
            cache.speed != speed || cache.scale != scale || cache.fingerOnly != settings.fingerOnly
        ) {
            cache.points = points
            cache.smoothing = settings.smoothing
            cache.speed = speed
            cache.fingerOnly = settings.fingerOnly
            cache.scale = scale
            cache.processed = first
        }
        for (sequence in maxOf(first, cache.processed) until total) {
            val i = (sequence % capacity).toInt()
            val start = sequence == first || starts[i]
            val x = coordinates[i * 3]
            val y = coordinates[i * 3 + 1]
            val p = coordinates[i * 3 + 2]
            val simulate = !cache.fingerOnly || cache.eligible[i]
            val raw = if (start) cache.input.begin(x, y, p, cache.times[i], scale, speed, simulate)
            else cache.input.sample(x, y, p, cache.times[i], simulate)
            cache.inputs[i] = raw.toFloat()
            val target = PressureCurveMath.map(points, raw.toFloat(), { it.x }, { it.y }).toDouble()
            cache.last = if (start) target else {
                PressureSmoothingMath.step(cache.last, target, settings.smoothing, cache.input.deltaMs)
            }
            cache.outputs[i] = cache.last.toFloat()
        }
        cache.processed = total
    }

    private class Preview(capacity: Int) {
        val source = SpeedPressureSource()
        val eligible = BooleanArray(capacity)
        var fingerOnly = true
        val times = LongArray(capacity)
        val inputs = FloatArray(capacity)
        val outputs = FloatArray(capacity)
        val input = StrokePressureInput()
        var last = 0.0
        var processed = 0L
        var points: List<Offset>? = null
        var smoothing = 0f
        var speed = 0f
        var scale = 1f
    }
}
