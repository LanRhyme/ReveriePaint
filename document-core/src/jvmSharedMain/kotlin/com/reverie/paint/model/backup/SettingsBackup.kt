// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.backup

import com.reverie.paint.model.BackupPreferenceKeys
import com.reverie.paint.model.decodeShortcutScheme
import com.reverie.paint.model.backup.BackupArchiveCodec.CREATE_PREFS_ENTRY
import com.reverie.paint.model.backup.BackupArchiveCodec.MANIFEST_ENTRY
import com.reverie.paint.model.backup.BackupArchiveCodec.PALETTES_ENTRY
import com.reverie.paint.model.backup.BackupArchiveCodec.PREFERENCES_ENTRY
import com.reverie.paint.model.backup.BackupArchiveCodec.SHORTCUTS_ENTRY
import com.reverie.paint.model.backup.BackupCategory.PALETTES
import com.reverie.paint.model.backup.BackupCategory.SETTINGS_LAYOUT
import com.reverie.paint.model.backup.BackupCategory.SHORTCUTS_STYLUS
import com.reverie.paint.document.MAX_MANIFEST_BYTES
import com.reverie.paint.document.openBoundedZip
import com.reverie.paint.document.parseProjectJson
import com.reverie.paint.document.readEntry
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** Portable subset of local backups. Never extract user-provided paths or read unrelated artwork data. */
data class SettingsBackup(
    val settings: Map<String, Any> = emptyMap(),
    val shortcuts: Map<String, Any> = emptyMap(),
    val palettes: String? = null,
    val recent: String? = null,
    val presets: String? = null,
) {
    fun write(output: OutputStream, categories: Set<BackupCategory>) {
        require(categories.isNotEmpty() && supported.containsAll(categories))
        val files = linkedMapOf<String, String>()
        if (SETTINGS_LAYOUT in categories) {
            files[PREFERENCES_ENTRY] = BackupArchiveCodec.encodePreferencesSnapshot(settings)
            BackupArchiveCodec.encodeCreatePrefsSnapshot(null, presets)?.let { files[CREATE_PREFS_ENTRY] = it }
        }
        if (PALETTES in categories) {
            files[PALETTES_ENTRY] = BackupArchiveCodec.encodePalettesSnapshot(
                mapOf("userPalettes" to palettes, "recentColors" to recent),
            )
        }
        if (SHORTCUTS_STYLUS in categories) {
            files[SHORTCUTS_ENTRY] = BackupArchiveCodec.encodeShortcutsSnapshot(shortcuts)
        }
        val entries = files.mapValues { it.value.encodeToByteArray() }
        val manifest = BackupManifest(
            appVersion = "ReveriePaint Desktop",
            categories = categories.map { it.id },
            palettesCount = if (PALETTES in categories && palettes != null) array(palettes).length() else 0,
            shortcutsCount = if (SHORTCUTS_STYLUS in categories) {
                decodeShortcutScheme(shortcuts["shortcut_bindings"] as? String) { true }.size +
                    shortcuts.keys.count(BackupPreferenceKeys::isStylus)
            } else 0,
            totalFilesBytes = entries.values.sumOf { it.size.toLong() },
        )
        ZipOutputStream(output).use { zip ->
            fun entry(name: String, bytes: ByteArray) {
                require(bytes.size <= MAX_MANIFEST_BYTES)
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry(MANIFEST_ENTRY, BackupArchiveCodec.encodeManifest(manifest).encodeToByteArray())
            entries.forEach { (name, bytes) -> entry(name, bytes) }
        }
    }

    companion object {
        val supported = setOf(PALETTES, SETTINGS_LAYOUT, SHORTCUTS_STYLUS)

        // Embedded arrays are JSON strings in older backups. Apply the same depth limit as manifest JSON.
        fun array(text: String): JSONArray = parseProjectJson("{\"items\":$text}").getJSONArray("items")

        fun read(file: File): SettingsBackup = openBoundedZip(file, 16_384).use { zip ->
            require(zip.size() <= 16_384)
            val names = mutableSetOf<String>()
            for (entry in zip.entries()) require(names.add(entry.name))
            fun json(name: String) = parseProjectJson(zip.readEntry(name).decodeToString(throwOnInvalidSequence = true))
            val manifest = BackupArchiveCodec.decodeManifest(json(MANIFEST_ENTRY))
            require(manifest.version == 1)
            val categories = manifest.categories.mapNotNull(BackupCategory::fromIdOrNull)
            require(categories.any { it in supported })
            val palette = if (PALETTES in categories) json(PALETTES_ENTRY) else null
            val hasSettings = SETTINGS_LAYOUT in categories
            val create = if (hasSettings && CREATE_PREFS_ENTRY in names) json(CREATE_PREFS_ENTRY) else null
            SettingsBackup(
                settings = if (hasSettings) decode(json(PREFERENCES_ENTRY)) else emptyMap(),
                shortcuts = if (SHORTCUTS_STYLUS in categories) decode(json(SHORTCUTS_ENTRY)) else emptyMap(),
                palettes = palette?.getString("userPalettes"),
                recent = palette?.opt("recentColors") as? String,
                presets = create?.opt("presets_json") as? String,
            )
        }

        private fun decode(source: JSONObject): Map<String, Any> = buildMap {
            for (key in source.keys()) {
                if (key in BackupArchiveCodec.EXCLUDED_PREF_KEYS) continue
                if (key == "shortcut_bindings") {
                    put(key, source.getString(key))
                    continue
                }
                val entry = source.optJSONObject(key) ?: continue
                val value = entry.opt("v")
                when (entry.optString("t")) {
                    "bool" -> if (value is Boolean) put(key, value)
                    "int" -> if (value is Int) put(key, value)
                    "float" -> if (value is Number && value.toFloat().isFinite()) put(key, value.toFloat())
                    "str" -> if (value is String) put(key, value)
                }
            }
        }
    }
}
