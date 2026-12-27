// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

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
        smoothing?.let { put("smoothing", it.toProfileJson()) }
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
                obj.optJSONObject("smoothing")?.let { BrushSmoothing.fromProfileJson(it) },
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
