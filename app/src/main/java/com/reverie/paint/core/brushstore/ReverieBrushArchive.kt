// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core.brushstore

import com.reverie.paint.core.BrushStoreVm
import com.reverie.paint.model.BrushInputProfile
import com.reverie.paint.model.PortableStampRecord
import com.reverie.paint.model.ReverieBrushManifest
import org.json.JSONObject

/** A versioned ZIP with the same resource layout as a Krita bundle. Never export local identities. */
internal object ReverieBrushArchive {
    const val EXT = ReverieBrushManifest.EXT
    const val MIME = ReverieBrushManifest.MIME
    const val PATH = ReverieBrushManifest.PATH
    const val MAX_BYTES = ReverieBrushManifest.MAX_BYTES

    fun encode(
        ids: Map<String, String>,
        profiles: Map<String, BrushInputProfile>,
        stamps: Map<String, PortableStampRecord> = emptyMap(),
    ): ByteArray {
        val presets = JSONObject()
        for ((path, id) in ids) {
            val params = PresetReadback.withAppControls(
                PresetReadback.baseline(id), BrushStoreVm.exportOverrides(id).controls,
            )
            val entry = JSONObject().put("controls", PresetReadback.baselineJson(params))
            stamps[path]?.let { entry.put("stamp", it.toJson()) }
            profiles[id]?.let { entry.put("input", JSONObject(it.encode())) }
            presets.put(path, entry)
        }
        return try {
            ReverieBrushManifest.encode(presets)
        } catch (tooLarge: IllegalArgumentException) {
            if (stamps.isEmpty()) throw tooLarge
            for (path in stamps.keys) presets.optJSONObject(path)?.remove("stamp")
            ReverieBrushManifest.encode(presets)
        }
    }

    fun decode(bytes: ByteArray): JSONObject = ReverieBrushManifest.decode(bytes)

    fun baseline(entry: JSONObject): JSONObject = ReverieBrushManifest.baseline(entry)
}
