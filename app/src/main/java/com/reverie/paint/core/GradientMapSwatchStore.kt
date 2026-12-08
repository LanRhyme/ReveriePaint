/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import androidx.core.content.edit
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientPreset
import org.json.JSONArray
import org.json.JSONObject

/**
 * 渐变映射的色卡库。与填充渐变工具的 [GradientPresetManager] 相互独立 (各自的
 * SharedPreferences key), 两边保存的渐变互不可见。
 */
object GradientMapSwatchStore {
    private const val PREFS_KEY = "gradient_map_swatches_json"

    fun load(context: Context): List<GradientPreset> {
        val prefs = context.getSharedPreferences("paint_prefs", Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(PREFS_KEY, null) ?: return emptyList()
        val result = mutableListOf<GradientPreset>()
        try {
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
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
                if (stops.size >= 2) {
                    result.add(
                        GradientPreset(
                            id = obj.getString("id"),
                            nameStr = obj.getString("name"),
                            stops = stops,
                            isBuiltIn = false,
                        ),
                    )
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun save(context: Context, swatches: List<GradientPreset>) {
        val prefs = context.getSharedPreferences("paint_prefs", Context.MODE_PRIVATE)
        val arr = JSONArray()
        for (swatch in swatches) {
            val obj = JSONObject()
            obj.put("id", swatch.id)
            obj.put("name", swatch.nameStr ?: "")
            val stopsArr = JSONArray()
            for (stop in swatch.stops) {
                val sObj = JSONObject()
                sObj.put("pos", stop.position.toDouble())
                sObj.put("color", stop.colorArgb)
                stopsArr.put(sObj)
            }
            obj.put("stops", stopsArr)
            arr.put(obj)
        }
        prefs.edit { putString(PREFS_KEY, arr.toString()) }
    }
}
