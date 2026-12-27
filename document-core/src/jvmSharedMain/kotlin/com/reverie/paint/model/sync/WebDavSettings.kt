// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.sync

import com.reverie.paint.document.MAX_MANIFEST_BYTES
import com.reverie.paint.document.parseProjectJson
import com.reverie.paint.model.backup.BackupArchiveCodec
import com.reverie.paint.model.backup.BackupArchiveCodec.CREATE_PREFS_ENTRY
import com.reverie.paint.model.backup.BackupArchiveCodec.PALETTES_ENTRY
import com.reverie.paint.model.backup.BackupArchiveCodec.PREFERENCES_ENTRY
import com.reverie.paint.model.backup.BackupArchiveCodec.SHORTCUTS_ENTRY
import com.reverie.paint.model.backup.BackupCategory
import com.reverie.paint.model.backup.SettingsBackup
import com.reverie.paint.model.backup.SettingsTransfer
import com.reverie.paint.model.decodeShortcutScheme
import com.reverie.paint.model.encodeShortcutBindings
import org.json.JSONObject

internal class DavSnapshot(val json: String, val etag: String?)

/** Fixed paths shared with Android. Never traverse server listings or remote-provided file paths. */
object SettingsSyncPaths {
    const val PALETTES = "config/palettes.json"
    const val PREFERENCES = "config/preferences.json"
    const val PRESETS = "config/create_prefs.json"
    const val INPUT = "config/shortcuts_stylus.json"
}

/** The UI must explicitly approve this staged transfer before calling upload or applying incoming settings. */
class WebDavSettingsPlan internal constructor(
    val incoming: SettingsBackup?,
    private val client: WebDavSyncClient,
    private val changes: Map<String, DavSnapshot>,
) {
    val writes get() = changes.size
    val replacements get() = changes.values.count { it.etag != null }

    fun upload() {
        if (changes.isEmpty()) return
        client.inFolder("config", create = true)
        for ((path, data) in changes) client.writeSnapshot(path, data)
    }
}

fun WebDavSyncClient.prepareSettings(
    local: SettingsBackup, categories: Set<BackupCategory>, mode: SettingsTransfer,
): WebDavSettingsPlan {
    val changes = linkedMapOf<String, DavSnapshot>()
    val incoming = mutableMapOf<String, JSONObject>()
    for ((entry, contents) in local.entries(categories, cloud = true)) {
        val path = when (entry) {
            PREFERENCES_ENTRY -> SettingsSyncPaths.PREFERENCES
            CREATE_PREFS_ENTRY -> SettingsSyncPaths.PRESETS
            PALETTES_ENTRY -> SettingsSyncPaths.PALETTES
            SHORTCUTS_ENTRY -> SettingsSyncPaths.INPUT
            else -> error("Unsupported settings entry")
        }
        val previous = readSnapshot(path)
        val remote = previous?.let { parseProjectJson(it.json) }
        if (remote != null && mode != SettingsTransfer.UPLOAD) incoming[entry] = remote
        if (mode == SettingsTransfer.RESTORE) continue
        val data = if (previous == null) contents else {
            // Never write device-local credentials back to the server, even if an older client put them there.
            val original = parseProjectJson(previous.json)
            require(BackupArchiveCodec.EXCLUDED_PREF_KEYS.none(original::has))
            val before = original.toString()
            mergeSettings(entry, original, parseProjectJson(contents), mode == SettingsTransfer.UPLOAD)
            val after = original.toString()
            if (after == before) continue
            require(previous.etag != null && WebDavSyncClient.strongTag(previous.etag))
            after
        }
        require(data.toByteArray().size <= MAX_MANIFEST_BYTES)
        changes[path] = DavSnapshot(data, previous?.etag)
    }
    if (mode == SettingsTransfer.RESTORE) require(incoming.isNotEmpty())
    return WebDavSettingsPlan(if (incoming.isEmpty()) null else SettingsBackup.fromEntries(incoming), this, changes)
}

private fun mergeSettings(entry: String, remote: JSONObject, local: JSONObject, preferLocal: Boolean) {
    for (key in local.keys()) {
        if (!remote.has(key)) {
            remote.put(key, local.get(key))
            continue
        }
        when {
            entry == PALETTES_ENTRY && key == "recentColors" -> {
                val a = remote.getString(key).split(',')
                val b = local.getString(key).split(',')
                val colors = if (preferLocal) b + a else a + b
                remote.put(key, colors.filter(String::isNotBlank).distinct().take(32).joinToString(","))
            }
            key == "userPalettes" || (entry == CREATE_PREFS_ENTRY && key == "presets_json") ->
                remote.put(key, mergeCollection(remote.getString(key), local.getString(key)))
            key == "shortcut_bindings" -> {
                val a = decodeShortcutScheme(remote.getString(key)) { it != "{}" }
                val b = decodeShortcutScheme(local.getString(key)) { true }
                remote.put(key, encodeShortcutBindings(if (preferLocal) a + b else b + a))
            }
            preferLocal -> remote.put(key, local.get(key))
        }
    }
}

/** Preserve Android-only properties and existing IDs. Local palette counters may collide across devices. */
private fun mergeCollection(remote: String, local: String): String {
    val items = SettingsBackup.array(remote)
    val additions = SettingsBackup.array(local)
    require(items.length() <= 2048 && additions.length() <= 2048)
    val ids = mutableSetOf<String>()
    val signatures = mutableSetOf<String>()
    fun signature(item: JSONObject) = listOf("name", "colors", "width", "height", "ppi", "infinite_canvas")
        .joinToString("\u0000") { item.opt(it)?.toString().orEmpty() }
    for (i in 0 until items.length()) {
        val item = items.getJSONObject(i)
        ids += item.getString("id")
        signatures += signature(item)
    }
    for (i in 0 until additions.length()) {
        val item = additions.getJSONObject(i)
        if (!signatures.add(signature(item))) continue
        val id = item.getString("id")
        var candidate = id
        var n = 1
        while (!ids.add(candidate)) candidate = "desktop_${n++}_$id"
        items.put(item.put("id", candidate))
    }
    return items.toString()
}
