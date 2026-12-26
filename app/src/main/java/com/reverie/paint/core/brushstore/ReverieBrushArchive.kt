// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core.brushstore

import com.reverie.paint.core.BrushStoreVm
import com.reverie.paint.model.BrushInputProfile
import org.json.JSONObject

/** A versioned ZIP with the same resource layout as a Krita bundle. Never export local identities. */
internal object ReverieBrushArchive {
    const val EXT = "revquill"
    const val MIME = "application/x-reveriepaint-brush"
    const val PATH = "META-INF/reverie-brush.json"
    const val MAX_BYTES = 4 * 1024 * 1024
    private const val VERSION = 1

    fun encode(ids: Map<String, String>, profiles: Map<String, BrushInputProfile>): ByteArray {
        val presets = JSONObject()
        for ((path, id) in ids) {
            val params = PresetReadback.withAppControls(
                PresetReadback.baseline(id), BrushStoreVm.exportOverrides(id).controls,
            )
            val entry = JSONObject().put("controls", PresetReadback.baselineJson(params))
            profiles[id]?.let { entry.put("input", JSONObject(it.encode())) }
            presets.put(path, entry)
        }
        val root = JSONObject().put("version", VERSION).put("presets", presets)
        return root.toString().toByteArray().also { require(it.size <= MAX_BYTES) }
    }

    fun decode(bytes: ByteArray): JSONObject {
        require(bytes.size <= MAX_BYTES)
        val root = JSONObject(bytes.toString(Charsets.UTF_8))
        require(root.opt("version") == VERSION)
        return root.getJSONObject("presets")
    }

    /** Allow only app-specific scalar settings, with the same limits as Brush Studio. */
    fun baseline(entry: JSONObject): JSONObject {
        val controls = entry.getJSONObject("controls")
        fun number(key: String, default: Double, min: Double, max: Double) =
            controls.optDouble(key, default).takeIf { it.isFinite() }?.coerceIn(min, max) ?: default
        return JSONObject().apply {
            put("streamline", number("streamline", 0.0, 0.0, 1.0))
            put("taper", number("taper", 0.0, 0.0, 1.0))
            put("minSizeLimit", number("minSizeLimit", 1.0, 1.0, 50.0))
            put("maxSizeLimit", number("maxSizeLimit", 500.0, 50.0, 1000.0))
            put("pressureEnabled", controls.optBoolean("pressureEnabled", true))
            put("pressureCurve", controls.optInt("pressureCurve", 0).coerceIn(0, 3))
        }
    }
}
