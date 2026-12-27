/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.core.backup.BackupCategory
import com.reverie.paint.core.backup.BackupDataMerge
import com.reverie.paint.core.backup.BrushBackupMerge
import com.reverie.paint.core.backup.LocalBackupDirectory
import com.reverie.paint.core.backup.LocalBackupEngine
import com.reverie.paint.core.brushstore.AtomicFiles
import com.reverie.paint.core.brushstore.BrushIdentity
import com.reverie.paint.core.brushstore.BrushOverrideStore
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import com.reverie.paint.core.brushstore.ResourceDirs
import com.reverie.paint.core.sync.BackupOutcome
import com.reverie.paint.core.sync.ManifestEntry
import com.reverie.paint.core.sync.SyncCategory
import com.reverie.paint.core.sync.SyncConfigSnapshots
import com.reverie.paint.core.sync.SyncCredentialStore
import com.reverie.paint.model.sync.SyncCredentials
import com.reverie.paint.model.sync.SettingsSyncPaths
import com.reverie.paint.core.sync.SyncEngine
import com.reverie.paint.model.sync.SyncException
import com.reverie.paint.model.sync.SyncFolder
import com.reverie.paint.core.sync.SyncHttp
import com.reverie.paint.core.sync.SyncSource
import com.reverie.paint.model.sync.WebDavSyncClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

internal enum class SyncConnectionStatus { IDLE, TESTING, OK, FAILED }

internal enum class SyncBackupStatus { IDLE, RUNNING, DONE, FAILED, WAITING_WIFI }

internal class SyncState {
    var serverUrl by mutableStateOf("")
    var remoteFolder by mutableStateOf("")
    var username by mutableStateOf("")
    var hasSavedPassword by mutableStateOf(false)
    var connected by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var autoBackupEnabled by mutableStateOf(false)
    var wifiOnly by mutableStateOf(true)
    var syncOnExitEnabled by mutableStateOf(false)
    var periodicBackupEnabled by mutableStateOf(false)
    var trustSelfSigned by mutableStateOf(false)
    var enabledCategories by mutableStateOf(BackupCategory.defaultExportSelection())

    internal var syncTimerJob: Job? = null
    internal var lastPeriodicBackupMs: Long = 0L

    var lastBackupAtMs by mutableLongStateOf(0L)
    var status by mutableStateOf(SyncConnectionStatus.IDLE)

    var statusDetail by mutableStateOf("")

    var backupStatus by mutableStateOf(SyncBackupStatus.IDLE)
    var backupDone by mutableIntStateOf(0)
    var backupTotal by mutableIntStateOf(0)
    var backupStageLabel by mutableStateOf("")
    var lastBackupUploaded by mutableIntStateOf(0)
    var lastBackupSkipped by mutableIntStateOf(0)
    var lastBackupDeleted by mutableIntStateOf(0)
    var lastBackupRemovedLocal by mutableIntStateOf(0)
    var lastBackupRemoteNewer by mutableIntStateOf(0)
    var lastBackupConflicts by mutableIntStateOf(0)
    var lastBackupNotice by mutableStateOf("")
    var lastBackupFailed by mutableIntStateOf(0)
    var lastBackupBytes by mutableLongStateOf(0L)
    var lastBackupError by mutableStateOf("")

    var lastRestoreDownloaded by mutableIntStateOf(0)
    var lastRestoreUpdated by mutableIntStateOf(0)
}

private const val PREF_SERVER_URL = "sync_server_url"
private const val PREF_FOLDER = "sync_remote_folder"
private const val PREF_LEGACY_OWNER = "sync_legacy_manifest_owner"
private const val PREF_USERNAME = "sync_username"
private const val PREF_AUTO_BACKUP = "sync_auto_backup"
private const val PREF_WIFI_ONLY = "sync_wifi_only"
private const val PREF_SYNC_ON_EXIT = "sync_on_exit"
private const val PREF_PERIODIC_BACKUP = "sync_periodic_backup"
private const val PREF_TRUST_SELF_SIGNED = "sync_trust_self_signed"
private const val PREF_CAT_PREFIX = "sync_cat_"
private const val SYNC_TICK_MS = 60_000L
private const val SYNC_INTERVAL_MS = 30 * 60_000L
private const val PREF_LAST_BACKUP = "sync_last_backup"

internal const val SYNC_DETAIL_NOT_CONFIGURED = "NOT_CONFIGURED"
internal const val SYNC_DETAIL_PASSWORD_REQUIRED = "PASSWORD_REQUIRED"
internal const val SYNC_DETAIL_PASSWORD_NOT_SAVED = "PASSWORD_NOT_SAVED"
internal const val SYNC_DETAIL_INVALID_FOLDER = "INVALID_FOLDER"

private fun PaintViewModel.syncPrefs() = prefs

private fun PaintViewModel.syncManifestFile(): File {
    val id = SyncFolder.manifestId(syncState.serverUrl, syncState.username, syncState.remoteFolder)
    val legacy = syncPrefs().getString(PREF_LEGACY_OWNER, "") == id
    return File(appContext.filesDir, if (legacy) "sync_manifest.txt" else "sync_manifest_$id.txt")
}

private fun PaintViewModel.savedPassword(): String =
    if (isAppContextReady()) SyncCredentialStore.loadPassword(appContext) else ""

private fun PaintViewModel.bundledNames(assetDir: String): Set<String> =
    try {
        appContext.assets.list(assetDir)?.toSet() ?: emptySet()
    } catch (_: Exception) {
        emptySet()
    }

private fun PaintViewModel.syncSources(enabled: Set<BackupCategory>): List<SyncSource> {
    val filesDir = appContext.filesDir
    val out = ArrayList<SyncSource>()
    if (BackupCategory.PROJECTS in enabled) {
        out.add(SyncSource(SyncCategory.ARTWORKS, File(filesDir, "projects"), "") { SyncEngine.acceptsArtwork(it) })
    }
    if (BackupCategory.AUTOSAVE in enabled) {
        out.add(
            SyncSource(SyncCategory.ARTWORKS, File(filesDir, "autosave"), "autosave/") {
                SyncEngine.isPlainFile(it) && it.endsWith(".revp", ignoreCase = true)
            },
        )
        out.add(
            SyncSource(SyncCategory.ARTWORKS, File(filesDir, "autosave_history"), "autosave_history/") {
                SyncEngine.isPlainFile(it)
            },
        )
    }
    if (BackupCategory.BRUSHES in enabled) {
        LocalBackupEngine.ensureFactoryResourcesCached(appContext)
        val builtinPresets = BrushBackupMerge.collectBuiltinPresetNames(filesDir)
        val (factoryTips, factoryPatterns) = BrushBackupMerge.collectFactoryResourceNames(filesDir)
        val bundledPresets = bundledNames("paintoppresets")
        val bundledTips = bundledNames("brushes")
        val bundledPatterns = bundledNames("patterns")
        out.add(
            SyncSource(SyncCategory.BRUSHES, ResourceDirs.presets(filesDir), "brushes/presets/") { rel ->
                SyncEngine.isPlainFile(rel) &&
                    rel !in bundledPresets &&
                    !BrushBackupMerge.isBuiltinPreset(File(rel).name, builtinPresets)
            },
        )
        out.add(
            SyncSource(SyncCategory.BRUSHES, ResourceDirs.tips(filesDir), "brushes/tips/") { rel ->
                SyncEngine.isPlainFile(rel) &&
                    rel !in bundledTips &&
                    File(rel).name.lowercase() !in factoryTips
            },
        )
        out.add(
            SyncSource(SyncCategory.BRUSHES, ResourceDirs.patterns(filesDir), "brushes/patterns/") { rel ->
                SyncEngine.isPlainFile(rel) &&
                    rel !in bundledPatterns &&
                    File(rel).name.lowercase() !in factoryPatterns
            },
        )
        out.add(
            SyncSource(SyncCategory.BRUSHES, BrushBackupMerge.thumbsDir(filesDir), "brushes/thumbs/") { rel ->
                SyncEngine.isPlainFile(rel) && rel.endsWith(".png", ignoreCase = true)
            },
        )
    }
    if (BackupCategory.REFERENCES_FONTS in enabled) {
        out.add(
            SyncSource(SyncCategory.REFERENCES, File(filesDir, "project_references"), "references/project_references/") {
                SyncEngine.isPlainFile(it)
            },
        )
        out.add(
            SyncSource(SyncCategory.REFERENCES, File(filesDir, "ref_images"), "references/ref_images/") {
                SyncEngine.isPlainFile(it)
            },
        )
        out.add(
            SyncSource(SyncCategory.REFERENCES, File(filesDir, "custom_fonts"), "references/custom_fonts/") {
                SyncEngine.isPlainFile(it)
            },
        )
        out.add(
            SyncSource(SyncCategory.REFERENCES, File(filesDir, "3d_models"), "references/3d_models/") {
                SyncEngine.isPlainFile(it)
            },
        )
    }
    if (BackupCategory.SETTINGS_LAYOUT in enabled) {
        out.add(
            SyncSource(SyncCategory.PERSONALIZATION, File(filesDir, "custom_bg"), "config/custom_bg/") {
                SyncEngine.isPlainFile(it)
            },
        )
        out.add(
            SyncSource(SyncCategory.PERSONALIZATION, File(filesDir, "custom_tool_icons"), "config/custom_tool_icons/") {
                SyncEngine.isPlainFile(it)
            },
        )
    }
    if (BackupCategory.TIMELAPSE in enabled) {
        out.add(
            SyncSource(SyncCategory.TIMELAPSE, File(filesDir, "timelapse"), "timelapse/") {
                SyncEngine.isPlainFile(it)
            },
        )
    }
    return out
}

private fun PaintViewModel.syncConfigSnapshotItems(
    enabled: Set<BackupCategory>,
): List<SyncConfigSnapshots.SnapshotItem> {
    val filesDir = appContext.filesDir
    val prefs = syncPrefs()
    val groups = appContext.getSharedPreferences(LocalBackupEngine.BRUSH_GROUPS_PREFS, android.content.Context.MODE_PRIVATE)
    val items = ArrayList<SyncConfigSnapshots.SnapshotItem>()

    if (BackupCategory.BRUSHES in enabled) {
        items.add(
            SyncConfigSnapshots.SnapshotItem(
                category = BackupCategory.BRUSHES,
                remotePath = "config/brush_identity.json",
                readLocalBytes = {
                    AtomicFiles.flushPending()
                    val f = BrushBackupMerge.identityFile(filesDir)
                    val raw = runCatching { if (f.isFile) f.readText() else null }.getOrNull()
                    BrushBackupMerge.identityForBackup(raw)?.toByteArray(Charsets.UTF_8)
                },
                applyRemoteBytes = { bytes ->
                    val inc = String(bytes, Charsets.UTF_8)
                    val file = BrushBackupMerge.identityFile(filesDir)
                    val presetDir = ResourceDirs.presets(filesDir)
                    val existing = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
                    val merge = BrushBackupMerge.mergeIdentity(existing, inc) { name, ext ->
                        File(presetDir, "$name.$ext").isFile
                    }
                    if (merge.added > 0) {
                        AtomicFiles.writeText(file, merge.json)
                        true
                    } else false
                },
            ),
        )
        items.add(
            SyncConfigSnapshots.SnapshotItem(
                category = BackupCategory.BRUSHES,
                remotePath = "config/brush_overrides.json",
                readLocalBytes = {
                    AtomicFiles.flushPending()
                    val f = BrushBackupMerge.overridesFile(filesDir)
                    runCatching { if (f.isFile) f.readBytes() else null }.getOrNull()
                },
                applyRemoteBytes = { bytes ->
                    val inc = String(bytes, Charsets.UTF_8)
                    val file = BrushBackupMerge.overridesFile(filesDir)
                    val existing = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
                    val (mergedJson, count) = BrushBackupMerge.mergeOverridesJson(existing, inc, overwriteExisting = false)
                    if (count > 0) {
                        AtomicFiles.writeText(file, mergedJson)
                        true
                    } else false
                },
            ),
        )
        items.add(
            SyncConfigSnapshots.SnapshotItem(
                category = BackupCategory.BRUSHES,
                remotePath = "config/brush_groups.json",
                readLocalBytes = {
                    BrushBackupMerge.groupsForBackup(groups.all)?.toByteArray(Charsets.UTF_8)
                },
                applyRemoteBytes = { bytes ->
                    val inc = String(bytes, Charsets.UTF_8)
                    val puts = BrushBackupMerge.mergeGroupsPrefs(
                        { k -> runCatching { groups.getString(k, null) }.getOrNull() },
                        inc,
                    )
                    if (puts.isNotEmpty()) {
                        val ed = groups.edit()
                        puts.forEach { (k, v) -> ed.putString(k, v) }
                        ed.commit()
                        true
                    } else false
                },
            ),
        )
    }

    if (BackupCategory.PALETTES in enabled) {
        items.add(
            SyncConfigSnapshots.SnapshotItem(
                category = BackupCategory.PALETTES,
                remotePath = SettingsSyncPaths.PALETTES,
                readLocalBytes = {
                    LocalBackupEngine.encodePalettesSnapshot(prefs.all).toByteArray(Charsets.UTF_8)
                },
                applyRemoteBytes = { bytes ->
                    LocalBackupEngine.restorePalettes(prefs, String(bytes, Charsets.UTF_8), overwriteExisting = false)
                    true
                },
            ),
        )
    }

    if (BackupCategory.SETTINGS_LAYOUT in enabled) {
        items.add(
            SyncConfigSnapshots.SnapshotItem(
                category = BackupCategory.SETTINGS_LAYOUT,
                remotePath = SettingsSyncPaths.PREFERENCES,
                readLocalBytes = {
                    LocalBackupEngine.encodePreferencesSnapshot(prefs.all, excludeDeviceCalibration = true)
                        .toByteArray(Charsets.UTF_8)
                },
                applyRemoteBytes = { bytes ->
                    LocalBackupEngine.restorePreferences(
                        prefs,
                        String(bytes, Charsets.UTF_8),
                        excludeDeviceCalibration = true,
                    )
                    true
                },
            ),
        )
        items.add(
            SyncConfigSnapshots.SnapshotItem(
                category = BackupCategory.SETTINGS_LAYOUT,
                remotePath = "config/creation_stats.json",
                readLocalBytes = {
                    val f = File(filesDir, "creation_stats.json")
                    runCatching { if (f.isFile) f.readBytes() else null }.getOrNull()
                },
                applyRemoteBytes = { bytes ->
                    val f = File(filesDir, "creation_stats.json")
                    val existing = runCatching { if (f.isFile) f.readText(Charsets.UTF_8) else null }.getOrNull()
                    val merged = BackupDataMerge.mergeCreationStatsJson(existing, String(bytes, Charsets.UTF_8))
                    if (merged != existing) {
                        AtomicFiles.writeText(f, merged)
                        true
                    } else false
                },
            ),
        )
        items.add(
            SyncConfigSnapshots.SnapshotItem(
                category = BackupCategory.SETTINGS_LAYOUT,
                remotePath = SettingsSyncPaths.PRESETS,
                readLocalBytes = {
                    val createP = appContext.getSharedPreferences(LocalBackupEngine.CREATE_PREFS_NAME, android.content.Context.MODE_PRIVATE)
                    val presetP = appContext.getSharedPreferences(LocalBackupEngine.CUSTOM_PRESETS_PREFS_NAME, android.content.Context.MODE_PRIVATE)
                    val ignore = if (createP.contains("ignore_large_canvas_warning")) {
                        createP.getBoolean("ignore_large_canvas_warning", false)
                    } else null
                    val presets = presetP.getString("presets_json", null)
                    LocalBackupEngine.encodeCreatePrefsSnapshot(ignore, presets)?.toByteArray(Charsets.UTF_8)
                },
                applyRemoteBytes = { bytes ->
                    val obj = JSONObject(String(bytes, Charsets.UTF_8))
                    var changed = false
                    if (obj.has("ignore_large_canvas_warning")) {
                        appContext.getSharedPreferences(LocalBackupEngine.CREATE_PREFS_NAME, android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean("ignore_large_canvas_warning", obj.getBoolean("ignore_large_canvas_warning")).commit()
                        changed = true
                    }
                    if (obj.has("presets_json")) {
                        val pPrefs = appContext.getSharedPreferences(LocalBackupEngine.CUSTOM_PRESETS_PREFS_NAME, android.content.Context.MODE_PRIVATE)
                        val merged = BackupDataMerge.mergeCustomCanvasPresetsJson(
                            pPrefs.getString("presets_json", null),
                            obj.getString("presets_json"),
                        )
                        pPrefs.edit().putString("presets_json", merged).commit()
                        changed = true
                    }
                    changed
                },
            ),
        )
    }

    if (BackupCategory.SHORTCUTS_STYLUS in enabled) {
        items.add(
            SyncConfigSnapshots.SnapshotItem(
                category = BackupCategory.SHORTCUTS_STYLUS,
                remotePath = SettingsSyncPaths.INPUT,
                readLocalBytes = {
                    LocalBackupEngine.encodeShortcutsSnapshot(prefs.all, excludeDeviceCalibration = true)
                        .toByteArray(Charsets.UTF_8)
                },
                applyRemoteBytes = { bytes ->
                    LocalBackupEngine.restoreShortcuts(
                        prefs,
                        String(bytes, Charsets.UTF_8),
                        excludeDeviceCalibration = true,
                    )
                    true
                },
            ),
        )
    }

    if (BackupCategory.REFERENCES_FONTS in enabled) {
        items.add(
            SyncConfigSnapshots.SnapshotItem(
                category = BackupCategory.REFERENCES_FONTS,
                remotePath = "config/references_meta.json",
                readLocalBytes = {
                    val indexP = appContext.getSharedPreferences(LocalBackupEngine.REFERENCE_INDEX_PREFS, android.content.Context.MODE_PRIVATE)
                    BackupDataMerge.encodeReferenceMetadata(
                        indexMap = indexP.all,
                        refPrefsProvider = { id ->
                            appContext.getSharedPreferences("reference_$id", android.content.Context.MODE_PRIVATE).all
                        },
                        projectsDir = File(filesDir, "projects"),
                    )?.toByteArray(Charsets.UTF_8)
                },
                applyRemoteBytes = { bytes ->
                    val indexP = appContext.getSharedPreferences(LocalBackupEngine.REFERENCE_INDEX_PREFS, android.content.Context.MODE_PRIVATE)
                    val res = BackupDataMerge.mergeReferenceMetadata(
                        existingIndexMap = indexP.all,
                        incomingJson = String(bytes, Charsets.UTF_8),
                        projectsDir = File(filesDir, "projects"),
                    )
                    if (res.projectBindings.isNotEmpty()) {
                        val ed = indexP.edit()
                        res.projectBindings.forEach { (p, id) -> ed.putString(p, id) }
                        ed.commit()
                    }
                    for ((id, map) in res.profilePrefs) {
                        val refP = appContext.getSharedPreferences("reference_$id", android.content.Context.MODE_PRIVATE)
                        val ed = refP.edit()
                        for ((k, v) in map) {
                            when (v) {
                                is Boolean -> ed.putBoolean(k, v)
                                is Int -> ed.putInt(k, v)
                                is Long -> ed.putLong(k, v)
                                is Float -> ed.putFloat(k, v)
                                is String -> ed.putString(k, v)
                            }
                        }
                        ed.commit()
                    }
                    res.projectBindings.isNotEmpty()
                },
            ),
        )
        items.add(
            SyncConfigSnapshots.SnapshotItem(
                category = BackupCategory.REFERENCES_FONTS,
                remotePath = "config/fonts_meta.json",
                readLocalBytes = {
                    val fPrefs = appContext.getSharedPreferences(LocalBackupEngine.FONT_PREFS_NAME, android.content.Context.MODE_PRIVATE)
                    fPrefs.getString(LocalBackupEngine.FONT_PREFS_KEY, null)?.takeIf { it.isNotBlank() }?.toByteArray(Charsets.UTF_8)
                },
                applyRemoteBytes = { bytes ->
                    val fPrefs = appContext.getSharedPreferences(LocalBackupEngine.FONT_PREFS_NAME, android.content.Context.MODE_PRIVATE)
                    val merged = BackupDataMerge.mergeCustomFontsJson(
                        existingJson = fPrefs.getString(LocalBackupEngine.FONT_PREFS_KEY, null),
                        incomingJson = String(bytes, Charsets.UTF_8),
                        customFontsDir = File(filesDir, "custom_fonts"),
                    )
                    fPrefs.edit().putString(LocalBackupEngine.FONT_PREFS_KEY, merged).commit()
                    true
                },
            ),
        )
    }

    return items
}

internal fun PaintViewModel.loadSyncSettings() {
    if (!isAppContextReady()) return
    val prefs = syncPrefs()
    syncState.serverUrl = prefs.getString(PREF_SERVER_URL, "") ?: ""
    syncState.remoteFolder = prefs.getString(PREF_FOLDER, "").orEmpty()
    syncState.username = prefs.getString(PREF_USERNAME, "") ?: ""
    // Bind the previous single manifest once, before the user can edit the endpoint.
    if (!prefs.contains(PREF_LEGACY_OWNER)) {
        val owner = if (isSyncConfigValid() && syncState.remoteFolder.isEmpty()) {
            SyncFolder.manifestId(syncState.serverUrl, syncState.username, "")
        } else ""
        prefs.edit { putString(PREF_LEGACY_OWNER, owner) }
    }
    syncState.autoBackupEnabled = prefs.getBoolean(PREF_AUTO_BACKUP, false)
    syncState.wifiOnly = prefs.getBoolean(PREF_WIFI_ONLY, true)
    syncState.syncOnExitEnabled = prefs.getBoolean(PREF_SYNC_ON_EXIT, false)
    syncState.periodicBackupEnabled = prefs.getBoolean(PREF_PERIODIC_BACKUP, false)
    syncState.trustSelfSigned = prefs.getBoolean(PREF_TRUST_SELF_SIGNED, false)
    syncState.enabledCategories = BackupCategory.values()
        .filterTo(LinkedHashSet()) { cat ->
            val def = cat != BackupCategory.TIMELAPSE
            prefs.getBoolean("$PREF_CAT_PREFIX${cat.id}", def)
        }
    startSyncTimerIfNeeded()
    syncState.lastBackupAtMs = prefs.getLong(PREF_LAST_BACKUP, 0L)
    syncState.hasSavedPassword = savedPassword().isNotEmpty()
    syncState.connected = syncState.serverUrl.isNotBlank() && syncState.username.isNotBlank()
    syncState.editing = false
    syncState.status = SyncConnectionStatus.IDLE
    syncState.statusDetail = ""
    syncState.backupStatus = SyncBackupStatus.IDLE
}

internal fun PaintViewModel.openSyncEditor() {
    syncState.editing = true
    syncState.status = SyncConnectionStatus.IDLE
    syncState.statusDetail = ""
}

internal fun PaintViewModel.closeSyncEditor() {
    syncState.editing = false
    syncState.status = SyncConnectionStatus.IDLE
    syncState.statusDetail = ""
}

internal fun PaintViewModel.setSyncAutoBackupEnabled(value: Boolean) {
    syncState.autoBackupEnabled = value
    persistSyncSettings()
}

internal fun PaintViewModel.setSyncWifiOnly(value: Boolean) {
    syncState.wifiOnly = value
    persistSyncSettings()
}

internal fun PaintViewModel.setSyncOnExitEnabled(value: Boolean) {
    syncState.syncOnExitEnabled = value
    persistSyncSettings()
}

internal fun PaintViewModel.setSyncTrustSelfSigned(value: Boolean) {
    syncState.trustSelfSigned = value
    persistSyncSettings()
}

internal fun PaintViewModel.setSyncPeriodicBackup(value: Boolean) {
    syncState.periodicBackupEnabled = value
    syncState.lastPeriodicBackupMs = System.currentTimeMillis()
    persistSyncSettings()
    startSyncTimerIfNeeded()
}

internal fun PaintViewModel.setSyncCategoryEnabled(category: BackupCategory, enabled: Boolean) {
    syncState.enabledCategories = if (enabled) {
        syncState.enabledCategories + category
    } else {
        syncState.enabledCategories - category
    }
    if (isAppContextReady()) {
        syncPrefs().edit().putBoolean("$PREF_CAT_PREFIX${category.id}", enabled).apply()
    }
}

internal fun PaintViewModel.startSyncTimerIfNeeded() {
    if (!syncState.periodicBackupEnabled) {
        stopSyncTimer()
        return
    }
    if (syncState.syncTimerJob?.isActive == true) return
    syncState.syncTimerJob =
        viewModelScope.launch {
            while (isActive) {
                delay(SYNC_TICK_MS)
                maybePeriodicBackup()
            }
        }
}

internal fun PaintViewModel.stopSyncTimer() {
    syncState.syncTimerJob?.cancel()
    syncState.syncTimerJob = null
}

private fun PaintViewModel.maybePeriodicBackup() {
    if (!syncState.periodicBackupEnabled) return
    if (!isSyncConfigValid()) return
    val now = System.currentTimeMillis()
    if (syncState.lastPeriodicBackupMs == 0L) {
        syncState.lastPeriodicBackupMs = now
        return
    }
    if (now - syncState.lastPeriodicBackupMs < SYNC_INTERVAL_MS) return
    syncState.lastPeriodicBackupMs = now
    triggerAutoBackup()
}

private fun protectedSyncPaths(
    sources: List<SyncSource>,
    openProject: String?,
): Set<String> = openProject?.let { SyncEngine.remotePathForLocal(sources, File(it)) }?.let { setOf(it) } ?: emptySet()

private fun PaintViewModel.syncClient(
    url: String,
    user: String,
    pass: String,
) = WebDavSyncClient(url, user, pass, SyncHttp.client(syncState.trustSelfSigned))

private fun PaintViewModel.isOnWifi(): Boolean {
    if (!isAppContextReady()) return false
    val cm =
        appContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
            as? android.net.ConnectivityManager ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
    return caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
}

internal fun PaintViewModel.connectSync(
    serverUrl: String,
    username: String,
    passwordDraft: String,
    remoteFolder: String = "",
) {
    if (!isAppContextReady()) return
    if (syncState.backupStatus == SyncBackupStatus.RUNNING || syncState.status == SyncConnectionStatus.TESTING) return
    val folder = SyncFolder.normalize(remoteFolder)
    if (folder == null) {
        syncState.status = SyncConnectionStatus.FAILED
        syncState.statusDetail = SYNC_DETAIL_INVALID_FOLDER
        return
    }
    if (!SyncCredentials.isValidServerUrl(serverUrl) || username.isBlank()) {
        syncState.status = SyncConnectionStatus.FAILED
        syncState.statusDetail = SYNC_DETAIL_NOT_CONFIGURED
        return
    }
    val normalized = SyncCredentials.normalizeServerUrl(serverUrl)
    val user = username
    val sameAccount = normalized == syncState.serverUrl && user == syncState.username
    val effectivePassword = passwordDraft.ifBlank { if (sameAccount) savedPassword() else "" }
    if (effectivePassword.isBlank()) {
        syncState.status = SyncConnectionStatus.FAILED
        syncState.statusDetail = SYNC_DETAIL_PASSWORD_REQUIRED
        return
    }
    syncState.status = SyncConnectionStatus.TESTING
    syncState.statusDetail = ""

    viewModelScope.launch {
        val changes = syncPrefs().edit()
        val failure =
            withContext(Dispatchers.IO) {
                try {
                    syncClient(normalized, user, effectivePassword).inFolder(folder, create = true)
                    if (passwordDraft.isNotBlank() && !SyncCredentialStore.putPassword(changes, passwordDraft)) {
                        SYNC_DETAIL_PASSWORD_NOT_SAVED
                    } else null
                } catch (e: SyncException) {
                    e.kind.name
                } catch (e: Exception) {
                    e.javaClass.simpleName
                }
            }
        if (failure == null) {
            if (!sameAccount || syncState.remoteFolder != folder) {
                resetSyncResults()
                syncState.lastBackupAtMs = 0L
                syncState.lastPeriodicBackupMs = System.currentTimeMillis()
                syncState.backupStatus = SyncBackupStatus.IDLE
            }
            syncState.serverUrl = normalized
            syncState.remoteFolder = folder
            syncState.username = user
            syncState.connected = true
            syncState.editing = false
            persistSyncSettings(changes)
            syncState.hasSavedPassword = true
            syncState.status = SyncConnectionStatus.OK
            syncState.statusDetail = ""
        } else {
            syncState.status = SyncConnectionStatus.FAILED
            syncState.statusDetail = failure
        }
    }
}

internal fun PaintViewModel.testSyncConnection() {
    if (!isSyncConfigValid()) {
        syncState.status = SyncConnectionStatus.FAILED
        syncState.statusDetail = SYNC_DETAIL_NOT_CONFIGURED
        return
    }
    val url = SyncCredentials.normalizeServerUrl(syncState.serverUrl)
    val folder = syncState.remoteFolder
    val user = syncState.username
    val pass = savedPassword()
    syncState.status = SyncConnectionStatus.TESTING
    syncState.statusDetail = ""
    viewModelScope.launch {
        val failure =
            withContext(Dispatchers.IO) {
                try {
                    syncClient(url, user, pass).inFolder(folder)
                    null
                } catch (e: SyncException) {
                    e.kind.name
                } catch (e: Exception) {
                    e.javaClass.simpleName
                }
            }
        syncState.status = if (failure == null) SyncConnectionStatus.OK else SyncConnectionStatus.FAILED
        syncState.statusDetail = failure ?: ""
    }
}

internal fun PaintViewModel.disconnectSync() {
    if (syncState.backupStatus == SyncBackupStatus.RUNNING || syncState.status == SyncConnectionStatus.TESTING) return
    if (isAppContextReady()) {
        SyncCredentialStore.clearPassword(appContext)
        val ed = syncPrefs().edit()
            .remove(PREF_SERVER_URL)
            .remove(PREF_FOLDER)
            .remove(PREF_USERNAME)
            .remove(PREF_AUTO_BACKUP)
            .remove(PREF_WIFI_ONLY)
            .remove(PREF_SYNC_ON_EXIT)
            .remove(PREF_PERIODIC_BACKUP)
            .remove(PREF_TRUST_SELF_SIGNED)
            .remove(PREF_LAST_BACKUP)
        BackupCategory.values().forEach { ed.remove("$PREF_CAT_PREFIX${it.id}") }
        ed.apply()
        syncManifestFile().delete()
    }
    stopSyncTimer()
    syncState.serverUrl = ""
    syncState.remoteFolder = ""
    syncState.username = ""
    syncState.hasSavedPassword = false
    syncState.connected = false
    syncState.editing = false
    syncState.autoBackupEnabled = false
    syncState.wifiOnly = true
    syncState.syncOnExitEnabled = false
    syncState.periodicBackupEnabled = false
    syncState.enabledCategories = BackupCategory.defaultExportSelection()
    syncState.lastBackupAtMs = 0L
    syncState.status = SyncConnectionStatus.IDLE
    syncState.statusDetail = ""
    syncState.backupStatus = SyncBackupStatus.IDLE
    syncState.lastBackupError = ""
}

private data class UnifiedSyncResult(
    val uploaded: Int,
    val downloaded: Int,
    val updated: Int,
    val skipped: Int,
    val deleted: Int,
    val removedLocal: Int,
    val remoteNewer: Int,
    val conflicts: Int,
    val failed: Int,
    val bytes: Long,
    val notices: List<String>,
    val errors: List<String>,
    val appliedCategories: Set<BackupCategory>,
    val touchedBrushes: Boolean,
    val touchedProjects: Boolean,
)

internal fun PaintViewModel.backupToCloud() = runSyncPipeline(SyncConfigSnapshots.Mode.UPLOAD)

internal fun PaintViewModel.restoreFromCloud() = runSyncPipeline(SyncConfigSnapshots.Mode.RESTORE)

internal fun PaintViewModel.syncAll() = runSyncPipeline(SyncConfigSnapshots.Mode.TWO_WAY)

private fun PaintViewModel.runSyncPipeline(mode: SyncConfigSnapshots.Mode) {
    if (syncState.status == SyncConnectionStatus.TESTING) return
    if (!isSyncConfigValid()) {
        syncState.status = SyncConnectionStatus.FAILED
        syncState.statusDetail = SYNC_DETAIL_NOT_CONFIGURED
        return
    }
    if (!isAppContextReady()) return
    if (syncState.backupStatus == SyncBackupStatus.RUNNING) return
    val enabled = syncState.enabledCategories
    if (enabled.isEmpty()) return

    val url = SyncCredentials.normalizeServerUrl(syncState.serverUrl)
    val folder = syncState.remoteFolder
    val user = syncState.username
    val pass = savedPassword()
    val manifestFile = syncManifestFile()
    val conflictSuffix = getString(R.string.sync_conflict_suffix)
    val openProject = if (currentPage == Page.PAINTING) currentProjectFile else null

    resetSyncResults()
    syncState.backupStatus = SyncBackupStatus.RUNNING
    syncState.backupDone = 0
    syncState.backupTotal = 0
    syncState.backupStageLabel = ""

    viewModelScope.launch {
        val outcome = withContext(Dispatchers.IO) {
            LocalBackupDirectory.operation.lock()
            try {
                val client = syncClient(url, user, pass).inFolder(folder)
                var manifestNow: Map<String, ManifestEntry> = if (manifestFile.exists()) {
                    SyncEngine.decodeManifest(manifestFile.readText())
                } else {
                    emptyMap()
                }
                val sources = syncSources(enabled)
                val protectedPaths = protectedSyncPaths(sources, openProject)

                var uploaded = 0
                var downloaded = 0
                var updated = 0
                var skipped = 0
                var deleted = 0
                var removedLocal = 0
                var remoteNewer = 0
                var conflicts = 0
                var failed = 0
                var bytes = 0L
                val notices = ArrayList<String>()
                val errors = ArrayList<String>()
                val appliedCategories = LinkedHashSet<BackupCategory>()
                var touchedBrushes = false
                var touchedProjects = false

                // 1. 文件上传阶段 (UPLOAD / TWO_WAY)
                if (mode == SyncConfigSnapshots.Mode.UPLOAD || mode == SyncConfigSnapshots.Mode.TWO_WAY) {
                    val backup = SyncEngine.backup(
                        client = client,
                        sources = sources,
                        local = SyncEngine.scanForBackup(sources),
                        manifest = manifestNow,
                        remoteEntries = SyncEngine.listRemoteAll(client, sources),
                        conflictSuffix = conflictSuffix,
                        protectedPaths = protectedPaths,
                        onManifestUpdated = { m ->
                            runCatching { SyncEngine.writeTextAtomically(manifestFile, SyncEngine.encodeManifest(m)) }
                        },
                        onProgress = { done, total ->
                            syncState.backupDone = done
                            syncState.backupTotal = total
                        },
                    )
                    manifestNow = backup.manifest
                    uploaded += backup.uploaded
                    skipped += backup.skipped
                    deleted += backup.deleted
                    removedLocal += backup.removedLocal
                    remoteNewer += backup.remoteNewer
                    conflicts += backup.conflicts
                    failed += backup.failed
                    bytes += backup.bytes
                    notices.addAll(backup.notices)
                    errors.addAll(backup.errors)
                    if (backup.removedLocal > 0) touchedProjects = true
                    SyncEngine.writeTextAtomically(manifestFile, SyncEngine.encodeManifest(manifestNow))
                }

                // 2. 文件下载阶段 (RESTORE / TWO_WAY)
                if (mode == SyncConfigSnapshots.Mode.RESTORE || mode == SyncConfigSnapshots.Mode.TWO_WAY) {
                    if (BackupCategory.BRUSHES in enabled) {
                        BrushStoreBootstrap.beginReconcilePending(appContext.filesDir)
                    }
                    for (category in SyncCategory.values()) {
                        val catSources = sources.filter { it.category == category }
                        if (catSources.isEmpty()) continue
                        val localCategory = SyncEngine.scan(catSources)
                        val result = SyncEngine.restore(
                            client,
                            sources,
                            category,
                            localCategory,
                            manifestNow,
                            conflictSuffix,
                        ) { done, total ->
                            syncState.backupDone = done
                            syncState.backupTotal = total
                        }
                        manifestNow = result.manifest
                        downloaded += result.downloaded
                        updated += result.updated
                        skipped += result.skipped
                        conflicts += result.conflicts
                        failed += result.failed
                        bytes += result.bytes
                        errors.addAll(result.errors)
                        if (result.downloaded > 0 || result.updated > 0) {
                            when (category) {
                                SyncCategory.ARTWORKS -> touchedProjects = true
                                SyncCategory.BRUSHES -> touchedBrushes = true
                                SyncCategory.PERSONALIZATION -> appliedCategories.add(BackupCategory.SETTINGS_LAYOUT)
                                SyncCategory.REFERENCES -> appliedCategories.add(BackupCategory.REFERENCES_FONTS)
                                SyncCategory.TIMELAPSE -> appliedCategories.add(BackupCategory.TIMELAPSE)
                            }
                        }
                    }
                    SyncEngine.writeTextAtomically(manifestFile, SyncEngine.encodeManifest(manifestNow))
                }

                // 3. 结构化配置与笔刷元数据快照合并同步 (在文件落盘之后进行，保证 identity 校验通过)
                val snapshotItems = syncConfigSnapshotItems(enabled)
                val cfgOutcome = SyncConfigSnapshots.sync(
                    client = client,
                    items = snapshotItems,
                    manifest = manifestNow,
                    mode = mode,
                )
                manifestNow = cfgOutcome.manifest
                uploaded += cfgOutcome.uploaded
                downloaded += cfgOutcome.downloaded
                updated += cfgOutcome.updated
                skipped += cfgOutcome.skipped
                failed += cfgOutcome.failed
                bytes += cfgOutcome.bytes
                errors.addAll(cfgOutcome.errors)
                appliedCategories.addAll(cfgOutcome.appliedCategories)
                if (BackupCategory.BRUSHES in cfgOutcome.appliedCategories) {
                    touchedBrushes = true
                }

                // 4. 若同步了笔刷资源或元数据，重新打开 id/overrides 存储并对账磁盘预设
                if (BackupCategory.BRUSHES in enabled && (touchedBrushes || BrushStoreBootstrap.hasReconcilePending(appContext.filesDir))) {
                    val storeRoot = BrushStoreBootstrap.storeRoot(appContext.filesDir)
                    BrushIdentity.open(storeRoot)
                    BrushOverrideStore.open(storeRoot)
                    BrushStoreBootstrap.reconcileDisk(appContext.filesDir)
                    touchedBrushes = true
                }

                SyncEngine.writeTextAtomically(manifestFile, SyncEngine.encodeManifest(manifestNow))
                UnifiedSyncResult(
                    uploaded = uploaded,
                    downloaded = downloaded,
                    updated = updated,
                    skipped = skipped,
                    deleted = deleted,
                    removedLocal = removedLocal,
                    remoteNewer = remoteNewer,
                    conflicts = conflicts,
                    failed = failed,
                    bytes = bytes,
                    notices = notices,
                    errors = errors,
                    appliedCategories = appliedCategories,
                    touchedBrushes = touchedBrushes,
                    touchedProjects = touchedProjects,
                ) to null
            } catch (e: SyncException) {
                null to e.kind.name
            } catch (e: Exception) {
                null to (e.message ?: e.javaClass.simpleName)
            } finally {
                LocalBackupDirectory.operation.unlock()
            }
        }

        val run = outcome.first
        if (run == null) {
            syncState.backupStatus = SyncBackupStatus.FAILED
            syncState.lastBackupError = outcome.second ?: ""
        } else {
            syncState.backupStatus = if (run.failed > 0 && run.uploaded == 0 && run.downloaded == 0 && run.updated == 0) {
                SyncBackupStatus.FAILED
            } else {
                SyncBackupStatus.DONE
            }
            syncState.lastBackupUploaded = run.uploaded
            syncState.lastBackupSkipped = run.skipped
            syncState.lastBackupDeleted = run.deleted
            syncState.lastBackupRemovedLocal = run.removedLocal
            syncState.lastBackupRemoteNewer = run.remoteNewer
            syncState.lastBackupConflicts = run.conflicts
            syncState.lastBackupNotice = run.notices.firstOrNull() ?: ""
            syncState.lastBackupFailed = run.failed
            syncState.lastBackupBytes = run.bytes
            syncState.lastBackupError = run.errors.firstOrNull() ?: ""
            syncState.lastRestoreDownloaded = run.downloaded
            syncState.lastRestoreUpdated = run.updated
            syncState.lastBackupAtMs = System.currentTimeMillis()
            persistSyncSettings()

            // 热刷新内存与 UI 状态
            if (BackupCategory.SETTINGS_LAYOUT in run.appliedCategories ||
                BackupCategory.SHORTCUTS_STYLUS in run.appliedCategories
            ) {
                syncSettingsFromPrefs()
                homeCustomBgVersion = System.currentTimeMillis()
            }
            if (BackupCategory.SHORTCUTS_STYLUS in run.appliedCategories) {
                loadShortcuts()
            }
            if (BackupCategory.PALETTES in run.appliedCategories) {
                reloadPalettesFromPrefs()
            }
            if (run.touchedProjects) {
                refreshProjects()
            }
            if (run.touchedBrushes || BackupCategory.SETTINGS_LAYOUT in run.appliedCategories) {
                loadBrushPresets(force = true)
            }
        }
    }
}

private fun PaintViewModel.resetSyncResults() {
    syncState.lastBackupUploaded = 0
    syncState.lastBackupSkipped = 0
    syncState.lastBackupDeleted = 0
    syncState.lastBackupRemovedLocal = 0
    syncState.lastBackupRemoteNewer = 0
    syncState.lastBackupConflicts = 0
    syncState.lastBackupNotice = ""
    syncState.lastBackupFailed = 0
    syncState.lastBackupBytes = 0L
    syncState.lastBackupError = ""
    syncState.lastRestoreDownloaded = 0
    syncState.lastRestoreUpdated = 0
}

internal fun PaintViewModel.maybeAutoBackup() {
    if (!syncState.autoBackupEnabled) return
    triggerAutoBackup()
}

internal fun PaintViewModel.maybeExitBackup() {
    if (!syncState.syncOnExitEnabled) return
    triggerAutoBackup()
}

private fun PaintViewModel.triggerAutoBackup() {
    if (syncState.backupStatus == SyncBackupStatus.RUNNING) return
    if (!isSyncConfigValid()) return
    if (syncState.wifiOnly && !isOnWifi()) {
        syncState.backupStatus = SyncBackupStatus.WAITING_WIFI
        return
    }
    backupToCloud()
}

private fun PaintViewModel.isSyncConfigValid(): Boolean =
    SyncCredentials.isValidServerUrl(syncState.serverUrl) && syncState.username.isNotBlank()

private fun PaintViewModel.persistSyncSettings(changes: SharedPreferences.Editor? = null) {
    if (!isAppContextReady()) return
    (changes ?: syncPrefs().edit())
        .putString(PREF_SERVER_URL, syncState.serverUrl)
        .putString(PREF_FOLDER, syncState.remoteFolder)
        .putString(PREF_USERNAME, syncState.username)
        .putBoolean(PREF_AUTO_BACKUP, syncState.autoBackupEnabled)
        .putBoolean(PREF_WIFI_ONLY, syncState.wifiOnly)
        .putBoolean(PREF_SYNC_ON_EXIT, syncState.syncOnExitEnabled)
        .putBoolean(PREF_PERIODIC_BACKUP, syncState.periodicBackupEnabled)
        .putBoolean(PREF_TRUST_SELF_SIGNED, syncState.trustSelfSigned)
        .putLong(PREF_LAST_BACKUP, syncState.lastBackupAtMs)
        .apply()
}
