// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.json.JSONArray
import org.json.JSONObject

/** Missing banks inherit live global values. An explicitly cleared bank keeps its nine empty slots. */
data class BrushInputProfile(
    val smoothing: BrushSmoothing? = null,
    val useLocalSlots: Boolean = false,
    val banks: Map<PresetSlider, List<Double?>> = emptyMap(),
) {
    val sliderSlots = BrushSliderSlots(useLocalSlots, banks)

    fun slots(slider: PresetSlider, global: List<Double?>) = sliderSlots.slots(slider, global)

    fun edit(slider: PresetSlider, global: List<Double?>, index: Int, value: Double?): BrushInputProfile {
        val updated = sliderSlots.edit(slider, global, index, value)
        return if (updated == sliderSlots) this else copy(banks = updated.banks)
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
