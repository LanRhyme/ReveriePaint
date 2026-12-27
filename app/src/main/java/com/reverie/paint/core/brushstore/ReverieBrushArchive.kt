// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core.brushstore

import com.reverie.paint.core.BrushStoreVm
import com.reverie.paint.model.BrushInputProfile
import org.json.JSONObject
import com.reverie.paint.model.ReverieBrushManifest

/** A versioned ZIP with the same resource layout as a Krita bundle. Never export local identities. */
internal object ReverieBrushArchive {
    const val EXT = ReverieBrushManifest.EXT
    const val MIME = ReverieBrushManifest.MIME
    const val PATH = ReverieBrushManifest.PATH
    const val MAX_BYTES = ReverieBrushManifest.MAX_BYTES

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
        return ReverieBrushManifest.encode(presets)
    }

    fun decode(bytes: ByteArray): JSONObject = ReverieBrushManifest.decode(bytes)

    fun baseline(entry: JSONObject): JSONObject = ReverieBrushManifest.baseline(entry)
}
