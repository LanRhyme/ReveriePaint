/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.core.brushstore.BrushMetadata
import com.reverie.paint.core.brushstore.BrushOverrideStore
import com.reverie.paint.core.brushstore.PortableStampExport
import com.reverie.paint.core.brushstore.PresetReadback
import com.reverie.paint.core.brushstore.ResourceDirs
import com.reverie.paint.core.brushstore.ReverieBrushArchive
import com.reverie.paint.model.BrushInputProfile
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Freeze membership when the user opens the dialog, independent of subsequent searches or selections. */
internal data class BrushExportSelection(
    val group: String, val presets: List<BrushPresetInfo>, val single: Boolean = false,
) {
    companion object {
        fun single(preset: BrushPresetInfo) = BrushExportSelection(preset.group, listOf(preset), single = true)

        fun fromGroup(
            group: String,
            presets: List<BrushPresetInfo>,
            favorites: Set<String>,
            recent: List<String>,
        ): BrushExportSelection {
            val members = when (group) {
                BrushGroupIds.ALL -> presets
                BrushGroupIds.FAVORITE -> presets.filter { it.id in favorites }
                BrushGroupIds.RECENT -> {
                    val byId = presets.associateBy { it.id }
                    recent.distinct().mapNotNull(byId::get)
                }
                else -> presets.filter { it.group == group }
            }
            return BrushExportSelection(group, members)
        }
    }
}

internal fun PaintViewModel.brushExportSelection(group: String) =
    BrushExportSelection.fromGroup(group, brushPresets, favoriteBrushIds, recentBrushIds)

internal data class BrushExportOptions(
    val title: String,
    val author: String = "",
    val description: String = "",
    val singleFile: Boolean = false,
    val native: Boolean = false,
    val profiles: Map<String, BrushInputProfile> = emptyMap(),
)

/** A null destination opens the system share sheet. File creation, packing and copying stay off the main thread. */
internal fun PaintViewModel.exportBrushes(
    context: Context,
    selection: BrushExportSelection,
    options: BrushExportOptions,
    destination: Uri? = null,
    onComplete: (Boolean) -> Unit = {},
) {
    val app = context.applicationContext
    val cache = File(app.cacheDir, "export_bundles")
    val jobDir = File(cache, UUID.randomUUID().toString())
    viewModelScope.launch {
        val success = try {
            val frozen = if (options.native) {
                options.copy(profiles = selection.presets.mapNotNull { preset ->
                    brushInputProfiles[preset.id]?.let { preset.id to it }
                }.toMap())
            } else options
            val output = withContext(Dispatchers.IO) {
                val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
                cache.listFiles()?.filter { it.isDirectory && it.lastModified() < cutoff }
                    ?.forEach { it.deleteRecursively() }
                val file = packBrushes(selection, frozen, app.filesDir, jobDir, BrushExportSource.assetReader(app))
                if (destination != null) {
                    checkNotNull(app.contentResolver.openOutputStream(destination, "wt")).use { out ->
                        file.inputStream().use { it.copyTo(out) }
                    }
                }
                file
            }
            if (destination == null) {
                val type = when (output.extension.lowercase()) {
                    ReverieBrushArchive.EXT -> ReverieBrushArchive.MIME
                    "kpp" -> "application/x-krita-paintoppreset"
                    "myb" -> "application/octet-stream"
                    else -> KritaBundleManager.MIME_TYPE
                }
                val label = if (options.singleFile) R.string.brush_share_title else R.string.brush_share_group_title
                KritaBundleManager.shareFile(context, output, type, app.getString(label, options.title))
            } else {
                Toast.makeText(app, R.string.brush_export_saved, Toast.LENGTH_SHORT).show()
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("ReveriePaint", "Brush export failed", e)
            false
        }
        if (!success) {
            val message = if (options.singleFile) app.getString(R.string.brush_share_failed, options.title)
                else app.getString(R.string.brush_export_group_failed)
            Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
        }
        onComplete(success)
        // Shared files must remain available for the recipient after the chooser opens.
        if (!success || destination != null) withContext(Dispatchers.IO) { jobDir.deleteRecursively() }
    }
}

internal fun packBrushes(
    selection: BrushExportSelection,
    options: BrushExportOptions,
    filesDir: File,
    outputDir: File,
    assets: (String) -> ByteArray?,
): File {
    val presets = selection.presets
    require(presets.isNotEmpty() && (!options.singleFile || presets.size == 1))
    val staging = File(outputDir, "staging")
    val tips = linkedMapOf<String, File>()
    val patterns = linkedMapOf<String, File>()
    val portable = if (options.native) PortableStampExport(staging, tips, patterns) else null
    val previews = linkedMapOf<String, File>()
    val presetDir = ResourceDirs.presets(filesDir)
    val metadata = linkedMapOf<String, BrushMetadata>()
    try {
        val files = presets.map { preset ->
            val name = preset.name
            require(name.isNotBlank() && '/' !in name && '\\' !in name)
            val exp = checkNotNull(BrushExportSource.effective(preset.id, presetDir, assets))
            metadata[name] = BrushMetadata.forPreset(preset)
            if (exp.ext == "myb") {
                val preview = File(presetDir, "${name}_prev.png")
                if (preview.isFile) previews[name] = preview
            }
            val tipNames = exp.tipNames
            for (tip in tipNames) {
                if (tip in tips) continue
                BrushExportSource.tipFile(tip, staging, ResourceDirs.tips(filesDir), assets)?.let { tips[tip] = it }
            }
            val textures = BrushExportSource.patternFiles(exp, staging, ResourceDirs.patterns(filesDir), assets)
            for (texture in textures) patterns[texture.name] = texture
            val file = BrushExportSource.stage(name, exp, staging)
            portable?.track(preset.id, file, tipNames, textures)
            name to file
        }
        // Raw KPP/MYB has no place for the app's per-preset fields.
        val single = presets.singleOrNull()?.takeIf { options.singleFile }
        val hasCredits = single != null && !single.isBuiltIn &&
            (metadata.getValue(single.name).isAuthorLocked ||
                BrushOverrideStore.get(single.id).controls.keys.any { it in PresetReadback.METADATA_KEYS })
        if (!options.native && single != null && !hasCredits &&
            tips.isEmpty() && patterns.isEmpty() && previews.isEmpty()
        ) {
            val file = files.single().second
            return file.copyTo(File(outputDir, file.name))
        }
        return KritaBundleManager.exportBundle(
            bundleName = options.title,
            reverieManifest = if (portable != null) {
                val ids = files.zip(presets).associate { (file, preset) ->
                    "paintoppresets/${file.second.name}" to preset.id
                }
                ReverieBrushArchive.encode(ids, options.profiles, portable.restore())
            } else null,
            groupName = selection.group,
            presets = files,
            tipAssets = tips.values.toList(),
            patternAssets = patterns.values.toList(),
            myPaintPreviews = previews,
            customOutDir = outputDir,
            author = options.author,
            description = options.description.ifBlank {
                single?.let { metadata.getValue(it.name).description }.orEmpty()
            },
            presetMetadata = metadata,
            presetGroups = presets.associate { it.name to it.group },
        )
    } finally {
        staging.deleteRecursively()
    }
}
