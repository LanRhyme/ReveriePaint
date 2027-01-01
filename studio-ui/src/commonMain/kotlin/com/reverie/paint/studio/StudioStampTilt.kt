// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.DynamicOptionConfig

/** Tilt may act alongside pressure on the same option. Bits follow the wet settings flag in StampCurves. */
enum class StampTiltChannel(val bit: Int) {
    Size(512), Opacity(1024), Flow(2048), Ratio(4096), Rotation(8192);

    val sensors get() = if (this == Rotation) angular else scalar

    companion object {
        private val scalar = listOf(BrushSensor.TILT_ELEVATION, BrushSensor.TILT_X, BrushSensor.TILT_Y)
        private val angular = listOf(BrushSensor.TILT_DIRECTION)

        /** Channels retaining the same KPP option name when pressure and tilt are combined. */
        fun of(channel: StampChannel) = entries.firstOrNull { it.name == channel.name }
    }
}

private fun StampTiltChannel.supports(option: DynamicOptionConfig) = with(option) {
    optionKey == name && sensors.any { it.id == sensorId } &&
        strength in 0f..1f && (this@supports == StampTiltChannel.Rotation || strength == 1f) &&
        points.size in 2..StampChannel.MAX_POINTS && (1 until points.size).all { points[it - 1].x < points[it].x }
}

internal fun StampPreset.validTiltCurves() = tilt.all { (channel, option) -> channel.supports(option) }

internal fun StampPreset.tiltOption(channel: StampTiltChannel): DynamicOptionConfig =
    tilt[channel] ?: DynamicOptionConfig(channel.name, sensorId = channel.sensors.first().id)

fun StampPreset.withTiltCurve(channel: StampTiltChannel, option: DynamicOptionConfig): StampPreset {
    if (!channel.supports(option)) return this
    val simple = copy(tilt = tilt - channel)
    if (simple.tiltOption(channel) == option) return simple
    return copy(tilt = tilt + (channel to option))
}
