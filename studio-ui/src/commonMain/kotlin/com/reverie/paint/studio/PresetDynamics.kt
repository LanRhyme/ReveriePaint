// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig

internal val presetSensors = listOf(
    BrushSensor.PRESSURE, BrushSensor.DRAWING_ANGLE, BrushSensor.FADE, BrushSensor.DISTANCE,
    BrushSensor.FUZZY, BrushSensor.FUZZY_STROKE,
)

/**
 * Only send actual overrides to Krita. Rewriting all options would discard nested sensor lists
 * and other settings that the editor does not model. Cache the wire format outside stroke input.
 */
@ConsistentCopyVisibility
data class PresetDynamics private constructor(
    val options: Map<String, DynamicOptionConfig>,
    val masking: Boolean?,
    private val original: Map<String, DynamicOptionConfig>,
    private val originalMask: Boolean?,
) {
    constructor() : this(emptyMap(), null, emptyMap(), null)

    private val edits = options.filter { (key, config) -> original[key] != config }
    private val maskEdit = masking.takeIf { it != originalMask }

    val encoded: String = if (edits.isEmpty() && maskEdit == null) "" else buildString {
        append("mask=").append(when (maskEdit) { true -> 1; false -> 0; null -> -1 })
        edits.values.forEach { config ->
            append('\n').append(config.optionKey).append('|').append(if (config.enabled) 1 else 0)
            append('|').append(config.sensorId).append('|').append(config.strength).append('|')
            config.points.forEach { append(it.x).append(',').append(it.y).append(';') }
        }
    }

    fun withOption(config: DynamicOptionConfig): PresetDynamics {
        if (config.optionKey !in options || !config.isSupported()) return this
        return copy(options = options + (config.optionKey to config))
    }

    fun withMask(enabled: Boolean) = if (masking == null) this else copy(masking = enabled)

    fun reset() = copy(options = original, masking = originalMask)

    companion object {
        /** Read the saved edits before the engine has loaded the matching preset. */
        fun restore(encoded: String?): PresetDynamics {
            if (encoded.isNullOrEmpty() || encoded.length > 32768) return PresetDynamics()
            val lines = encoded.lineSequence().iterator()
            val mask = when (lines.next()) {
                "mask=1" -> true
                "mask=0" -> false
                "mask=-1" -> null
                else -> return PresetDynamics()
            }
            val options = buildMap {
                for (line in lines) {
                    val option = parseOption(line) ?: continue
                    put(option.optionKey, option)
                }
            }
            return PresetDynamics(options, mask, emptyMap(), null)
        }

        /** A replaced preset may support fewer options, even when its filename has not changed. */
        fun load(native: String?, saved: PresetDynamics? = null): PresetDynamics {
            val defaults = restore(native)
            val options = defaults.options.mapValues { (key, value) -> saved?.edits?.get(key) ?: value }
            val mask = defaults.masking?.let { saved?.maskEdit ?: it }
            return PresetDynamics(options, mask, defaults.options, defaults.masking)
        }
    }
}

private fun DynamicOptionConfig.isSupported(): Boolean =
    (optionKey in dynamicsKeys || optionKey in colorDynamicsKeys) &&
        presetSensors.any { it.id == sensorId } &&
        strength in 0f..1f && points.size in 2..64 &&
        (1 until points.size).all { points[it - 1].x < points[it].x }

private fun String.normalized() = toFloatOrNull()?.takeIf { it in 0f..1f }

private fun parseOption(line: String): DynamicOptionConfig? {
    val fields = line.split('|', limit = 6)
    if (fields.size != 5) return null
    val enabled = when (fields[1]) {
        "0" -> false
        "1" -> true
        else -> return null
    }
    val strength = fields[3].normalized() ?: return null
    val points = fields[4].removeSuffix(";").split(';', limit = 65)
    if (points.size !in 2..64) return null
    val curve = points.map { point ->
        val comma = point.indexOf(',')
        if (comma <= 0) return null
        val x = point.substring(0, comma).normalized() ?: return null
        val y = point.substring(comma + 1).normalized() ?: return null
        CurvePoint(x, y)
    }
    return DynamicOptionConfig(fields[0], enabled, fields[2], curve, strength).takeIf { it.isSupported() }
}
