// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.RevpMetadataTime
import java.util.zip.ZipFile
import org.json.JSONObject

/**
 * The library and Android loader can inspect rich documents without requiring a static raster import.
 * Preserve the original metadata object for platform fields such as 3D, text, panels and layer comps.
 */
class RevpManifest(val json: JSONObject) {
    val infiniteCanvas: Boolean get() = json.optBoolean("infiniteCanvas")
    val width: Int get() = json.optInt(if (infiniteCanvas) "canvasWidth" else "width", 1080)
    val height: Int get() = json.optInt(if (infiniteCanvas) "canvasHeight" else "height", 1920)
    val dpi: Int get() = json.optInt("dpi", 300)
    val strokeCount: Int get() = json.optInt("strokeCount", 0)
    val elapsedSeconds: Long get() = json.optLong("elapsedSeconds", 0L)
    val createdTime: Long get() = RevpMetadataTime.parseCreatedTimeMillis(json.opt("createdTime"))
    val colorMode: String get() = json.optString("colorMode", "RGB 8-bit")
    val layerCount: Int get() = json.optJSONArray("layers")?.length() ?: 1
    val masterFilePath: String get() = json.optString("masterFilePath", "")
    val isCollab: Boolean get() = json.optBoolean("isCollab", false)
    val collabRoomCode: String get() = json.optString("collabRoomCode", "")
    val isAnimation: Boolean
        get() {
            val layers = json.optJSONArray("layers") ?: return false
            return (0 until layers.length()).any { layers.optJSONObject(it)?.optBoolean("animated", false) == true }
        }

    fun selectedLayerIndex(default: Int = -1): Int =
        json.optInt("selectedLayerIndex", json.optInt("activeLayerIndex", json.optInt("currentLayerIndex", default)))

    companion object {
        const val ENTRY = "meta.json"

        /** Android's existing reader accepts legacy metadata and projects with no manifest, including KRA. */
        fun read(zip: ZipFile): RevpManifest? {
            val entry = zip.getEntry(ENTRY) ?: return null
            val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
            return RevpManifest(JSONObject(text))
        }
    }
}
