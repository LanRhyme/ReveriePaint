// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import com.reverie.paint.desktop.core.ReverieCoreBridge
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.fileIO
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.studio.BrushTransfer
import com.reverie.paint.studio.PortableBrush
import com.reverie.paint.studio.home.ExternalBrushImportContent
import com.reverie.paint.studio.resources.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTheme

internal fun splitHomeDrop(files: List<File>) =
    files.partition { it.extension.lowercase() in brushImportFormats }

internal enum class BrushDropFormat { Abr, StampBundle, Library }

internal class BrushDropGroup(val format: BrushDropFormat, val files: List<File>)

/** Run off the UI thread. Krita and portable stamps both use .revquill, with different preset records. */
internal fun groupDroppedBrushes(files: List<File>, krita: Boolean): List<BrushDropGroup> =
    files.groupBy { file ->
        when {
            !krita && file.extension.equals("abr", true) -> BrushDropFormat.Abr
            !krita && file.extension.lowercase() in portableBrushFormats -> BrushDropFormat.StampBundle
            file.extension.equals(ReverieBrushManifest.EXT, true) && file.hasStampRecords() ->
                BrushDropFormat.StampBundle
            else -> BrushDropFormat.Library
        }
    }.map { (format, batch) -> BrushDropGroup(format, batch) }

/** Read only the bounded manifest to choose a prompt. Import still reopens and validates the entire package. */
private fun File.hasStampRecords(): Boolean = try {
    fileIO(FileError.DAMAGED) {
        if (!Files.isRegularFile(toPath(), NOFOLLOW_LINKS)) return@fileIO false
        DesktopBrushArchive.open(this) { source ->
            val settings = ReverieBrushManifest.decode(source.bytes(ReverieBrushManifest.PATH))
            settings.keys().asSequence().any { settings.optJSONObject(it)?.has("stamp") == true }
        }
    }
} catch (_: IOException) {
    // Leave unreadable files with the regular reader so it can report the original error on confirmation.
    false
}

internal fun recommendedBrushGroup(files: List<File>): String {
    val file = files.singleOrNull() ?: return BrushGroupIds.IMPORTED
    if (file.extension.lowercase() !in setOf("bundle", "zip", "abr", ReverieBrushManifest.EXT)) {
        return BrushGroupIds.IMPORTED
    }
    val name = file.nameWithoutExtension.removeSuffix(".bundle").removeSuffix(".zip").trim()
    return name.takeIf { BrushCatalog.validName(it) && it !in BrushGroupIds.PINNED } ?: BrushGroupIds.IMPORTED
}

internal class DroppedBrushBatch(val transfer: BrushTransfer, val factory: List<String>)

/** Validate every source before making any additions to the live brush catalog. */
internal fun readDroppedBrushes(
    files: List<File>, group: String, assets: DesktopBrushAssets, capacity: Int,
): DroppedBrushBatch {
    if (files.size !in 1..capacity || !BrushCatalog.validName(group)) fail(FileError.LIMIT)
    val factory = try {
        ReverieCoreBridge.presetNames
    } catch (missing: LinkageError) {
        throw IOException(missing)
    }
    if (factory.isEmpty()) fail(FileError.BRUSH_LIBRARY)
    val exchange = DesktopBrushExchange(assets)
    val entries = mutableListOf<PortableBrush>()
    val tips = mutableMapOf<String, String>()
    val patterns = mutableMapOf<String, String>()
    var approximate = 0
    var skipped = 0
    for (file in files) {
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) fail(FileError.DAMAGED)
        val version = FileVersion.observe(file)
        val pack = exchange.read(file, capacity - entries.size)
        version.checkCurrent()
        pack.brushes.mapTo(entries) { it.copy(group = group) }
        tips.putAll(pack.tips)
        patterns.putAll(pack.patterns)
        approximate += pack.approximate
        skipped += pack.skipped
    }
    return DroppedBrushBatch(BrushTransfer(entries, tips, patterns, approximate, skipped), factory)
}

@Composable
internal fun DroppedBrushDialog(
    files: List<File>, catalog: BrushCatalog, dismiss: () -> Unit, onImport: (String, String) -> Unit,
) {
    val names = remember(files) { files.map { it.name } }
    val recommended = remember(files) { recommendedBrushGroup(files) }
    val defaultName = stringResource(Res.string.brush_import_dialog_default_group)
    val groups = remember(catalog, recommended, defaultName) {
        buildSet {
            add(recommended)
            add(BrushGroupIds.IMPORTED)
            addAll(catalog.folders.values.filterNot { it == defaultName || it in BrushGroupIds.PINNED })
            addAll(catalog.assignments.values.filter { it in BrushGroupIds.CATEGORIES })
            addAll(BrushGroupIds.CATEGORIES)
        }.toList()
    }
    val success = if (files.size == 1) {
        stringResource(Res.string.toast_brush_import_success_single, files.first().nameWithoutExtension)
    } else stringResource(Res.string.toast_brush_import_success_multiple, files.size)
    RevoDialogSurface(dismiss, maxWidth = 360.dp, containerColor = RevoTheme.colors.panel) {
        ExternalBrushImportContent(names, groups, recommended, dismiss) { target ->
            // Desktop gives each custom folder its own stable ID, independently of its initial display name.
            onImport(if (target == BrushGroupIds.IMPORTED) defaultName else target, success)
        }
    }
}
