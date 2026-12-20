/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.core.BrushParams
import com.reverie.paint.core.BrushPresetInfo
import org.json.JSONObject

/** Per-preset attribution. Bundle credits belong to meta.xml and must never overwrite these fields. */
data class BrushMetadata(
    val author: String,
    val version: String,
    val description: String,
    val isAuthorLocked: Boolean,
) {
    internal fun controls(): Map<String, Any> = mapOf(
        ControlId.AUTHOR.key to author,
        ControlId.VERSION.key to version,
        ControlId.DESCRIPTION.key to description,
        ControlId.AUTHOR_LOCKED.key to isAuthorLocked,
    )

    companion object {
        const val AUTHOR_LIMIT = 100
        const val VERSION_LIMIT = 32
        const val DESCRIPTION_LIMIT = 800
        internal const val PATH = "META-INF/reverie-brushes.json"
        internal const val MAX_BYTES = 4 * 1024 * 1024

        internal fun forPreset(preset: BrushPresetInfo): BrushMetadata {
            val controls = BrushOverrideStore.get(preset.id).controls.filterKeys { it in PresetReadback.METADATA_KEYS }
            val params = PresetReadback.withAppControls(BrushParams(), controls)
            return BrushMetadata(
                if (preset.isBuiltIn) "Krita" else params.author,
                params.version,
                params.description,
                preset.isBuiltIn || params.isAuthorLocked,
            )
        }

        // Use archive paths so duplicate display names, renames on import and mixed .myb/.kpp work.
        internal fun encode(entries: Map<String, BrushMetadata>): ByteArray {
            val presets = JSONObject()
            for ((path, info) in entries) presets.put(path, JSONObject(info.controls()))
            val bytes = JSONObject().put("schema", 1).put("presets", presets).toString().toByteArray()
            require(bytes.size <= MAX_BYTES)
            return bytes
        }

        internal fun decode(bytes: ByteArray): Map<String, BrushMetadata> {
            if (bytes.size > MAX_BYTES) return emptyMap()
            val root = runCatching { JSONObject(bytes.toString(Charsets.UTF_8)) }.getOrNull() ?: return emptyMap()
            if (root.optInt("schema") != 1) return emptyMap()
            val presets = root.optJSONObject("presets") ?: return emptyMap()
            return buildMap {
                for (name in presets.keys()) {
                    val obj = presets.optJSONObject(name) ?: continue
                    val author = obj.opt(ControlId.AUTHOR.key) as? String ?: continue
                    val version = obj.opt(ControlId.VERSION.key) as? String ?: continue
                    val description = obj.opt(ControlId.DESCRIPTION.key) as? String ?: continue
                    if (author.length > AUTHOR_LIMIT || version.length > VERSION_LIMIT ||
                        description.length > DESCRIPTION_LIMIT
                    ) continue
                    put(name, BrushMetadata(author, version, description, obj.optBoolean(ControlId.AUTHOR_LOCKED.key)))
                }
            }
        }
    }
}
