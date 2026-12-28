// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import com.reverie.paint.model.backup.SettingsBackup
import org.json.JSONArray
import org.json.JSONObject

/** Android's gradient_map_swatches_json format, also embedded in settings backups. */
object GradientMapSwatchCodec {
    fun encode(swatches: List<GradientMapSwatch>): String {
        val array = JSONArray()
        val ids = mutableSetOf<String>()
        for (swatch in swatches) {
            if (!swatch.valid() || !ids.add(swatch.id)) continue
            val stops = JSONArray()
            for (stop in swatch.stops) {
                stops.put(JSONObject().put("pos", stop.position.toDouble()).put("color", stop.colorArgb))
            }
            array.put(JSONObject().put("id", swatch.id).put("name", swatch.name).put("stops", stops))
        }
        return array.toString()
    }

    fun decode(json: String): List<GradientMapSwatch> {
        val array = try {
            SettingsBackup.array(json)
        } catch (_: Exception) {
            return emptyList()
        }
        val ids = mutableSetOf<String>()
        return buildList {
            for (i in 0 until array.length()) {
                val swatch = array.optJSONObject(i)?.swatch() ?: continue
                if (swatch.valid() && ids.add(swatch.id)) add(swatch)
            }
        }
    }

    private fun JSONObject.swatch(): GradientMapSwatch? {
        val id = opt("id") as? String ?: return null
        val name = opt("name") as? String ?: return null
        val values = optJSONArray("stops") ?: return null
        val stops = ArrayList<GradientColorStop>(values.length())
        for (i in 0 until values.length()) {
            val stop = values.optJSONObject(i) ?: return null
            val position = (stop.opt("pos") as? Number)?.toDouble() ?: return null
            val color = (stop.opt("color") as? Number)?.toDouble() ?: return null
            if (position !in 0.0..1.0 || color != color.toInt().toDouble()) return null
            stops += GradientColorStop(position.toFloat(), color.toInt())
        }
        return GradientMapSwatch(id, name, stops)
    }

    // Older Android GGR imports may be denser than the current editor allows.
    private fun GradientMapSwatch.valid(): Boolean =
        id.isNotBlank() && stops.size >= 2 && stops.indices.all { i ->
            val position = stops[i].position
            position in 0f..1f && (i == 0 || position > stops[i - 1].position)
        }
}
