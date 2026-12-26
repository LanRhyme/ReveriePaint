// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** A complete filter snapshot. Only the legacy global path merges Basic strength with Streamline. */
internal data class BrushSmoothing(
    val mode: Int = BASIC,
    val strength: Double = 0.0,
    val options: StrokeFilterOptions = StrokeFilterOptions(),
    val minDistance: Double = 30.0,
    val maxDistance: Double = 30.0,
    val linked: Boolean = true,
    val pressure: Boolean = true,
    val scalable: Boolean = true,
    val tail: Double = 0.5,
) {
    val enabled get() = mode != OFF && (mode != BASIC || strength > 0.0)

    val shouldFinish get() = enabled && (mode != STABILIZER || options.finishCurve)

    fun resolve(custom: BrushSmoothing?, streamline: Double): BrushSmoothing {
        if (custom != null) return custom
        if (mode != BASIC || !streamline.isFinite() || streamline <= strength) return this
        return copy(strength = streamline.coerceAtMost(1.0))
    }

    fun encode(): JSONObject = JSONObject().apply {
        put("mode", mode)
        put("strength", strength)
        put("min_distance", minDistance)
        put("max_distance", maxDistance)
        put("linked", linked)
        put("pressure", pressure)
        put("scalable", scalable)
        put("tail", tail)
        options.writeTo(this)
    }

    companion object {
        const val OFF = 0
        const val BASIC = 1
        const val WEIGHTED = 2
        const val DYNAMIC = 3
        const val STABILIZER = 4
        const val PIXEL = 5
        const val MIN_DISTANCE = 1.0
        const val MAX_DISTANCE = 300.0

        fun decode(o: JSONObject): BrushSmoothing? {
            val mode = o.optInt("mode", -1)
            if (mode !in OFF..PIXEL) return null
            fun number(key: String, default: Double) = o.optDouble(key, default).takeIf { it.isFinite() } ?: default
            val min = number("min_distance", 30.0).coerceIn(MIN_DISTANCE, MAX_DISTANCE)
            val linked = o.optBoolean("linked", true)
            return BrushSmoothing(
                mode, number("strength", 0.0).coerceIn(0.0, 1.0), StrokeFilterOptions.readFrom(o),
                min, if (linked) min else number("max_distance", min).coerceIn(MIN_DISTANCE, MAX_DISTANCE),
                linked, o.optBoolean("pressure", true), o.optBoolean("scalable", true),
                number("tail", 0.5).coerceIn(0.0, 1.0),
            )
        }
    }
}

internal enum class PresetSlider(val key: String) { SIZE("size"), OPACITY("opacity"), FLOW("flow") }

/** Missing banks inherit live global values. An explicitly cleared bank keeps its nine empty slots. */
internal data class BrushInputProfile(
    val smoothing: BrushSmoothing? = null,
    val useLocalSlots: Boolean = false,
    val banks: Map<PresetSlider, List<Double?>> = emptyMap(),
) {
    fun slots(slider: PresetSlider, global: List<Double?>): List<Double?> =
        if (useLocalSlots) banks[slider] ?: global else global

    fun edit(slider: PresetSlider, global: List<Double?>, index: Int, value: Double?): BrushInputProfile {
        if (!useLocalSlots) return this
        val next = editPresetSlots(slider, slots(slider, global), index, value) ?: return this
        return copy(banks = banks + (slider to next))
    }

    fun encode(): String = JSONObject().apply {
        smoothing?.let { put("smoothing", it.encode()) }
        put("use_local_slots", useLocalSlots)
        for ((slider, values) in banks) {
            val array = JSONArray()
            values.forEach { array.put(it ?: JSONObject.NULL) }
            put(slider.key, array)
        }
    }.toString()

    companion object {
        fun decode(raw: String): BrushInputProfile = runCatching {
            val obj = JSONObject(raw)
            val banks = buildMap {
                for (slider in PresetSlider.entries) {
                    val a = obj.optJSONArray(slider.key) ?: continue
                    if (a.length() != 9) continue
                    put(slider, List(9) { i ->
                        a.optDouble(i, Double.NaN).takeIf {
                            it.isFinite() && it >= 0 && (slider == PresetSlider.SIZE || it <= 1)
                        }
                    })
                }
            }
            BrushInputProfile(
                obj.optJSONObject("smoothing")?.let { BrushSmoothing.decode(it) },
                obj.optBoolean("use_local_slots", false), banks,
            )
        }.getOrElse { BrushInputProfile() }
    }
}

internal fun editPresetSlots(
    slider: PresetSlider,
    slots: List<Double?>,
    index: Int,
    value: Double?,
): List<Double?>? {
    if (slots.size != 9 || index !in -1..8 || (index == -1 && value == null)) return null
    if (value != null && (!value.isFinite() || value < 0 || (slider != PresetSlider.SIZE && value > 1))) return null
    val next = slots.toMutableList()
    val slot = if (index == -1) next.indexOfFirst { it == null }.coerceAtLeast(0) else index
    next[slot] = value?.let { (it * 100.0).roundToInt() / 100.0 }
    return next
}
