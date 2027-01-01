// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.DynamicOptionConfig

/** The span is measured in impressions, canvas pixels or milliseconds depending on the sensor. */
data class StampMotionCurve(
    val channel: StampAxisChannel,
    val option: DynamicOptionConfig,
    val span: Int = defaultSpan(option.sensorId),
    val periodic: Boolean = false,
) {
    val sensorIndex get() = sensors.indexOfFirst { it.id == option.sensorId }
    val hasSpan get() = defaultSpan(option.sensorId) != 1
    internal val key get() = channel.wire * sensors.size + sensorIndex

    val valid get() = sensorIndex >= 0 && channel.validCurve(option) &&
        (if (hasSpan) span in 1..MAX_SPAN else span == 1 && !periodic)

    companion object {
        // Wire order matches StampMotionCurve::Sensor. The largest span is still exact in a Float.
        const val MAX_SPAN = 1 shl 24
        val sensors = listOf(
            BrushSensor.SPEED, BrushSensor.FADE, BrushSensor.DISTANCE, BrushSensor.TIME, BrushSensor.FUZZY_STROKE,
        )
        val limit get() = sensors.size * StampAxisChannel.entries.size

        fun defaultSpan(id: String) = when (id) {
            BrushSensor.FADE.id -> 1000
            BrushSensor.DISTANCE.id, BrushSensor.TIME.id -> 30
            else -> 1
        }
    }
}

internal fun StampPreset.validMotion(): Boolean {
    if (motion.isEmpty()) return true
    if (motion.size > StampMotionCurve.limit) return false
    var previous = -1
    val strength = rotationStrength()
    for (curve in motion) {
        if (!curve.valid || curve.key <= previous) return false
        if (curve.channel == StampAxisChannel.Rotation && curve.option.enabled &&
            curve.option.strength != strength
        ) return false
        previous = curve.key
    }
    return true
}

internal fun StampPreset.motionCurve(channel: StampAxisChannel, sensor: BrushSensor): StampMotionCurve =
    motion.firstOrNull { it.channel == channel && it.option.sensorId == sensor.id } ?: StampMotionCurve(
        channel, DynamicOptionConfig(channel.name, sensorId = sensor.id, strength = rotationStrength(channel)),
    )

/** KPP stores one strength per rotation option. Keep all enabled axes consistent when editing one. */
internal fun StampPreset.rotationStrength(channel: StampAxisChannel = StampAxisChannel.Rotation): Float {
    if (channel != StampAxisChannel.Rotation) return 1f
    return tilt[channel]?.takeIf { it.enabled }?.strength
        ?: motion.firstOrNull { it.channel == channel && it.option.enabled }?.option?.strength ?: 1f
}

internal fun StampPreset.syncRotation(channel: StampAxisChannel, option: DynamicOptionConfig): StampPreset {
    if (channel != StampAxisChannel.Rotation || !option.enabled) return this
    val angle = tilt[channel]
    val synced = if (angle?.enabled == true && angle.strength != option.strength) {
        tilt + (channel to angle.copy(strength = option.strength))
    } else tilt
    val adjusted = motion.map {
        if (it.channel == channel && it.option.enabled && it.option.strength != option.strength) {
            it.copy(option = it.option.copy(strength = option.strength))
        } else it
    }
    return copy(tilt = synced, motion = adjusted)
}

fun StampPreset.withMotionCurve(curve: StampMotionCurve): StampPreset {
    if (!curve.valid) return this
    val rest = motion.filterNot { it.key == curve.key }
    if (!curve.option.enabled) {
        val simple = DynamicOptionConfig(curve.channel.name, sensorId = curve.option.sensorId)
        if (curve == StampMotionCurve(curve.channel, simple)) return copy(motion = rest)
    }
    return copy(motion = (rest + curve).sortedBy { it.key }).syncRotation(curve.channel, curve.option)
}
