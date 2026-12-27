/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model.backup

import com.reverie.paint.model.BackupPreferenceKeys
import org.json.JSONArray
import org.json.JSONObject

/** Android and desktop share the version 1 .revpbak manifest and typed preference entries. */
object BackupArchiveCodec {
    const val MANIFEST_ENTRY = "manifest.json"
    const val PREFERENCES_ENTRY = "data/preferences.json"
    const val PALETTES_ENTRY = "data/palettes.json"
    const val SHORTCUTS_ENTRY = "data/shortcuts_stylus.json"
    const val CREATE_PREFS_ENTRY = "data/settings/create_prefs.json"

    // A restored snapshot must not redirect this device's saved credentials or deletion history.
    val EXCLUDED_PREF_KEYS = setOf(
        "sync_password_enc",
        "sync_last_backup",
        "sync_server_url",
        "sync_username",
        "sync_remote_folder",
        "sync_legacy_manifest_owner",
        "sync_trust_self_signed",
    )

    /** 编码常规偏好快照（供本地备份与 WebDAV 同步共用）。 */
    fun encodePreferencesSnapshot(
        prefsMap: Map<String, *>,
        excludeDeviceCalibration: Boolean = false,
    ): String {
        val prefObj = JSONObject()
        for (k in prefsMap.keys.sorted()) {
            if (k in EXCLUDED_PREF_KEYS) continue
            if (k == "userPalettes" || k == "recentColors") continue
            if (BackupPreferenceKeys.isShortcutOrStylus(k)) continue
            if (excludeDeviceCalibration && BackupPreferenceKeys.isDeviceLocalCalibration(k)) continue
            putTypedJsonValue(prefObj, k, prefsMap[k])
        }
        return prefObj.toString()
    }

    /** 编码色板快照。 */
    fun encodePalettesSnapshot(prefsMap: Map<String, *>): String = JSONObject()
        .put("userPalettes", (prefsMap["userPalettes"] as? String) ?: "[]")
        .put("recentColors", (prefsMap["recentColors"] as? String) ?: "")
        .toString()

    /** 编码快捷键与手写笔配置快照（WebDAV 跨设备同步时可剔除硬件物理校准键）。 */
    fun encodeShortcutsSnapshot(
        prefsMap: Map<String, *>,
        excludeDeviceCalibration: Boolean = false,
    ): String {
        val scObj = JSONObject()
        scObj.put("shortcut_bindings", (prefsMap["shortcut_bindings"] as? String) ?: "{}")
        for (k in prefsMap.keys.sorted()) {
            if (!BackupPreferenceKeys.isStylus(k)) continue
            if (excludeDeviceCalibration && BackupPreferenceKeys.isDeviceLocalCalibration(k)) continue
            putTypedJsonValue(scObj, k, prefsMap[k])
        }
        return scObj.toString()
    }

    /** 编码画布创建预设快照。 */
    fun encodeCreatePrefsSnapshot(
        ignoreLargeCanvasWarning: Boolean?,
        customCanvasPresetsJson: String?,
    ): String? {
        if (ignoreLargeCanvasWarning == null && customCanvasPresetsJson.isNullOrBlank()) return null
        val createObj = JSONObject()
        ignoreLargeCanvasWarning?.let { createObj.put("ignore_large_canvas_warning", it) }
        customCanvasPresetsJson?.takeIf { it.isNotBlank() }?.let { createObj.put("presets_json", it) }
        return createObj.toString()
    }

    private fun putTypedJsonValue(target: JSONObject, key: String, v: Any?) {
        val item = JSONObject()
        when (v) {
            is Boolean -> { item.put("t", "bool"); item.put("v", v) }
            is Int -> { item.put("t", "int"); item.put("v", v) }
            is Long -> { item.put("t", "long"); item.put("v", v) }
            is Float -> { item.put("t", "float"); item.put("v", v.toDouble()) }
            is Double -> { item.put("t", "float"); item.put("v", v) }
            is String -> { item.put("t", "str"); item.put("v", v) }
            else -> return
        }
        target.put(key, item)
    }

    fun encodeManifest(m: BackupManifest): String {
        val root = JSONObject()
        root.put("version", m.version)
        root.put("createdAt", m.createdAt)
        root.put("appVersion", m.appVersion)

        val cats = JSONArray()
        m.categories.forEach { cats.put(it) }
        root.put("categories", cats)

        val projs = JSONArray()
        for (p in m.projects) {
            val po = JSONObject()
            po.put("path", p.relativePath)
            po.put("size", p.size)
            po.put("sha256", p.sha256)
            projs.put(po)
        }
        root.put("projects", projs)

        val autos = JSONArray()
        for (a in m.autosaves) {
            val ao = JSONObject()
            ao.put("path", a.relativePath)
            ao.put("size", a.size)
            ao.put("sha256", a.sha256)
            autos.put(ao)
        }
        root.put("autosaves", autos)

        val bp = JSONArray()
        m.brushPresets.forEach { bp.put(it) }
        root.put("brushPresets", bp)

        val bt = JSONArray()
        m.brushTips.forEach { bt.put(it) }
        root.put("brushTips", bt)

        val pat = JSONArray()
        m.brushPatterns.forEach { pat.put(it) }
        root.put("brushPatterns", pat)

        root.put("palettesCount", m.palettesCount)
        root.put("shortcutsCount", m.shortcutsCount)
        root.put("brushThumbsCount", m.brushThumbsCount)
        root.put("autosaveHistoryCount", m.autosaveHistoryCount)
        root.put("referencesCount", m.referencesCount)
        root.put("fontsCount", m.fontsCount)
        root.put("models3dCount", m.models3dCount)
        root.put("timelapseFramesCount", m.timelapseFramesCount)
        root.put("totalFilesBytes", m.totalFilesBytes)
        if (m.fileChecksums.isNotEmpty()) {
            val csObj = JSONObject()
            for ((k, v) in m.fileChecksums) csObj.put(k, v)
            root.put("fileChecksums", csObj)
        }
        return root.toString(2)
    }

    fun decodeManifest(jsonStr: String): BackupManifest = decodeManifest(JSONObject(jsonStr))

    internal fun decodeManifest(root: JSONObject): BackupManifest {
        val cats = ArrayList<String>()
        val catArr = root.optJSONArray("categories")
        if (catArr != null) {
            for (i in 0 until catArr.length()) cats.add(catArr.getString(i))
        }

        val projs = ArrayList<BackupFileEntry>()
        val projArr = root.optJSONArray("projects")
        if (projArr != null) {
            for (i in 0 until projArr.length()) {
                val o = projArr.getJSONObject(i)
                projs.add(BackupFileEntry(o.getString("path"), o.getLong("size"), o.optString("sha256", "")))
            }
        }

        val autos = ArrayList<BackupFileEntry>()
        val autoArr = root.optJSONArray("autosaves")
        if (autoArr != null) {
            for (i in 0 until autoArr.length()) {
                val o = autoArr.getJSONObject(i)
                autos.add(BackupFileEntry(o.getString("path"), o.getLong("size"), o.optString("sha256", "")))
            }
        }

        val bp = ArrayList<String>()
        val bpArr = root.optJSONArray("brushPresets")
        if (bpArr != null) {
            for (i in 0 until bpArr.length()) bp.add(bpArr.getString(i))
        }

        val bt = ArrayList<String>()
        val btArr = root.optJSONArray("brushTips")
        if (btArr != null) {
            for (i in 0 until btArr.length()) bt.add(btArr.getString(i))
        }

        val pat = ArrayList<String>()
        val patArr = root.optJSONArray("brushPatterns")
        if (patArr != null) {
            for (i in 0 until patArr.length()) pat.add(patArr.getString(i))
        }

        val checksums = LinkedHashMap<String, String>()
        root.optJSONObject("fileChecksums")?.let { csObj ->
            for (k in csObj.keys()) {
                checksums[k] = csObj.optString(k, "")
            }
        }

        return BackupManifest(
            version = root.optInt("version", 1),
            createdAt = root.optLong("createdAt", System.currentTimeMillis()),
            appVersion = root.optString("appVersion", ""),
            categories = cats,
            projects = projs,
            autosaves = autos,
            brushPresets = bp,
            brushTips = bt,
            brushPatterns = pat,
            palettesCount = root.optInt("palettesCount", 0),
            shortcutsCount = root.optInt("shortcutsCount", 0),
            brushThumbsCount = root.optInt("brushThumbsCount", 0),
            autosaveHistoryCount = root.optInt("autosaveHistoryCount", 0),
            referencesCount = root.optInt("referencesCount", 0),
            fontsCount = root.optInt("fontsCount", 0),
            models3dCount = root.optInt("models3dCount", 0),
            timelapseFramesCount = root.optInt("timelapseFramesCount", 0),
            totalFilesBytes = root.optLong("totalFilesBytes", 0L),
            fileChecksums = checksums,
        )
    }
}
