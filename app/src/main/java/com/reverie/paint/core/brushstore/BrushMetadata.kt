/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.core.AbrPresetConverter
import com.reverie.paint.core.BrushParams
import com.reverie.paint.core.BrushPresetInfo
import org.json.JSONObject
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.BrushCredits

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
        const val AUTHOR_LIMIT = BrushCredits.AUTHOR_LIMIT
        const val VERSION_LIMIT = BrushCredits.VERSION_LIMIT
        const val DESCRIPTION_LIMIT = BrushCredits.DESCRIPTION_LIMIT
        internal const val PATH = BrushBundleArchive.CREDITS_PATH
        internal const val MAX_BYTES = 4 * 1024 * 1024

        /** Existing ABR snapshots include provenance even though appBaseline excludes all metadata. */
        internal fun sourceDefaults(source: JSONObject?): BrushMetadata? {
            if (source?.optString("provenance") != BrushImportPipeline.PROVENANCE_ABR) return null
            val pack = source.optString("pack").substringBeforeLast(".").trim().ifBlank { "ABR" }
            return AbrPresetConverter.metadata(pack)
        }

        internal fun forPreset(preset: BrushPresetInfo): BrushMetadata {
            val controls = BrushOverrideStore.get(preset.id).controls.filterKeys { it in PresetReadback.METADATA_KEYS }
            val defaults = if (!preset.isBuiltIn && !controls.keys.containsAll(PresetReadback.METADATA_KEYS)) {
                sourceDefaults(PresetSnapshotStore.source(preset.id))?.controls().orEmpty()
            } else emptyMap()
            val params = PresetReadback.withAppControls(BrushParams(), defaults + controls)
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
