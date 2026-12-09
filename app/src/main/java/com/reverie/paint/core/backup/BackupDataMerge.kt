/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.backup

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * 备份与云同步的结构化数据合并/编解码纯逻辑（无 Android 依赖，供 JVM 单测直接覆盖）。
 */
object BackupDataMerge {

    data class ReferenceMetadataEntry(
        val relativeProjectPath: String,
        val profileId: String,
        val prefs: Map<String, Any>,
    )

    data class ReferenceMergeResult(
        val projectBindings: Map<String, String>,
        val profilePrefs: Map<String, Map<String, Any>>,
    )

    /** 格式化字节数为人类可读大小（如 `12.4 MB`、`850 KB`）。 */
    fun formatByteSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    /**
     * 按色板 `id` 合并 `userPalettes` JSON 数组。
     * 非覆盖模式下本机同 `id` 优先，仅追加本机缺失色板。
     */
    fun mergePalettesJson(
        existingJson: String?,
        incomingJson: String,
        overwriteExisting: Boolean = false,
    ): String {
        val localArr = runCatching { JSONArray(existingJson ?: "[]") }.getOrDefault(JSONArray())
        val incArr = runCatching { JSONArray(incomingJson) }.getOrDefault(JSONArray())
        if (overwriteExisting) return incArr.toString()

        val out = JSONArray()
        val seenIds = HashSet<String>()
        for (i in 0 until localArr.length()) {
            val obj = localArr.optJSONObject(i) ?: continue
            val id = obj.optString("id")
            if (id.isNotEmpty()) seenIds.add(id)
            out.put(obj)
        }
        for (i in 0 until incArr.length()) {
            val obj = incArr.optJSONObject(i) ?: continue
            val id = obj.optString("id")
            if (id.isNotEmpty() && !seenIds.add(id)) continue
            out.put(obj)
        }
        return out.toString()
    }

    /** 按 `id` 合并 `reverie_custom_presets` 的 `presets_json` 数组。 */
    fun mergeCustomCanvasPresetsJson(
        existingJson: String?,
        incomingJson: String,
        overwriteExisting: Boolean = false,
    ): String = mergePalettesJson(existingJson, incomingJson, overwriteExisting)

    /**
     * 按 `id` 合并 `font_manager_prefs` 的 `custom_fonts_json` 数组，并将字体 `path` 重映射为当前设备的 `customFontsDir`。
     * 目标文件不存在的失效记录会自动过滤。
     */
    fun mergeCustomFontsJson(
        existingJson: String?,
        incomingJson: String,
        customFontsDir: File,
        overwriteExisting: Boolean = false,
    ): String {
        val out = JSONArray()
        val seenIds = HashSet<String>()

        fun appendFrom(raw: String?) {
            val arr = runCatching { JSONArray(raw ?: return) }.getOrNull() ?: return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val rawPath = obj.optString("path")
                if (id.isEmpty() || rawPath.isEmpty()) continue
                val fileName = File(rawPath).name
                if (fileName.isEmpty()) continue
                val resolvedFile = File(customFontsDir, fileName)
                if (!resolvedFile.isFile) continue
                if (!seenIds.add(id)) continue
                val copy = JSONObject(obj.toString())
                copy.put("path", resolvedFile.absolutePath)
                out.put(copy)
            }
        }

        if (overwriteExisting) {
            appendFrom(incomingJson)
        } else {
            appendFrom(existingJson)
            appendFrom(incomingJson)
        }
        return out.toString()
    }

    /**
     * 编码参考图元数据（`reference_projects` 路径映射 + `reference_<id>` 配置）。
     * 仅导出可解析为 `projectsDir` 相对路径的工程关联，避免跨设备路径失效。
     */
    fun encodeReferenceMetadata(
        indexMap: Map<String, *>,
        refPrefsProvider: (id: String) -> Map<String, *>,
        projectsDir: File,
    ): String? {
        val projectsBase = runCatching { projectsDir.canonicalPath }.getOrElse { projectsDir.absolutePath }
        val entries = JSONArray()
        val seenIds = HashSet<String>()

        for ((absPath, rawId) in indexMap) {
            val id = (rawId as? String)?.takeIf { it.isNotBlank() } ?: continue
            val fileCanonical = runCatching { File(absPath).canonicalPath }.getOrElse { absPath }
            val rel = if (fileCanonical.startsWith(projectsBase + File.separator)) {
                fileCanonical.removePrefix(projectsBase + File.separator).replace('\\', '/')
            } else {
                continue
            }
            if (!seenIds.add("$rel::$id")) continue
            val prefsObj = JSONObject()
            for ((k, v) in refPrefsProvider(id)) {
                val item = JSONObject()
                when (v) {
                    is Boolean -> { item.put("t", "bool"); item.put("v", v) }
                    is Int -> { item.put("t", "int"); item.put("v", v) }
                    is Long -> { item.put("t", "long"); item.put("v", v) }
                    is Float -> { item.put("t", "float"); item.put("v", v.toDouble()) }
                    is Double -> { item.put("t", "float"); item.put("v", v) }
                    is String -> { item.put("t", "str"); item.put("v", v) }
                    else -> continue
                }
                prefsObj.put(k, item)
            }
            entries.put(
                JSONObject()
                    .put("rel", rel)
                    .put("id", id)
                    .put("prefs", prefsObj),
            )
        }
        if (entries.length() == 0) return null
        return JSONObject().put("version", 1).put("entries", entries).toString()
    }

    /** 合并恢复参考图元数据，将相对工程路径映射为当前设备的 `projectsDir` 绝对路径。 */
    fun mergeReferenceMetadata(
        existingIndexMap: Map<String, *>,
        incomingJson: String,
        projectsDir: File,
        overwriteExisting: Boolean = false,
    ): ReferenceMergeResult {
        val bindings = LinkedHashMap<String, String>()
        val profilePrefs = LinkedHashMap<String, Map<String, Any>>()

        val root = runCatching { JSONObject(incomingJson) }.getOrNull() ?: return ReferenceMergeResult(bindings, profilePrefs)
        val entries = root.optJSONArray("entries") ?: return ReferenceMergeResult(bindings, profilePrefs)
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i) ?: continue
            val rel = entry.optString("rel").replace('\\', '/')
            val id = entry.optString("id")
            if (rel.isEmpty() || id.isEmpty()) continue
            val targetProject = File(projectsDir, rel)
            val absKey = targetProject.absolutePath
            if (!overwriteExisting && existingIndexMap.containsKey(absKey)) {
                continue
            }
            bindings[absKey] = id

            val prefsObj = entry.optJSONObject("prefs") ?: continue
            val map = LinkedHashMap<String, Any>()
            for (k in prefsObj.keys()) {
                val item = prefsObj.optJSONObject(k) ?: continue
                when (item.optString("t")) {
                    "bool" -> map[k] = item.getBoolean("v")
                    "int" -> map[k] = item.getInt("v")
                    "long" -> map[k] = item.getLong("v")
                    "float" -> map[k] = item.getDouble("v").toFloat()
                    "str" -> map[k] = item.getString("v")
                }
            }
            if (map.isNotEmpty()) {
                profilePrefs[id] = map
            }
        }
        return ReferenceMergeResult(bindings, profilePrefs)
    }

    /**
     * 合并 `creation_stats.json`：按每日日期与笔刷名字取最大值，避免跨设备/恢复把历史统计冲零。
     */
    fun mergeCreationStatsJson(
        existingJson: String?,
        incomingJson: String,
        overwriteExisting: Boolean = false,
    ): String {
        val inc = runCatching { JSONObject(incomingJson) }.getOrNull() ?: return existingJson ?: "{}"
        if (overwriteExisting || existingJson.isNullOrBlank()) return inc.toString()
        val cur = runCatching { JSONObject(existingJson) }.getOrNull() ?: return inc.toString()

        val mergedDaily = JSONObject()
        val curDaily = cur.optJSONObject("daily") ?: JSONObject()
        val incDaily = inc.optJSONObject("daily") ?: JSONObject()
        val allDates = LinkedHashSet<String>().apply {
            curDaily.keys().forEach { add(it) }
            incDaily.keys().forEach { add(it) }
        }
        for (date in allDates) {
            val a = curDaily.optJSONObject(date)
            val b = incDaily.optJSONObject(date)
            val strokes = maxOf(a?.optInt("strokes", 0) ?: 0, b?.optInt("strokes", 0) ?: 0)
            val duration = maxOf(a?.optLong("durationSeconds", 0L) ?: 0L, b?.optLong("durationSeconds", 0L) ?: 0L)
            val canvases = maxOf(a?.optInt("canvasesCreated", 0) ?: 0, b?.optInt("canvasesCreated", 0) ?: 0)
            mergedDaily.put(
                date,
                JSONObject()
                    .put("strokes", strokes)
                    .put("durationSeconds", duration)
                    .put("canvasesCreated", canvases),
            )
        }

        val mergedBrushUsage = JSONObject()
        val curUsage = cur.optJSONObject("brushUsage") ?: JSONObject()
        val incUsage = inc.optJSONObject("brushUsage") ?: JSONObject()
        val allBrushes = LinkedHashSet<String>().apply {
            curUsage.keys().forEach { add(it) }
            incUsage.keys().forEach { add(it) }
        }
        for (brush in allBrushes) {
            mergedBrushUsage.put(brush, maxOf(curUsage.optInt(brush, 0), incUsage.optInt(brush, 0)))
        }

        val backfilled = cur.optBoolean("backfilled", false) || inc.optBoolean("backfilled", false)
        return JSONObject()
            .put("backfilled", backfilled)
            .put("daily", mergedDaily)
            .put("brushUsage", mergedBrushUsage)
            .toString()
    }
}
