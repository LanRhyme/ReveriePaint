/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.backup

import android.content.Context
import android.content.SharedPreferences
import android.system.Os
import androidx.annotation.StringRes
import com.reverie.paint.R
import com.reverie.paint.core.brushstore.AtomicFiles
import com.reverie.paint.core.brushstore.BrushGroupIdMigration
import com.reverie.paint.core.brushstore.BrushOverrideStore
import com.reverie.paint.core.brushstore.ResourceDirs
import com.reverie.paint.model.BackupPreferenceKeys
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object LocalBackupEngine {
    const val PREFS_NAME = "paint_prefs"
    const val BRUSH_GROUPS_PREFS = "brush_groups"
    const val FONT_PREFS_NAME = "font_manager_prefs"
    const val FONT_PREFS_KEY = "custom_fonts_json"
    const val CREATE_PREFS_NAME = "reverie_create_prefs"
    const val CUSTOM_PRESETS_PREFS_NAME = "reverie_custom_presets"
    const val REFERENCE_INDEX_PREFS = "reference_projects"

    const val MANIFEST_ENTRY = "manifest.json"
    const val PREFERENCES_ENTRY = "data/preferences.json"
    const val PALETTES_ENTRY = "data/palettes.json"
    const val SHORTCUTS_ENTRY = "data/shortcuts_stylus.json"
    const val BRUSH_IDENTITY_ENTRY = "data/brushes/identity.json"
    const val BRUSH_GROUPS_ENTRY = "data/brushes/brush_groups.json"
    const val BRUSH_OVERRIDES_ENTRY = "data/brushes/overrides.json"
    const val CREATION_STATS_ENTRY = "data/settings/creation_stats.json"
    const val CREATE_PREFS_ENTRY = "data/settings/create_prefs.json"
    const val REFERENCE_META_ENTRY = "data/references/reference_metadata.json"
    const val FONT_META_ENTRY = "data/references/fonts_metadata.json"
    const val AUTOSAVE_HISTORY_META_FILE = "snapshots_meta.json"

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

    data class CategoryEstimate(
        val count: Int,
        val totalBytes: Long,
        @param:StringRes val descRes: Int,
        val descArgs: Array<out Any> = emptyArray(),
    )

    /** 备份进度/错误文案的解析器：core 只产生资源 id 与参数，由有 Context 的调用侧渲染。 */
    fun interface BackupText {
        fun format(@StringRes resId: Int, args: Array<out Any>): String
    }

    private val FALLBACK_TEXT = BackupText { resId, args ->
        // JVM 单测没有 Context：给资源 id 一个稳定的英文兜底，文件类文案保持可断言
        when (resId) {
            R.string.backup_restore_copy_name -> "${args.firstOrNull()?.toString().orEmpty()} (Restored)"
            R.string.backup_restore_copy_name_indexed ->
                "${args.getOrNull(0)?.toString().orEmpty()} (Restored ${args.getOrNull(1)?.toString().orEmpty()})"
            else -> "backup#$resId"
        }
    }

    data class ExtraBackupInputs(
        val fontsMetaJson: String? = null,
        val createIgnoreLargeCanvasWarning: Boolean? = null,
        val customCanvasPresetsJson: String? = null,
        val referenceMetadataJson: String? = null,
    )

    data class ExtraRestorePayload(
        val fontsMetaJson: String? = null,
        val createIgnoreLargeCanvasWarning: Boolean? = null,
        val customCanvasPresetsJson: String? = null,
        val referenceMetadataJson: String? = null,
    )

    fun estimateCategory(context: Context, category: BackupCategory): CategoryEstimate {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        ensureFactoryResourcesCached(context)
        return estimateCategory(context.filesDir, prefs.all, category)
    }

    fun ensureFactoryResourcesCached(context: Context) {
        val storeRoot = File(context.filesDir, "brush_store")
        val resFile = File(storeRoot, BrushBackupMerge.FACTORY_RESOURCES_FILE)
        if (!resFile.exists()) {
            runCatching {
                val am = context.assets
                val tips = am.list("brushes")?.toList().orEmpty()
                val patterns = am.list("patterns")?.toList().orEmpty()
                val presets = am.list("paintoppresets")?.filter {
                    com.reverie.paint.core.brushstore.BrushImportPipeline.isPreset(it)
                } ?: emptyList()
                BrushBackupMerge.saveFactoryResources(context.filesDir, tips, patterns, presets)
            }
        }
    }

    fun estimateCategory(filesDir: File, prefsMap: Map<String, *>, category: BackupCategory): CategoryEstimate {
        return when (category) {
            BackupCategory.PROJECTS -> {
                val dir = File(filesDir, "projects")
                val files = scanFiles(dir) { it.name.endsWith(".revp", ignoreCase = true) }
                CategoryEstimate(files.size, files.sumOf { it.length() }, R.string.backup_est_projects, arrayOf(files.size))
            }
            BackupCategory.AUTOSAVE -> {
                val autoFiles = scanFiles(File(filesDir, "autosave")) { it.name.endsWith(".revp", ignoreCase = true) }
                val historyFiles = scanFiles(File(filesDir, "autosave_history"))
                val totalCount = autoFiles.size + historyFiles.count { it.name.endsWith(".revp", ignoreCase = true) }
                val totalBytes = autoFiles.sumOf { it.length() } + historyFiles.sumOf { it.length() }
                CategoryEstimate(totalCount, totalBytes, R.string.backup_est_autosave, arrayOf(totalCount))
            }
            BackupCategory.BRUSHES -> {
                val builtinPresets = BrushBackupMerge.collectBuiltinPresetNames(filesDir)
                val (factoryTips, factoryPatterns) = BrushBackupMerge.collectFactoryResourceNames(filesDir)
                val presets = scanFiles(ResourceDirs.presets(filesDir)) {
                    com.reverie.paint.core.brushstore.BrushImportPipeline.isPreset(it.name) &&
                        !BrushBackupMerge.isBuiltinPreset(it.name, builtinPresets)
                }
                val tips = scanFiles(ResourceDirs.tips(filesDir)) {
                    it.name.lowercase() !in factoryTips
                }
                val patterns = scanFiles(ResourceDirs.patterns(filesDir)) {
                    it.name.lowercase() !in factoryPatterns
                }
                val thumbs = scanFiles(BrushBackupMerge.thumbsDir(filesDir)) {
                    it.name.endsWith(".png", ignoreCase = true)
                }
                val overridesLen = BrushBackupMerge.overridesFile(filesDir).takeIf { it.isFile }?.length() ?: 0L
                val totalBytes = presets.sumOf { it.length() } +
                    tips.sumOf { it.length() } +
                    patterns.sumOf { it.length() } +
                    thumbs.sumOf { it.length() } +
                    overridesLen
                CategoryEstimate(
                    presets.size + tips.size + patterns.size + thumbs.size,
                    totalBytes,
                    R.string.backup_est_brushes,
                    arrayOf(presets.size, tips.size + patterns.size),
                )
            }
            BackupCategory.PALETTES -> {
                val json = (prefsMap["userPalettes"] as? String) ?: "[]"
                val count = runCatching { JSONArray(json).length() }.getOrDefault(0)
                val bytes = json.toByteArray(Charsets.UTF_8).size.toLong() +
                    ((prefsMap["recentColors"] as? String)?.toByteArray(Charsets.UTF_8)?.size ?: 0)
                CategoryEstimate(count, bytes, R.string.backup_est_palettes, arrayOf(count))
            }
            BackupCategory.SETTINGS_LAYOUT -> {
                val bgFiles = scanFiles(File(filesDir, "custom_bg"))
                val iconFiles = scanFiles(File(filesDir, "custom_tool_icons"))
                val statsFile = File(filesDir, "creation_stats.json").takeIf { it.isFile }
                val totalBytes = bgFiles.sumOf { it.length() } +
                    iconFiles.sumOf { it.length() } +
                    (statsFile?.length() ?: 0L)
                CategoryEstimate(prefsMap.size, totalBytes, R.string.backup_est_settings)
            }
            BackupCategory.SHORTCUTS_STYLUS -> {
                // 快捷键表自 v1.7 起是制表符纯文本 (旧备份可能是 JSON), 解析器两种都认
                val count = com.reverie.paint.model
                    .decodeShortcutBindings(prefsMap["shortcut_bindings"] as? String).size +
                    prefsMap.keys.count(BackupPreferenceKeys::isStylus)
                CategoryEstimate(count, 0L, R.string.backup_est_shortcuts, arrayOf(count))
            }
            BackupCategory.REFERENCES_FONTS -> {
                val refs = scanFiles(File(filesDir, "project_references")) + scanFiles(File(filesDir, "ref_images"))
                val fonts = scanFontsFiles(filesDir)
                val models3d = scanFiles(File(filesDir, "3d_models"))
                val totalBytes = refs.sumOf { it.length() } + fonts.sumOf { it.length() } + models3d.sumOf { it.length() }
                CategoryEstimate(
                    refs.size + fonts.size + models3d.size,
                    totalBytes,
                    R.string.backup_est_references,
                    arrayOf(refs.size, fonts.size, models3d.size),
                )
            }
            BackupCategory.TIMELAPSE -> {
                val frames = scanFiles(File(filesDir, "timelapse"))
                CategoryEstimate(frames.size, frames.sumOf { it.length() }, R.string.backup_est_timelapse, arrayOf(frames.size))
            }
        }
    }

    fun createBackup(
        context: Context,
        selectedCategories: Set<BackupCategory>,
        outputStream: OutputStream,
        appVersion: String = "",
        onProgress: (done: Int, total: Int, label: String) -> Unit = { _, _, _ -> },
    ) {
        ensureFactoryResourcesCached(context)
        AtomicFiles.flushPending()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val groupsMap = context.getSharedPreferences(BRUSH_GROUPS_PREFS, Context.MODE_PRIVATE).all
        val fontMetaJson = context.getSharedPreferences(FONT_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(FONT_PREFS_KEY, null)
        val createPrefs = context.getSharedPreferences(CREATE_PREFS_NAME, Context.MODE_PRIVATE)
        val ignoreLarge = if (createPrefs.contains("ignore_large_canvas_warning")) {
            createPrefs.getBoolean("ignore_large_canvas_warning", false)
        } else null
        val customPresetsJson = context.getSharedPreferences(CUSTOM_PRESETS_PREFS_NAME, Context.MODE_PRIVATE)
            .getString("presets_json", null)
        val refIndexMap = context.getSharedPreferences(REFERENCE_INDEX_PREFS, Context.MODE_PRIVATE).all
        val refMetaJson = BackupDataMerge.encodeReferenceMetadata(
            indexMap = refIndexMap,
            refPrefsProvider = { id ->
                context.getSharedPreferences("reference_$id", Context.MODE_PRIVATE).all
            },
            projectsDir = File(context.filesDir, "projects"),
        )
        createBackup(
            filesDir = context.filesDir,
            prefsMap = prefs.all,
            groupsMap = groupsMap,
            selectedCategories = selectedCategories,
            outputStream = outputStream,
            appVersion = appVersion,
            onProgress = onProgress,
            text = { id, args -> context.getString(id, *args) },
            extraInputs = ExtraBackupInputs(
                fontsMetaJson = fontMetaJson,
                createIgnoreLargeCanvasWarning = ignoreLarge,
                customCanvasPresetsJson = customPresetsJson,
                referenceMetadataJson = refMetaJson,
            ),
        )
    }

    fun createBackup(
        filesDir: File,
        prefsMap: Map<String, *>,
        selectedCategories: Set<BackupCategory>,
        outputStream: OutputStream,
        appVersion: String = "",
        onProgress: (done: Int, total: Int, label: String) -> Unit = { _, _, _ -> },
        groupsMap: Map<String, *> = emptyMap<String, Any>(),
        extraInputs: ExtraBackupInputs = ExtraBackupInputs(),
        text: BackupText = FALLBACK_TEXT,
    ) {
        val projectFiles = if (selectedCategories.contains(BackupCategory.PROJECTS)) {
            scanFiles(File(filesDir, "projects")) { it.name.endsWith(".revp", ignoreCase = true) }
        } else emptyList()

        val autosaveFiles = if (selectedCategories.contains(BackupCategory.AUTOSAVE)) {
            scanFiles(File(filesDir, "autosave")) { it.name.endsWith(".revp", ignoreCase = true) }
        } else emptyList()

        val autosaveHistoryFiles = if (selectedCategories.contains(BackupCategory.AUTOSAVE)) {
            scanFiles(File(filesDir, "autosave_history"))
        } else emptyList()

        val builtinPresets = if (selectedCategories.contains(BackupCategory.BRUSHES)) {
            BrushBackupMerge.collectBuiltinPresetNames(filesDir)
        } else emptySet()

        val (factoryTips, factoryPatterns) = if (selectedCategories.contains(BackupCategory.BRUSHES)) {
            BrushBackupMerge.collectFactoryResourceNames(filesDir)
        } else (emptySet<String>() to emptySet<String>())

        val brushPresets = if (selectedCategories.contains(BackupCategory.BRUSHES)) {
            scanFiles(ResourceDirs.presets(filesDir)) {
                com.reverie.paint.core.brushstore.BrushImportPipeline.isPreset(it.name) &&
                    !BrushBackupMerge.isBuiltinPreset(it.name, builtinPresets)
            }
        } else emptyList()

        val brushTips = if (selectedCategories.contains(BackupCategory.BRUSHES)) {
            scanFiles(ResourceDirs.tips(filesDir)) {
                it.name.lowercase() !in factoryTips
            }
        } else emptyList()

        val brushPatterns = if (selectedCategories.contains(BackupCategory.BRUSHES)) {
            scanFiles(ResourceDirs.patterns(filesDir)) {
                it.name.lowercase() !in factoryPatterns
            }
        } else emptyList()

        val brushThumbFiles = if (selectedCategories.contains(BackupCategory.BRUSHES)) {
            scanFiles(BrushBackupMerge.thumbsDir(filesDir)) {
                it.name.endsWith(".png", ignoreCase = true)
            }
        } else emptyList()

        val overridesFile = if (selectedCategories.contains(BackupCategory.BRUSHES)) {
            BrushBackupMerge.overridesFile(filesDir).takeIf { it.isFile }
        } else null

        val customBgFiles = if (selectedCategories.contains(BackupCategory.SETTINGS_LAYOUT)) {
            scanFiles(File(filesDir, "custom_bg"))
        } else emptyList()

        val customIconFiles = if (selectedCategories.contains(BackupCategory.SETTINGS_LAYOUT)) {
            scanFiles(File(filesDir, "custom_tool_icons"))
        } else emptyList()

        val creationStatsFile = if (selectedCategories.contains(BackupCategory.SETTINGS_LAYOUT)) {
            File(filesDir, "creation_stats.json").takeIf { it.isFile }
        } else null

        val referenceFiles = if (selectedCategories.contains(BackupCategory.REFERENCES_FONTS)) {
            scanFiles(File(filesDir, "project_references")) + scanFiles(File(filesDir, "ref_images"))
        } else emptyList()

        val fontFiles = if (selectedCategories.contains(BackupCategory.REFERENCES_FONTS)) {
            scanFontsFiles(filesDir)
        } else emptyList()

        val models3dFiles = if (selectedCategories.contains(BackupCategory.REFERENCES_FONTS)) {
            scanFiles(File(filesDir, "3d_models"))
        } else emptyList()

        val timelapseFiles = if (selectedCategories.contains(BackupCategory.TIMELAPSE)) {
            scanFiles(File(filesDir, "timelapse"))
        } else emptyList()

        val totalItems = projectFiles.size + autosaveFiles.size + autosaveHistoryFiles.size +
            brushPresets.size + brushTips.size + brushPatterns.size + brushThumbFiles.size +
            customBgFiles.size + customIconFiles.size + referenceFiles.size + fontFiles.size +
            models3dFiles.size + timelapseFiles.size + 4
        var processed = 0

        val projRoot = File(filesDir, "projects")
        val autoRoot = File(filesDir, "autosave")
        val autoHistRoot = File(filesDir, "autosave_history")
        val refRoot1 = File(filesDir, "project_references")
        val refRoot2 = File(filesDir, "ref_images")
        val modelsRoot = File(filesDir, "3d_models")
        val timelapseRoot = File(filesDir, "timelapse")
        val bgRoot = File(filesDir, "custom_bg")
        val iconRoot = File(filesDir, "custom_tool_icons")

        val projectEntries = projectFiles.map {
            BackupFileEntry(it.relativeTo(projRoot).path.replace('\\', '/'), it.length(), sha256(it))
        }
        val autosaveEntries = autosaveFiles.map {
            BackupFileEntry(it.relativeTo(autoRoot).path.replace('\\', '/'), it.length(), sha256(it))
        }

        val fileChecksums = LinkedHashMap<String, String>()
        for (f in brushPresets) fileChecksums["data/brushes/presets/${f.name}"] = sha256(f)
        for (f in brushTips) fileChecksums["data/brushes/tips/${f.name}"] = sha256(f)
        for (f in brushPatterns) fileChecksums["data/brushes/patterns/${f.name}"] = sha256(f)
        for (f in brushThumbFiles) fileChecksums["data/brushes/thumbs/${f.name}"] = sha256(f)
        for (f in models3dFiles) {
            val rel = f.relativeTo(modelsRoot).path.replace('\\', '/')
            fileChecksums["data/3d_models/$rel"] = sha256(f)
        }

        val totalBytes = projectFiles.sumOf { it.length() } +
            autosaveFiles.sumOf { it.length() } +
            autosaveHistoryFiles.sumOf { it.length() } +
            brushPresets.sumOf { it.length() } +
            brushTips.sumOf { it.length() } +
            brushPatterns.sumOf { it.length() } +
            brushThumbFiles.sumOf { it.length() } +
            (overridesFile?.length() ?: 0L) +
            customBgFiles.sumOf { it.length() } +
            customIconFiles.sumOf { it.length() } +
            (creationStatsFile?.length() ?: 0L) +
            referenceFiles.sumOf { it.length() } +
            fontFiles.sumOf { it.length() } +
            models3dFiles.sumOf { it.length() } +
            timelapseFiles.sumOf { it.length() }

        val manifest = BackupManifest(
            version = 1,
            createdAt = System.currentTimeMillis(),
            appVersion = appVersion,
            categories = selectedCategories.map { it.id },
            projects = projectEntries,
            autosaves = autosaveEntries,
            brushPresets = brushPresets.map { it.name },
            brushTips = brushTips.map { it.name },
            brushPatterns = brushPatterns.map { it.name },
            palettesCount = if (selectedCategories.contains(BackupCategory.PALETTES)) {
                val json = (prefsMap["userPalettes"] as? String) ?: "[]"
                runCatching { JSONArray(json).length() }.getOrDefault(0)
            } else 0,
            shortcutsCount = if (selectedCategories.contains(BackupCategory.SHORTCUTS_STYLUS)) {
                com.reverie.paint.model.decodeShortcutBindings(
                    prefsMap["shortcut_bindings"] as? String,
                ).size +
                    prefsMap.keys.count(BackupPreferenceKeys::isStylus)
            } else 0,
            brushThumbsCount = brushThumbFiles.size,
            autosaveHistoryCount = autosaveHistoryFiles.count { it.name.endsWith(".revp", ignoreCase = true) },
            referencesCount = referenceFiles.size,
            fontsCount = fontFiles.size,
            models3dCount = models3dFiles.size,
            timelapseFramesCount = timelapseFiles.size,
            totalFilesBytes = totalBytes,
            fileChecksums = fileChecksums,
        )

        ZipOutputStream(outputStream.buffered()).use { zip ->
            // 1. 写入 manifest.json (首位写入，恢复时可流式先读清单再校验与上报总进度)
            val manifestJson = encodeManifest(manifest).toByteArray(Charsets.UTF_8)
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(manifestJson)
            zip.closeEntry()
            processed++
            onProgress(processed, totalItems, text.format(R.string.backup_stage_manifest, emptyArray()))

            // 2. 写入偏好设置与个性化资产 (SETTINGS_LAYOUT)
            if (selectedCategories.contains(BackupCategory.SETTINGS_LAYOUT)) {
                val prefJson = encodePreferencesSnapshot(prefsMap)
                zip.putNextEntry(ZipEntry(PREFERENCES_ENTRY))
                zip.write(prefJson.toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                for (f in customBgFiles) {
                    val rel = f.relativeTo(bgRoot).path.replace('\\', '/')
                    writeFileToZip(zip, "data/settings/custom_bg/$rel", f)
                    processed++
                    onProgress(processed, totalItems, f.name)
                }
                for (f in customIconFiles) {
                    val rel = f.relativeTo(iconRoot).path.replace('\\', '/')
                    writeFileToZip(zip, "data/settings/custom_tool_icons/$rel", f)
                    processed++
                    onProgress(processed, totalItems, f.name)
                }
                creationStatsFile?.let {
                    writeFileToZip(zip, CREATION_STATS_ENTRY, it)
                }
                encodeCreatePrefsSnapshot(
                    extraInputs.createIgnoreLargeCanvasWarning,
                    extraInputs.customCanvasPresetsJson,
                )?.let { createJson ->
                    zip.putNextEntry(ZipEntry(CREATE_PREFS_ENTRY))
                    zip.write(createJson.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
            processed++

            // 3. 写入色板 (PALETTES)
            if (selectedCategories.contains(BackupCategory.PALETTES)) {
                zip.putNextEntry(ZipEntry(PALETTES_ENTRY))
                zip.write(encodePalettesSnapshot(prefsMap).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            processed++

            // 4. 写入快捷键与手写笔 (SHORTCUTS_STYLUS)
            if (selectedCategories.contains(BackupCategory.SHORTCUTS_STYLUS)) {
                zip.putNextEntry(ZipEntry(SHORTCUTS_ENTRY))
                zip.write(encodeShortcutsSnapshot(prefsMap).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            processed++

            // 5. 写入工程文件
            for ((index, f) in projectFiles.withIndex()) {
                val rel = f.relativeTo(projRoot).path.replace('\\', '/')
                writeFileToZip(zip, "data/projects/$rel", f, projectEntries[index].sha256)
                processed++
                onProgress(processed, totalItems, f.name)
            }

            // 6. 写入自动保存草稿与历史快照
            for ((index, f) in autosaveFiles.withIndex()) {
                val rel = f.relativeTo(autoRoot).path.replace('\\', '/')
                writeFileToZip(zip, "data/autosave/$rel", f, autosaveEntries[index].sha256)
                processed++
                onProgress(processed, totalItems, f.name)
            }
            for (f in autosaveHistoryFiles) {
                val rel = f.relativeTo(autoHistRoot).path.replace('\\', '/')
                writeFileToZip(zip, "data/autosave_history/$rel", f)
                processed++
                onProgress(processed, totalItems, f.name)
            }

            // 7. 写入笔刷、材质、缩略图与工作台覆盖
            for (f in brushPresets) {
                val path = "data/brushes/presets/${f.name}"
                writeFileToZip(zip, path, f, fileChecksums[path])
                processed++
                onProgress(processed, totalItems, f.name)
            }
            for (f in brushTips) {
                val path = "data/brushes/tips/${f.name}"
                writeFileToZip(zip, path, f, fileChecksums[path])
                processed++
                onProgress(processed, totalItems, f.name)
            }
            for (f in brushPatterns) {
                val path = "data/brushes/patterns/${f.name}"
                writeFileToZip(zip, path, f, fileChecksums[path])
                processed++
                onProgress(processed, totalItems, f.name)
            }
            for (f in brushThumbFiles) {
                val path = "data/brushes/thumbs/${f.name}"
                writeFileToZip(zip, path, f, fileChecksums[path])
                processed++
                onProgress(processed, totalItems, f.name)
            }

            // 7b. 导入笔的 id 表、分组/排序/工具槽、以及笔刷工坊稀疏覆盖 overrides.json
            if (selectedCategories.contains(BackupCategory.BRUSHES)) {
                val identityFile = BrushBackupMerge.identityFile(filesDir)
                val identityJson = runCatching { if (identityFile.isFile) identityFile.readText() else null }.getOrNull()
                BrushBackupMerge.identityForBackup(identityJson)?.let {
                    zip.putNextEntry(ZipEntry(BRUSH_IDENTITY_ENTRY))
                    zip.write(it.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                BrushBackupMerge.groupsForBackup(groupsMap)?.let {
                    zip.putNextEntry(ZipEntry(BRUSH_GROUPS_ENTRY))
                    zip.write(it.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                overridesFile?.let {
                    writeFileToZip(zip, BRUSH_OVERRIDES_ENTRY, it)
                }
            }

            // 8. 写入参考图、字体、3D模型与关联元数据
            for (f in referenceFiles) {
                val rel = if (f.absolutePath.startsWith(refRoot1.absolutePath)) {
                    "data/references/project_references/" + f.relativeTo(refRoot1).path.replace('\\', '/')
                } else {
                    "data/references/ref_images/" + f.relativeTo(refRoot2).path.replace('\\', '/')
                }
                writeFileToZip(zip, rel, f)
                processed++
                onProgress(processed, totalItems, f.name)
            }
            for (f in fontFiles) {
                writeFileToZip(zip, "data/fonts/" + f.name, f)
                processed++
                onProgress(processed, totalItems, f.name)
            }
            for (f in models3dFiles) {
                val rel = f.relativeTo(modelsRoot).path.replace('\\', '/')
                val path = "data/3d_models/$rel"
                writeFileToZip(zip, path, f, fileChecksums[path])
                processed++
                onProgress(processed, totalItems, f.name)
            }
            if (selectedCategories.contains(BackupCategory.REFERENCES_FONTS)) {
                extraInputs.referenceMetadataJson?.takeIf { it.isNotBlank() }?.let {
                    zip.putNextEntry(ZipEntry(REFERENCE_META_ENTRY))
                    zip.write(it.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                extraInputs.fontsMetaJson?.takeIf { it.isNotBlank() }?.let {
                    zip.putNextEntry(ZipEntry(FONT_META_ENTRY))
                    zip.write(it.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }

            // 9. 写入延时摄影帧 (TIMELAPSE)
            for (f in timelapseFiles) {
                val rel = f.relativeTo(timelapseRoot).path.replace('\\', '/')
                writeFileToZip(zip, "data/timelapse/$rel", f)
                processed++
                onProgress(processed, totalItems, f.name)
            }

            zip.flush()
        }
    }

    fun inspectBackup(context: Context, inputStream: InputStream): BackupInspectionResult =
        inspectBackup(context.filesDir, inputStream) { id, args -> context.getString(id, *args) }

    fun inspectBackup(
        filesDir: File,
        inputStream: InputStream,
        text: BackupText = FALLBACK_TEXT,
    ): BackupInspectionResult {
        var manifest: BackupManifest? = null

        ZipInputStream(inputStream.buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == MANIFEST_ENTRY) {
                    val bytes = readEntryBytes(zip)
                    manifest = decodeManifest(String(bytes, Charsets.UTF_8))
                    break
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val parsedManifest = manifest ?: throw IllegalArgumentException(text.format(R.string.backup_error_invalid_manifest, emptyArray()))

        val localProjectsDir = File(filesDir, "projects")
        val projectConflicts = parsedManifest.projects
            .map { it.relativePath }
            .filter { File(localProjectsDir, it).exists() }

        val localPresetsDir = ResourceDirs.presets(filesDir)
        val brushConflicts = parsedManifest.brushPresets
            .filter { File(localPresetsDir, it).exists() }

        return BackupInspectionResult(
            manifest = parsedManifest,
            existingProjectConflicts = projectConflicts,
            existingBrushConflicts = brushConflicts,
        )
    }

    fun restoreBackup(
        context: Context,
        inputStream: InputStream,
        options: RestoreOptions,
        onProgress: (done: Int, total: Int, label: String) -> Unit = { _, _, _ -> },
    ): RestoreOutcome {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val groups = context.getSharedPreferences(BRUSH_GROUPS_PREFS, Context.MODE_PRIVATE)
        val overwriteMode = options.brushConflictResolution == ConflictResolution.OVERWRITE
        return restoreBackup(
            filesDir = context.filesDir,
            prefApplier = { prefsJson, palJson, scJson ->
                prefsJson?.let { restorePreferences(prefs, it) }
                palJson?.let { restorePalettes(prefs, it, overwriteExisting = false) }
                scJson?.let { restoreShortcuts(prefs, it) }
            },
            inputStream = inputStream,
            options = options,
            onProgress = onProgress,
            text = { id, args -> context.getString(id, *args) },
            groupsApplier = { json ->
                val puts = BrushBackupMerge.mergeGroupsPrefs({ k -> runCatching { groups.getString(k, null) }.getOrNull() }, json)
                if (puts.isNotEmpty()) {
                    val ed = groups.edit()
                    puts.forEach { (k, v) -> ed.putString(k, v) }
                    ed.commit()
                }
            },
            extraApplier = { extra ->
                extra.fontsMetaJson?.let { incFonts ->
                    val fontPrefs = context.getSharedPreferences(FONT_PREFS_NAME, Context.MODE_PRIVATE)
                    val merged = BackupDataMerge.mergeCustomFontsJson(
                        existingJson = fontPrefs.getString(FONT_PREFS_KEY, null),
                        incomingJson = incFonts,
                        customFontsDir = File(context.filesDir, "custom_fonts"),
                    )
                    fontPrefs.edit().putString(FONT_PREFS_KEY, merged).commit()
                }
                extra.createIgnoreLargeCanvasWarning?.let { flag ->
                    context.getSharedPreferences(CREATE_PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putBoolean("ignore_large_canvas_warning", flag).commit()
                }
                extra.customCanvasPresetsJson?.let { incPresets ->
                    val pPrefs = context.getSharedPreferences(CUSTOM_PRESETS_PREFS_NAME, Context.MODE_PRIVATE)
                    val merged = BackupDataMerge.mergeCustomCanvasPresetsJson(
                        existingJson = pPrefs.getString("presets_json", null),
                        incomingJson = incPresets,
                    )
                    pPrefs.edit().putString("presets_json", merged).commit()
                }
                extra.referenceMetadataJson?.let { incRefJson ->
                    val indexPrefs = context.getSharedPreferences(REFERENCE_INDEX_PREFS, Context.MODE_PRIVATE)
                    val res = BackupDataMerge.mergeReferenceMetadata(
                        existingIndexMap = indexPrefs.all,
                        incomingJson = incRefJson,
                        projectsDir = File(context.filesDir, "projects"),
                        overwriteExisting = overwriteMode && options.projectConflictResolution == ConflictResolution.OVERWRITE,
                    )
                    if (res.projectBindings.isNotEmpty()) {
                        val ed = indexPrefs.edit()
                        res.projectBindings.forEach { (path, id) -> ed.putString(path, id) }
                        ed.commit()
                    }
                    for ((id, map) in res.profilePrefs) {
                        val refP = context.getSharedPreferences("reference_$id", Context.MODE_PRIVATE)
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
                }
            },
        )
    }

    fun restoreBackup(
        filesDir: File,
        prefApplier: ((preferencesJson: String?, palettesJson: String?, shortcutsJson: String?) -> Unit)?,
        inputStream: InputStream,
        options: RestoreOptions,
        onProgress: (done: Int, total: Int, label: String) -> Unit = { _, _, _ -> },
        groupsApplier: ((String) -> Unit)? = null,
        extraApplier: ((ExtraRestorePayload) -> Unit)? = null,
        // Android 使用同目录 POSIX rename 原子替换。注入点让 JVM 测试使用宿主文件系统的原子移动，
        // 并能验证替换失败；应用调用方沿用默认实现，不允许退回「删旧文件再拷贝」。
        replaceFile: (File, File) -> Unit = { source, target -> Os.rename(source.path, target.path) },
        text: BackupText = FALLBACK_TEXT,
    ): RestoreOutcome {
        var restoredProjects = 0
        var restoredAutosaves = 0
        var restoredAutosaveHistory = 0
        var restoredBrushes = 0
        var restoredBrushThumbs = 0
        var restoredBrushOverrides = 0
        var restoredPalettes = false
        var restoredPreferences = false
        var restoredShortcuts = false
        var restoredReferences = 0
        var restoredFonts = 0
        var restored3dModels = 0
        var restoredTimelapseFrames = 0
        var restoredCustomBg = false
        var restoredCustomIcons = 0
        var restoredCreationStats = false
        var skippedProjects = 0
        var skippedBrushes = 0
        var copiedProjects = 0
        var copiedBrushes = 0
        var checksumMismatches = 0
        val errors = ArrayList<String>()

        var pendingPrefsJson: String? = null
        var pendingPalettesJson: String? = null
        var pendingShortcutsJson: String? = null
        var pendingIdentityJson: String? = null
        var pendingGroupsJson: String? = null
        var pendingOverridesJson: String? = null
        var pendingCreationStatsJson: String? = null
        var pendingCreatePrefsJson: String? = null
        var pendingRefMetaJson: String? = null
        var pendingFontMetaJson: String? = null

        var expectedTotal = 0
        val expectedChecksums = HashMap<String, String>()

        ZipInputStream(inputStream.buffered()).use { zip ->
            var entry = zip.nextEntry
            var index = 0
            while (entry != null) {
                val name = entry.name
                if (name == MANIFEST_ENTRY) {
                    runCatching {
                        val m = decodeManifest(String(readEntryBytes(zip), Charsets.UTF_8))
                        expectedTotal = expectedRestoreCount(m, options.selectedCategories)
                        for (p in m.projects) {
                            if (p.sha256.isNotEmpty()) expectedChecksums["data/projects/${p.relativePath}"] = p.sha256
                        }
                        for (a in m.autosaves) {
                            if (a.sha256.isNotEmpty()) expectedChecksums["data/autosave/${a.relativePath}"] = a.sha256
                        }
                        expectedChecksums.putAll(m.fileChecksums)
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                    continue
                }
                index++
                val expectedSha = if (options.verifyChecksums) expectedChecksums[name] else null

                when {
                    name == PREFERENCES_ENTRY && options.selectedCategories.contains(BackupCategory.SETTINGS_LAYOUT) -> {
                        onProgress(index, expectedTotal, text.format(R.string.backup_stage_preferences, emptyArray()))
                        runCatching {
                            pendingPrefsJson = String(readEntryBytes(zip), Charsets.UTF_8)
                            restoredPreferences = true
                        }.onFailure { errors.add(text.format(R.string.backup_error_restore_prefs, arrayOf(it.message ?: ""))) }
                    }

                    name == CREATION_STATS_ENTRY && options.selectedCategories.contains(BackupCategory.SETTINGS_LAYOUT) -> {
                        onProgress(index, expectedTotal, text.format(R.string.backup_stage_stats, emptyArray()))
                        runCatching {
                            pendingCreationStatsJson = String(readEntryBytes(zip), Charsets.UTF_8)
                        }.onFailure { errors.add(text.format(R.string.backup_error_read_stats, arrayOf(it.message ?: ""))) }
                    }

                    name == CREATE_PREFS_ENTRY && options.selectedCategories.contains(BackupCategory.SETTINGS_LAYOUT) -> {
                        onProgress(index, expectedTotal, text.format(R.string.backup_stage_canvas_presets, emptyArray()))
                        runCatching {
                            pendingCreatePrefsJson = String(readEntryBytes(zip), Charsets.UTF_8)
                        }.onFailure { errors.add(text.format(R.string.backup_error_read_canvas_presets, arrayOf(it.message ?: ""))) }
                    }

                    name.startsWith("data/settings/custom_bg/") && options.selectedCategories.contains(BackupCategory.SETTINGS_LAYOUT) -> {
                        val rel = name.removePrefix("data/settings/custom_bg/")
                        if (rel.isNotEmpty() && !entry.isDirectory) {
                            onProgress(index, expectedTotal, rel)
                            val target = File(File(filesDir, "custom_bg"), rel)
                            safeValidatePath(filesDir, target)
                            writeEntryToFile(zip, target, replaceFile, expectedSha)
                            restoredCustomBg = true
                        }
                    }

                    name.startsWith("data/settings/custom_tool_icons/") && options.selectedCategories.contains(BackupCategory.SETTINGS_LAYOUT) -> {
                        val rel = name.removePrefix("data/settings/custom_tool_icons/")
                        if (rel.isNotEmpty() && !entry.isDirectory) {
                            onProgress(index, expectedTotal, rel)
                            val target = File(File(filesDir, "custom_tool_icons"), rel)
                            safeValidatePath(filesDir, target)
                            writeEntryToFile(zip, target, replaceFile, expectedSha)
                            restoredCustomIcons++
                        }
                    }

                    name == PALETTES_ENTRY && options.selectedCategories.contains(BackupCategory.PALETTES) -> {
                        onProgress(index, expectedTotal, text.format(R.string.backup_stage_palettes, emptyArray()))
                        runCatching {
                            pendingPalettesJson = String(readEntryBytes(zip), Charsets.UTF_8)
                            restoredPalettes = true
                        }.onFailure { errors.add(text.format(R.string.backup_error_restore_palettes, arrayOf(it.message ?: ""))) }
                    }

                    name == SHORTCUTS_ENTRY && options.selectedCategories.contains(BackupCategory.SHORTCUTS_STYLUS) -> {
                        onProgress(index, expectedTotal, text.format(R.string.backup_stage_shortcuts, emptyArray()))
                        runCatching {
                            pendingShortcutsJson = String(readEntryBytes(zip), Charsets.UTF_8)
                            restoredShortcuts = true
                        }.onFailure { errors.add(text.format(R.string.backup_error_restore_shortcuts, arrayOf(it.message ?: ""))) }
                    }

                    name == BRUSH_IDENTITY_ENTRY && options.selectedCategories.contains(BackupCategory.BRUSHES) -> {
                        runCatching { pendingIdentityJson = String(readEntryBytes(zip), Charsets.UTF_8) }
                            .onFailure { errors.add(text.format(R.string.backup_error_read_brush_ids, arrayOf(it.message ?: ""))) }
                    }

                    name == BRUSH_GROUPS_ENTRY && options.selectedCategories.contains(BackupCategory.BRUSHES) -> {
                        runCatching { pendingGroupsJson = String(readEntryBytes(zip), Charsets.UTF_8) }
                            .onFailure { errors.add(text.format(R.string.backup_error_read_brush_groups, arrayOf(it.message ?: ""))) }
                    }

                    name == BRUSH_OVERRIDES_ENTRY && options.selectedCategories.contains(BackupCategory.BRUSHES) -> {
                        runCatching { pendingOverridesJson = String(readEntryBytes(zip), Charsets.UTF_8) }
                            .onFailure { errors.add(text.format(R.string.backup_error_read_brush_overrides, arrayOf(it.message ?: ""))) }
                    }

                    name.startsWith("data/projects/") && options.selectedCategories.contains(BackupCategory.PROJECTS) -> {
                        val rel = name.removePrefix("data/projects/")
                        if (rel.isNotEmpty() && !entry.isDirectory) {
                            onProgress(index, expectedTotal, rel)
                            val target = File(File(filesDir, "projects"), rel)
                            safeValidatePath(filesDir, target)
                            val existed = target.exists()
                            val dest = resolveTarget(target, options.projectConflictResolution) { stem, index ->
                                if (index == 1) {
                                    text.format(R.string.backup_restore_copy_name, arrayOf(stem))
                                } else {
                                    text.format(R.string.backup_restore_copy_name_indexed, arrayOf<Any>(stem, index))
                                }
                            }
                            if (dest == null) {
                                skippedProjects++
                            } else {
                                try {
                                    writeEntryToFile(zip, dest, replaceFile, expectedSha)
                                    restoredProjects++
                                    if (existed && dest != target) copiedProjects++
                                } catch (c: ChecksumMismatchException) {
                                    checksumMismatches++
                                    errors.add(c.message ?: text.format(R.string.backup_error_verify, arrayOf(rel)))
                                }
                            }
                        }
                    }

                    name.startsWith("data/autosave/") && options.selectedCategories.contains(BackupCategory.AUTOSAVE) -> {
                        val rel = name.removePrefix("data/autosave/")
                        if (rel.isNotEmpty() && !entry.isDirectory) {
                            onProgress(index, expectedTotal, rel)
                            val target = File(File(filesDir, "autosave"), rel)
                            safeValidatePath(filesDir, target)
                            try {
                                writeEntryToFile(zip, target, replaceFile, expectedSha)
                                restoredAutosaves++
                            } catch (c: ChecksumMismatchException) {
                                checksumMismatches++
                                errors.add(c.message ?: text.format(R.string.backup_error_verify, arrayOf(rel)))
                            }
                        }
                    }

                    name.startsWith("data/autosave_history/") && options.selectedCategories.contains(BackupCategory.AUTOSAVE) -> {
                        val rel = name.removePrefix("data/autosave_history/")
                        if (rel.isNotEmpty() && !entry.isDirectory) {
                            onProgress(index, expectedTotal, rel)
                            val target = File(File(filesDir, "autosave_history"), rel)
                            safeValidatePath(filesDir, target)
                            if (rel == AUTOSAVE_HISTORY_META_FILE) {
                                runCatching {
                                    val incMeta = String(readEntryBytes(zip), Charsets.UTF_8)
                                    val curMeta = runCatching { if (target.isFile) target.readText() else null }.getOrNull()
                                    val merged = mergeAutosaveHistoryMeta(curMeta, incMeta)
                                    target.parentFile?.mkdirs()
                                    AtomicFiles.writeText(target, merged)
                                }.onFailure { errors.add(text.format(R.string.backup_error_restore_autosave_index, arrayOf(it.message ?: ""))) }
                            } else {
                                writeEntryToFile(zip, target, replaceFile, expectedSha)
                                if (rel.endsWith(".revp", ignoreCase = true)) {
                                    restoredAutosaveHistory++
                                }
                            }
                        }
                    }

                    name.startsWith("data/brushes/presets/") && options.selectedCategories.contains(BackupCategory.BRUSHES) -> {
                        val fileName = name.removePrefix("data/brushes/presets/")
                        if (fileName.isNotEmpty() && !entry.isDirectory) {
                            onProgress(index, expectedTotal, fileName)
                            val target = File(ResourceDirs.presets(filesDir), fileName)
                            safeValidatePath(filesDir, target)
                            val existed = target.exists()
                            val dest = resolveTarget(target, options.brushConflictResolution) { stem, index ->
                                if (index == 1) {
                                    text.format(R.string.backup_restore_copy_name, arrayOf(stem))
                                } else {
                                    text.format(R.string.backup_restore_copy_name_indexed, arrayOf<Any>(stem, index))
                                }
                            }
                            if (dest == null) {
                                skippedBrushes++
                            } else {
                                try {
                                    writeEntryToFile(zip, dest, replaceFile, expectedSha)
                                    restoredBrushes++
                                    if (existed && dest != target) copiedBrushes++
                                } catch (c: ChecksumMismatchException) {
                                    checksumMismatches++
                                    errors.add(c.message ?: text.format(R.string.backup_error_verify, arrayOf(fileName)))
                                }
                            }
                        }
                    }

                    name.startsWith("data/brushes/tips/") && options.selectedCategories.contains(BackupCategory.BRUSHES) -> {
                        val fileName = name.removePrefix("data/brushes/tips/")
                        if (fileName.isNotEmpty() && !entry.isDirectory) {
                            val target = File(ResourceDirs.tips(filesDir), fileName)
                            safeValidatePath(filesDir, target)
                            try {
                                writeEntryToFile(zip, target, replaceFile, expectedSha)
                            } catch (c: ChecksumMismatchException) {
                                checksumMismatches++
                                errors.add(c.message ?: text.format(R.string.backup_error_verify, arrayOf(fileName)))
                            }
                        }
                    }

                    name.startsWith("data/brushes/patterns/") && options.selectedCategories.contains(BackupCategory.BRUSHES) -> {
                        val fileName = name.removePrefix("data/brushes/patterns/")
                        if (fileName.isNotEmpty() && !entry.isDirectory) {
                            val target = File(ResourceDirs.patterns(filesDir), fileName)
                            safeValidatePath(filesDir, target)
                            try {
                                writeEntryToFile(zip, target, replaceFile, expectedSha)
                            } catch (c: ChecksumMismatchException) {
                                checksumMismatches++
                                errors.add(c.message ?: text.format(R.string.backup_error_verify, arrayOf(fileName)))
                            }
                        }
                    }

                    name.startsWith("data/brushes/thumbs/") && options.selectedCategories.contains(BackupCategory.BRUSHES) -> {
                        val fileName = name.removePrefix("data/brushes/thumbs/")
                        if (fileName.isNotEmpty() && !entry.isDirectory) {
                            val target = File(BrushBackupMerge.thumbsDir(filesDir), fileName)
                            safeValidatePath(filesDir, target)
                            try {
                                writeEntryToFile(zip, target, replaceFile, expectedSha)
                                restoredBrushThumbs++
                            } catch (c: ChecksumMismatchException) {
                                checksumMismatches++
                                errors.add(c.message ?: text.format(R.string.backup_error_verify, arrayOf(fileName)))
                            }
                        }
                    }

                    name == REFERENCE_META_ENTRY && options.selectedCategories.contains(BackupCategory.REFERENCES_FONTS) -> {
                        runCatching { pendingRefMetaJson = String(readEntryBytes(zip), Charsets.UTF_8) }
                            .onFailure { errors.add(text.format(R.string.backup_error_read_reference_meta, arrayOf(it.message ?: ""))) }
                    }

                    name == FONT_META_ENTRY && options.selectedCategories.contains(BackupCategory.REFERENCES_FONTS) -> {
                        runCatching { pendingFontMetaJson = String(readEntryBytes(zip), Charsets.UTF_8) }
                            .onFailure { errors.add(text.format(R.string.backup_error_read_fonts, arrayOf(it.message ?: ""))) }
                    }

                    name.startsWith("data/references/project_references/") && options.selectedCategories.contains(BackupCategory.REFERENCES_FONTS) -> {
                        val rel = name.removePrefix("data/references/project_references/")
                        if (rel.isNotEmpty() && !entry.isDirectory) {
                            onProgress(index, expectedTotal, rel)
                            val target = File(File(filesDir, "project_references"), rel)
                            safeValidatePath(filesDir, target)
                            writeEntryToFile(zip, target, replaceFile, expectedSha)
                            restoredReferences++
                        }
                    }

                    name.startsWith("data/references/ref_images/") && options.selectedCategories.contains(BackupCategory.REFERENCES_FONTS) -> {
                        val rel = name.removePrefix("data/references/ref_images/")
                        if (rel.isNotEmpty() && !entry.isDirectory) {
                            onProgress(index, expectedTotal, rel)
                            val target = File(File(filesDir, "ref_images"), rel)
                            safeValidatePath(filesDir, target)
                            writeEntryToFile(zip, target, replaceFile, expectedSha)
                            restoredReferences++
                        }
                    }

                    (name.startsWith("data/fonts/") || name.startsWith("data/custom_fonts/")) &&
                        options.selectedCategories.contains(BackupCategory.REFERENCES_FONTS) -> {
                        val fileName = if (name.startsWith("data/fonts/")) {
                            name.removePrefix("data/fonts/")
                        } else {
                            name.removePrefix("data/custom_fonts/")
                        }
                        if (fileName.isNotEmpty() && !entry.isDirectory) {
                            onProgress(index, expectedTotal, fileName)
                            val target = File(File(filesDir, "custom_fonts"), fileName)
                            safeValidatePath(filesDir, target)
                            writeEntryToFile(zip, target, replaceFile, expectedSha)
                            restoredFonts++
                        }
                    }

                    name.startsWith("data/3d_models/") && options.selectedCategories.contains(BackupCategory.REFERENCES_FONTS) -> {
                        val rel = name.removePrefix("data/3d_models/")
                        if (rel.isNotEmpty() && !entry.isDirectory) {
                            onProgress(index, expectedTotal, rel)
                            val target = File(File(filesDir, "3d_models"), rel)
                            safeValidatePath(filesDir, target)
                            try {
                                writeEntryToFile(zip, target, replaceFile, expectedSha)
                                restored3dModels++
                            } catch (c: ChecksumMismatchException) {
                                checksumMismatches++
                                errors.add(c.message ?: text.format(R.string.backup_error_verify, arrayOf(rel)))
                            }
                        }
                    }

                    name.startsWith("data/timelapse/") && options.selectedCategories.contains(BackupCategory.TIMELAPSE) -> {
                        val rel = name.removePrefix("data/timelapse/")
                        if (rel.isNotEmpty() && !entry.isDirectory) {
                            onProgress(index, expectedTotal, rel)
                            val target = File(File(filesDir, "timelapse"), rel)
                            safeValidatePath(filesDir, target)
                            writeEntryToFile(zip, target, replaceFile, expectedSha)
                            restoredTimelapseFrames++
                        }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        prefApplier?.invoke(pendingPrefsJson, pendingPalettesJson, pendingShortcutsJson)

        // 合并创作统计
        pendingCreationStatsJson?.let { incStats ->
            runCatching {
                val statsFile = File(filesDir, "creation_stats.json")
                val existing = runCatching { if (statsFile.isFile) statsFile.readText(Charsets.UTF_8) else null }.getOrNull()
                val merged = BackupDataMerge.mergeCreationStatsJson(existing, incStats)
                AtomicFiles.writeText(statsFile, merged)
                restoredCreationStats = true
            }.onFailure { errors.add(text.format(R.string.backup_error_restore_stats, arrayOf(it.message ?: ""))) }
        }

        // 解析画布创建偏好并转交 extraApplier
        var parsedIgnoreLarge: Boolean? = null
        var parsedCustomCanvasPresets: String? = null
        pendingCreatePrefsJson?.let { raw ->
            runCatching {
                val obj = JSONObject(raw)
                if (obj.has("ignore_large_canvas_warning")) {
                    parsedIgnoreLarge = obj.getBoolean("ignore_large_canvas_warning")
                }
                if (obj.has("presets_json")) {
                    parsedCustomCanvasPresets = obj.getString("presets_json")
                }
            }.onFailure { errors.add(text.format(R.string.backup_error_parse_canvas_presets, arrayOf(it.message ?: ""))) }
        }
        if (pendingFontMetaJson != null || parsedIgnoreLarge != null || parsedCustomCanvasPresets != null || pendingRefMetaJson != null) {
            runCatching {
                extraApplier?.invoke(
                    ExtraRestorePayload(
                        fontsMetaJson = pendingFontMetaJson,
                        createIgnoreLargeCanvasWarning = parsedIgnoreLarge,
                        customCanvasPresetsJson = parsedCustomCanvasPresets,
                        referenceMetadataJson = pendingRefMetaJson,
                    ),
                )
            }.onFailure { errors.add(text.format(R.string.backup_error_restore_extra, arrayOf(it.message ?: ""))) }
        }

        // 预设文件落盘后合并 identity 与 overrides.json
        var restoredIdentities = 0
        var skippedIdentities = 0
        pendingIdentityJson?.let { json ->
            runCatching {
                val file = BrushBackupMerge.identityFile(filesDir)
                val presetDir = ResourceDirs.presets(filesDir)
                val merge = BrushBackupMerge.mergeIdentity(
                    runCatching { if (file.isFile) file.readText() else null }.getOrNull(),
                    json,
                ) { name, ext -> File(presetDir, "$name.$ext").isFile }
                if (merge.added > 0) AtomicFiles.writeText(file, merge.json)
                restoredIdentities = merge.added
                skippedIdentities = merge.skipped
            }.onFailure { errors.add(text.format(R.string.backup_error_restore_brush_ids, arrayOf(it.message ?: ""))) }
        }
        pendingOverridesJson?.let { json ->
            runCatching {
                val file = BrushBackupMerge.overridesFile(filesDir)
                val existing = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
                val overwriteOverrides = options.brushConflictResolution == ConflictResolution.OVERWRITE
                val (mergedJson, count) = BrushBackupMerge.mergeOverridesJson(existing, json, overwriteOverrides)
                if (count > 0) AtomicFiles.writeText(file, mergedJson)
                restoredBrushOverrides = count
            }.onFailure { errors.add(text.format(R.string.backup_error_restore_brush_overrides, arrayOf(it.message ?: ""))) }
        }
        var restoredGroups = false
        pendingGroupsJson?.let { json ->
            runCatching {
                groupsApplier?.invoke(json)
                restoredGroups = groupsApplier != null
            }.onFailure { errors.add(text.format(R.string.backup_error_restore_brush_groups, arrayOf(it.message ?: ""))) }
        }

        return RestoreOutcome(
            restoredProjects = restoredProjects,
            restoredAutosaves = restoredAutosaves,
            restoredAutosaveHistory = restoredAutosaveHistory,
            restoredBrushes = restoredBrushes,
            restoredBrushThumbs = restoredBrushThumbs,
            restoredBrushOverrides = restoredBrushOverrides,
            restoredPalettes = restoredPalettes,
            restoredPreferences = restoredPreferences,
            restoredShortcuts = restoredShortcuts,
            restoredReferences = restoredReferences,
            restoredFonts = restoredFonts,
            restored3dModels = restored3dModels,
            restoredTimelapseFrames = restoredTimelapseFrames,
            restoredCustomBg = restoredCustomBg,
            restoredCustomIcons = restoredCustomIcons,
            restoredCreationStats = restoredCreationStats,
            restoredBrushIdentities = restoredIdentities,
            skippedBrushIdentities = skippedIdentities,
            restoredBrushGroups = restoredGroups,
            skippedProjects = skippedProjects,
            skippedBrushes = skippedBrushes,
            copiedProjects = copiedProjects,
            copiedBrushes = copiedBrushes,
            checksumMismatches = checksumMismatches,
            errors = errors,
        )
    }

    private fun expectedRestoreCount(m: BackupManifest, selected: Set<BackupCategory>): Int {
        var total = 0
        if (BackupCategory.PROJECTS in selected) total += m.projects.size
        if (BackupCategory.AUTOSAVE in selected) total += m.autosaves.size + m.autosaveHistoryCount
        if (BackupCategory.BRUSHES in selected) {
            total += m.brushPresets.size + m.brushTips.size + m.brushPatterns.size + m.brushThumbsCount
        }
        if (BackupCategory.PALETTES in selected) total += 1
        if (BackupCategory.SETTINGS_LAYOUT in selected) total += 1
        if (BackupCategory.SHORTCUTS_STYLUS in selected) total += 1
        if (BackupCategory.REFERENCES_FONTS in selected) total += m.referencesCount + m.fontsCount + m.models3dCount
        if (BackupCategory.TIMELAPSE in selected) total += m.timelapseFramesCount
        return total
    }

    private fun mergeAutosaveHistoryMeta(existingJson: String?, incomingJson: String): String {
        val localArr = runCatching { JSONArray(existingJson ?: "[]") }.getOrDefault(JSONArray())
        val incArr = runCatching { JSONArray(incomingJson) }.getOrDefault(JSONArray())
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

    fun resolveTarget(
        target: File,
        resolution: ConflictResolution,
        copyName: (stem: String, index: Int) -> String = { stem, index ->
            if (index == 1) "$stem (Restored)" else "$stem (Restored $index)"
        },
    ): File? {
        if (!target.exists()) return target
        return when (resolution) {
            ConflictResolution.OVERWRITE -> target
            ConflictResolution.SKIP_EXISTING -> null
            ConflictResolution.KEEP_BOTH_COPY -> {
                val dir = target.parentFile ?: return target
                val name = target.name
                val dot = name.lastIndexOf('.')
                val stem = if (dot > 0) name.substring(0, dot) else name
                val ext = if (dot > 0) name.substring(dot) else ""
                var copy = File(dir, copyName(stem, 1) + ext)
                var counter = 2
                while (copy.exists()) {
                    copy = File(dir, copyName(stem, counter) + ext)
                    counter++
                }
                copy
            }
        }
    }

    fun safeValidatePath(baseDir: File, target: File) {
        val baseCanonical = baseDir.canonicalPath
        val targetCanonical = target.canonicalPath
        if (!targetCanonical.startsWith(baseCanonical + File.separator) && targetCanonical != baseCanonical) {
            throw SecurityException("Illegal backup extraction path: $targetCanonical")
        }
    }

    /** 兼容扫描真实路径 `custom_fonts/` 及历史误写路径 `fonts/`，避免遗漏用户已导入字体。 */
    private fun scanFontsFiles(filesDir: File): List<File> {
        val customFonts = scanFiles(File(filesDir, "custom_fonts"))
        val legacyFonts = scanFiles(File(filesDir, "fonts"))
        if (legacyFonts.isEmpty()) return customFonts
        val seen = customFonts.mapTo(HashSet()) { it.name }
        return customFonts + legacyFonts.filter { seen.add(it.name) }
    }

    private fun scanFiles(dir: File, filter: (File) -> Boolean = { true }): List<File> {
        if (!dir.isDirectory) return emptyList()
        return dir.walkTopDown().filter { it.isFile && filter(it) }.toList()
    }

    private fun writeFileToZip(zip: ZipOutputStream, entryName: String, file: File, expected: String? = null) {
        zip.putNextEntry(ZipEntry(entryName))
        // A background export may overlap a save. Verify the actual bytes against the manifest.
        val digest = expected?.let { MessageDigest.getInstance("SHA-256") }
        FileInputStream(file).use { input ->
            val source = if (digest == null) input else DigestInputStream(input, digest)
            source.copyTo(zip, 32 * 1024)
        }
        zip.closeEntry()
        if (digest != null && digest.digest().joinToString("") { "%02x".format(it) } != expected) {
            throw IOException("File changed during backup: ${file.name}")
        }
    }

    private class ChecksumMismatchException(message: String) : IOException(message)

    private fun writeEntryToFile(
        zip: ZipInputStream,
        target: File,
        replaceFile: (File, File) -> Unit,
        expectedSha256: String? = null,
    ) {
        val parent = target.absoluteFile.parentFile ?: throw IOException("Backup target has no parent directory")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create backup restore directory: $parent")
        if (target.isDirectory) throw IOException("Backup target is a directory: $target")
        val staged = File.createTempFile(".restore-", ".tmp", parent)
        try {
            val digest = if (!expectedSha256.isNullOrBlank()) MessageDigest.getInstance("SHA-256") else null
            FileOutputStream(staged).use { output ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = zip.read(buf)
                    if (n == -1) break
                    output.write(buf, 0, n)
                    digest?.update(buf, 0, n)
                }
                // 必须读完并完成 ZIP CRC 校验后才提交；中途损坏/空间不足不得截断原文件。
                zip.closeEntry()
                output.flush()
                output.fd.sync()
            }
            if (digest != null && !expectedSha256.isNullOrBlank()) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(expectedSha256, ignoreCase = true)) {
                    throw ChecksumMismatchException("File integrity check failed (${target.name})")
                }
            }
            replaceFile(staged, target)
        } finally {
            staged.delete()
        }
    }

    private fun readEntryBytes(zip: ZipInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        zip.copyTo(out, 16 * 1024)
        return out.toByteArray()
    }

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

    /** 备份 JSON → 要写入的键值（不碰 Android；单测直接用）。 */
    fun decodePreferences(
        jsonStr: String,
        excludeDeviceCalibration: Boolean = false,
        existingString: (String) -> String?,
    ): Map<String, Any> {
        val obj = JSONObject(jsonStr)
        val out = LinkedHashMap<String, Any>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key in EXCLUDED_PREF_KEYS) continue
            if (excludeDeviceCalibration && BackupPreferenceKeys.isDeviceLocalCalibration(key)) continue
            val item = obj.getJSONObject(key)
            when (item.optString("t")) {
                "bool" -> out[key] = item.getBoolean("v")
                "int" -> out[key] = item.getInt("v")
                "long" -> out[key] = item.getLong("v")
                "float" -> out[key] = item.getDouble("v").toFloat()
                "str" -> out[key] = item.getString("v").let { v ->
                    // 常用/最近/快捷栏（按 id）并集而不是覆盖，免得冲掉本机刚整理的
                    if (BrushBackupMerge.isMainIdKey(key)) {
                        BrushBackupMerge.mergeIdsValue(key, existingString(key), v)
                    } else {
                        // 旧备份里的分类选择可能还是中文显示名
                        BrushGroupIdMigration.canonicalizeMainValue(key, v)
                    }
                }
            }
        }
        return out
    }

    fun restorePreferences(
        prefs: SharedPreferences,
        jsonStr: String,
        excludeDeviceCalibration: Boolean = false,
    ) {
        val editor = prefs.edit()
        val decoded = decodePreferences(
            jsonStr = jsonStr,
            existingString = { k -> runCatching { prefs.getString(k, null) }.getOrNull() },
            excludeDeviceCalibration = excludeDeviceCalibration,
        )
        for ((key, v) in decoded) {
            when (v) {
                is Boolean -> editor.putBoolean(key, v)
                is Int -> editor.putInt(key, v)
                is Long -> editor.putLong(key, v)
                is Float -> editor.putFloat(key, v)
                is String -> editor.putString(key, v)
            }
        }
        editor.commit()
    }

    fun restorePalettes(
        prefs: SharedPreferences,
        jsonStr: String,
        overwriteExisting: Boolean = false,
    ) {
        val obj = JSONObject(jsonStr)
        val editor = prefs.edit()
        if (obj.has("userPalettes")) {
            val incoming = obj.getString("userPalettes")
            val existing = runCatching { prefs.getString("userPalettes", null) }.getOrNull()
            val merged = BackupDataMerge.mergePalettesJson(existing, incoming, overwriteExisting)
            editor.putString("userPalettes", merged)
        }
        if (obj.has("recentColors")) {
            val incomingRecent = obj.getString("recentColors")
            if (overwriteExisting) {
                editor.putString("recentColors", incomingRecent)
            } else {
                val existingRecent = runCatching { prefs.getString("recentColors", null) }.getOrNull()
                if (existingRecent.isNullOrBlank()) {
                    editor.putString("recentColors", incomingRecent)
                } else if (incomingRecent.isNotBlank()) {
                    val combined = (existingRecent.split(',') + incomingRecent.split(','))
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .take(32)
                        .joinToString(",")
                    editor.putString("recentColors", combined)
                }
            }
        }
        editor.commit()
    }

    fun restoreShortcuts(
        prefs: SharedPreferences,
        jsonStr: String,
        excludeDeviceCalibration: Boolean = false,
    ) {
        val obj = JSONObject(jsonStr)
        val editor = prefs.edit()
        if (obj.has("shortcut_bindings")) {
            editor.putString("shortcut_bindings", obj.getString("shortcut_bindings"))
        }
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key == "shortcut_bindings" || key in EXCLUDED_PREF_KEYS) continue
            if (excludeDeviceCalibration && BackupPreferenceKeys.isDeviceLocalCalibration(key)) continue
            val item = obj.optJSONObject(key) ?: continue
            when (item.optString("t")) {
                "bool" -> editor.putBoolean(key, item.getBoolean("v"))
                "int" -> editor.putInt(key, item.getInt("v"))
                "long" -> editor.putLong(key, item.getLong("v"))
                "float" -> editor.putFloat(key, item.getDouble("v").toFloat())
                "str" -> editor.putString(key, item.getString("v"))
            }
        }
        editor.commit()
    }

    private fun encodeManifest(m: BackupManifest): String {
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

    private fun decodeManifest(jsonStr: String): BackupManifest {
        val root = JSONObject(jsonStr)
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

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            var n: Int
            while (input.read(buf).also { n = it } != -1) {
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
