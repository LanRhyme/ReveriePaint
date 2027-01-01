// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig

/** Names match Krita option keys. The bit positions are shared only with the desktop stroke bridge. */
enum class StampChannel(val bit: Int) {
    Size(1), Opacity(2), Flow(4), Ratio(8), Scatter(16);

    companion object {
        const val MAX_POINTS = 64
    }
}

internal fun StampPreset.pressureMinimum(channel: StampChannel) = when (channel) {
    StampChannel.Size -> sizeMinimum
    StampChannel.Opacity -> opacityMinimum
    StampChannel.Flow -> flowMinimum
    StampChannel.Ratio -> variation.roundnessMinimum
    StampChannel.Scatter -> if (variation.scatterPressure) 0f else 1f
}

private fun StampPreset.withFloor(channel: StampChannel, value: Float) = when (channel) {
    StampChannel.Size -> copy(sizeMinimum = value)
    StampChannel.Opacity -> copy(opacityMinimum = value)
    StampChannel.Flow -> copy(flowMinimum = value)
    StampChannel.Ratio -> copy(variation = variation.copy(roundnessMinimum = value))
    StampChannel.Scatter -> copy(variation = variation.copy(scatterPressure = value < 1f))
}

private fun DynamicOptionConfig.supported(channel: StampChannel) =
    optionKey == channel.name && sensorId == BrushSensor.PRESSURE.id && strength == 1f &&
        points.size in 2..StampChannel.MAX_POINTS && (1 until points.size).all { points[it - 1].x < points[it].x }

private fun DynamicOptionConfig.floor(channel: StampChannel) = when {
    !enabled -> 1f
    channel == StampChannel.Scatter -> 0f
    else -> points.first().y
}

internal fun StampPreset.validPressureCurves() = curves.all { (channel, option) ->
    option.supported(channel) && option.floor(channel) == pressureMinimum(channel)
}

/** Legacy stamps use straight ramps. A disabled option starts with a useful linear curve when enabled. */
internal fun StampPreset.pressureOption(channel: StampChannel): DynamicOptionConfig {
    curves[channel]?.let { return it }
    val floor = pressureMinimum(channel)
    val enabled = floor < 1f
    return DynamicOptionConfig(
        channel.name, enabled,
        points = listOf(CurvePoint(0f, if (enabled) floor else 0f), CurvePoint(1f, 1f)),
    )
}

/** Use the old representation whenever it reproduces the whole option, including its disabled state. */
fun StampPreset.withPressureCurve(channel: StampChannel, option: DynamicOptionConfig): StampPreset {
    if (!option.supported(channel)) return this
    val edited = withFloor(channel, option.floor(channel))
    val simple = edited.copy(curves = curves - channel)
    if (simple.pressureOption(channel) == option) return simple
    return edited.copy(curves = curves + (channel to option))
}

/** Keep the middle and right handles when adjusting the light-pressure slider. */
internal fun StampPreset.withPressureMinimum(channel: StampChannel, value: Float): StampPreset {
    if (channel == StampChannel.Scatter || value !in 0f..1f) return this
    val option = curves[channel] ?: return withFloor(channel, value)
    val points = if (value == 1f) option.points else {
        option.points.toMutableList().apply { this[0] = first().copy(y = value) }
    }
    return withPressureCurve(channel, option.copy(enabled = value < 1f, points = points))
}

internal fun StampPreset.sizeResponse(pressure: Float): Float {
    if (!input.pressureEnabled) return 1f
    val curve = curves[StampChannel.Size]
    if (curve != null && curve.enabled) return curve.evaluate(pressure)
    return sizeMinimum + (1f - sizeMinimum) * pressure
}
