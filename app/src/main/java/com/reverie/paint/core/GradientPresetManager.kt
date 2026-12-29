/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import androidx.core.content.edit
import com.reverie.paint.R
import com.reverie.paint.model.FillGradientPreset
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientPreset
import org.json.JSONArray
import org.json.JSONObject

object GradientPresetManager {
    private const val PREFS_KEY_USER_PRESETS = "custom_gradient_presets_json"

    val BUILTIN_PRESETS = FillGradientPreset.entries.map { preset ->
        GradientPreset(
            id = preset.id,
            nameRes = when (preset) {
                FillGradientPreset.SUNSET_GOLD -> R.string.gradient_preset_sunset_gold
                FillGradientPreset.CYBER_NEON -> R.string.gradient_preset_cyber_neon
                FillGradientPreset.DEEP_SEA_BLUE -> R.string.gradient_preset_deep_sea_blue
                FillGradientPreset.VINTAGE -> R.string.gradient_preset_vintage
                FillGradientPreset.LAVA -> R.string.gradient_preset_lava
                FillGradientPreset.DREAMY_PURPLE -> R.string.gradient_preset_dreamy_purple
                FillGradientPreset.FOREST_GREEN -> R.string.gradient_preset_forest_green
                FillGradientPreset.BW_FILM -> R.string.gradient_preset_bw_film
            },
            stops = preset.stops,
            isBuiltIn = true,
        )
    }

    fun loadUserPresets(context: Context): List<GradientPreset> = loadUserPresetsInternal(context) ?: emptyList()

    /**
     * 严格版: 任一条目解析失败即返回 null (而不是"已解析的部分")。
     *
     * 准备整表回写的调用方必须用它: 用部分结果回写会把损坏条目之后的用户渐变直接删掉。
     */
    fun loadUserPresetsStrict(context: Context): List<GradientPreset>? = loadUserPresetsInternal(context)

    private fun loadUserPresetsInternal(context: Context): List<GradientPreset>? {
        val prefs = context.getSharedPreferences("paint_prefs", Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(PREFS_KEY_USER_PRESETS, null) ?: return emptyList()
        val result = mutableListOf<GradientPreset>()
        try {
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.getString("id")
                val name = obj.getString("name")
                val stopsArr = obj.getJSONArray("stops")
                val stops = mutableListOf<GradientColorStop>()
                for (j in 0 until stopsArr.length()) {
                    val sObj = stopsArr.getJSONObject(j)
                    stops.add(
                        GradientColorStop(
                            position = sObj.getDouble("pos").toFloat(),
                            colorArgb = sObj.getInt("color"),
                        ),
                    )
                }
                result.add(GradientPreset(id = id, nameStr = name, stops = stops, isBuiltIn = false))
            }
        } catch (_: Exception) {
            return null
        }
        return result
    }

    fun saveUserPresets(context: Context, presets: List<GradientPreset>) {
        val prefs = context.getSharedPreferences("paint_prefs", Context.MODE_PRIVATE)
        val arr = JSONArray()
        for (preset in presets) {
            val obj = JSONObject()
            obj.put("id", preset.id)
            obj.put("name", preset.nameStr ?: "Custom")
            val stopsArr = JSONArray()
            for (stop in preset.stops) {
                val sObj = JSONObject()
                sObj.put("pos", stop.position.toDouble())
                sObj.put("color", stop.colorArgb)
                stopsArr.put(sObj)
            }
            obj.put("stops", stopsArr)
            arr.put(obj)
        }
        prefs.edit { putString(PREFS_KEY_USER_PRESETS, arr.toString()) }
    }
}
