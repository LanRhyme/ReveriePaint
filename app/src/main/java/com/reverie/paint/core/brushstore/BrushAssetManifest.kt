/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import org.json.JSONObject

/**
 * 构建期生成的出厂笔刷资产逐文件 MD5 清单（brush_factory_manifest.json）。
 * 用于 APK 升级时对比新旧清单，仅增量解压与登记新增或发生变更的笔尖/纹理资源。
 */
data class BrushAssetManifest(
    val hash: String,
    val brushes: Map<String, String>,
    val patterns: Map<String, String>,
    val paintoppresets: Map<String, String>,
) {
    data class SectionDiff(
        val addedOrChanged: List<String>,
        val removed: List<String>,
    ) {
        val isEmpty: Boolean get() = addedOrChanged.isEmpty() && removed.isEmpty()
    }

    companion object {
        const val ASSET_FILE_NAME = "brush_factory_manifest.json"
        const val INSTALLED_FILE_NAME = "installed_brush_manifest.json"
        private const val SCHEMA_VERSION = 1

        fun parse(jsonText: String): BrushAssetManifest? = try {
            val root = JSONObject(jsonText)
            BrushAssetManifest(
                hash = root.optString("hash", ""),
                brushes = readSection(root.optJSONObject("brushes")),
                patterns = readSection(root.optJSONObject("patterns")),
                paintoppresets = readSection(root.optJSONObject("paintoppresets")),
            )
        } catch (_: Throwable) {
            null
        }

        fun toJson(manifest: BrushAssetManifest): String {
            val root = JSONObject()
                .put("version", SCHEMA_VERSION)
                .put("hash", manifest.hash)
                .put("brushes", writeSection(manifest.brushes))
                .put("patterns", writeSection(manifest.patterns))
                .put("paintoppresets", writeSection(manifest.paintoppresets))
            return root.toString(1)
        }

        fun diffSection(old: Map<String, String>?, new: Map<String, String>): SectionDiff {
            if (old.isNullOrEmpty()) {
                return SectionDiff(
                    addedOrChanged = new.keys.sorted(),
                    removed = emptyList(),
                )
            }
            val addedOrChanged = ArrayList<String>()
            for ((name, md5) in new) {
                val prev = old[name]
                if (prev == null || !prev.equals(md5, ignoreCase = true)) {
                    addedOrChanged.add(name)
                }
            }
            val removed = ArrayList<String>()
            for (name in old.keys) {
                if (name !in new) {
                    removed.add(name)
                }
            }
            addedOrChanged.sort()
            removed.sort()
            return SectionDiff(addedOrChanged, removed)
        }

        private fun readSection(obj: JSONObject?): Map<String, String> {
            if (obj == null) return emptyMap()
            val out = LinkedHashMap<String, String>(obj.length())
            for (k in obj.keys()) {
                out[k] = obj.optString(k, "").lowercase()
            }
            return out
        }

        private fun writeSection(map: Map<String, String>): JSONObject {
            val obj = JSONObject()
            for (k in map.keys.sorted()) {
                obj.put(k, map.getValue(k))
            }
            return obj
        }
    }
}
