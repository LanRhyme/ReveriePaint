// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.DynamicOptionConfig

/** These options can combine pressure, pen axes and motion. The tilt bits follow the wet settings flag. */
enum class StampAxisChannel(val wire: Int) {
    Size(0), Opacity(1), Flow(2), Ratio(3), Rotation(4);

    val tiltBit get() = 1 shl (wire + 9)
    val tiltSensors get() = if (this == Rotation) angular else scalar

    companion object {
        private val scalar = listOf(
            BrushSensor.TILT_ELEVATION, BrushSensor.TILT_X, BrushSensor.TILT_Y, BrushSensor.ROTATION,
        )
        private val angular = listOf(BrushSensor.TILT_DIRECTION, BrushSensor.ROTATION)

        /** Channels retaining the same KPP option name when pressure and tilt are combined. */
        fun of(channel: StampChannel) = entries.firstOrNull { it.name == channel.name }
    }
}

internal fun StampPreset.usesAxis(channel: StampAxisChannel) = curveBrush == null ||
    channel != StampAxisChannel.Rotation && channel != StampAxisChannel.Ratio

internal fun StampAxisChannel.validCurve(option: DynamicOptionConfig) = with(option) {
    optionKey == name && strength in 0f..1f && (this@validCurve == StampAxisChannel.Rotation || strength == 1f) &&
        points.size in 2..StampChannel.MAX_POINTS && (1 until points.size).all { points[it - 1].x < points[it].x }
}

private fun StampAxisChannel.supports(option: DynamicOptionConfig) =
    validCurve(option) && tiltSensors.any { it.id == option.sensorId }

internal fun StampPreset.validTiltCurves() = tilt.all { (channel, option) -> channel.supports(option) }

internal fun StampPreset.tiltOption(channel: StampAxisChannel): DynamicOptionConfig =
    tilt[channel] ?: DynamicOptionConfig(
        channel.name, sensorId = channel.tiltSensors.first().id, strength = rotationStrength(channel),
    )

fun StampPreset.withTiltCurve(channel: StampAxisChannel, option: DynamicOptionConfig): StampPreset {
    if (!channel.supports(option)) return this
    val simple = copy(tilt = tilt - channel)
    if (simple.tiltOption(channel) == option) return simple
    return copy(tilt = tilt + (channel to option)).syncRotation(channel, option)
}
