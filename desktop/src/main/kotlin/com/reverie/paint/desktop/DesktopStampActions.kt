// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.StudioStamps
import com.reverie.paint.studio.chooseStamp
import com.reverie.paint.studio.rememberPresetEdits
import com.reverie.paint.studio.resources.*
import java.io.File

internal fun DesktopController.exportStampPipe(title: String, stamp: StudioStamp) {
    val pipe = stamp.pipe ?: return
    if (stamp !in state.stamps.items) return stampsChanged()
    val base = BrushBundleArchive.fileName(stamp.name).removeSuffix(".bundle")
    assetFile(
        title, listOf("gih"), save = true, suggestedName = "$base.gih",
        transfer = { prefs.brushAssets.tips.writePipe(it, pipe) },
    ) {}
}

internal fun DesktopController.importStampBundles(
    title: String, dropped: List<File>? = null, libraryPicker: Boolean = false,
) {
    if (state.busy || choosing || modal != null || (dropped != null && !canImportGallery)) return
    val existing = state.stamps.items
    val capacity = StudioStamps.MAX_STAMPS - existing.size
    if (capacity <= 0) {
        session.error = SessionError(Res.string.stamps_limit)
        return
    }
    val library = DesktopStampBundle(prefs.brushAssets, prefs.stampStore)
    fun read(files: List<File>) = stageStampImport(existing, offerSubset = dropped == null) {
        if (libraryPicker && files.single().extension.equals("abr", true)) {
            DesktopAbrCatalog.inspect(files, existing.map { it.name })
        } else library.inspect(files, capacity)
    }
    val unsupported = Res.string.stamp_bundle_unsupported
    if (libraryPicker) {
        assetFile(
            title, portableBrushFormats + "abr", save = false, transfer = { read(listOf(it)) },
            unsupported = Res.string.brush_archive_unsupported,
        ) { it() }
    } else if (dropped == null) {
        importAssets(title, portableBrushFormats, ::read, unsupported) { it() }
    } else {
        transferAsset({ read(dropped) }, unsupported) { it() }
    }
}

private fun DesktopController.stampsChanged() {
    session.error = SessionError(Res.string.file_error, description = Res.string.abr_picker_changed)
}

/** Runs on the asset worker. Only the returned action can touch the composition. */
internal fun DesktopController.stageStampImport(
    existing: List<StudioStamp>, offerSubset: Boolean, selected: Set<Int>? = null,
    inspect: () -> DesktopStampCatalog,
): () -> Unit {
    try {
        val catalog = inspect()
        // A drop already has an explicit import confirmation. The workbench can choose from small packs too.
        if (selected == null && (catalog.needsPicker || offerSubset && catalog.choices.size > 1)) {
            return { modal = Modal.StampPicker(catalog, existing) }
        }
        val prepared = catalog.prepare(selected)
        val publish = prepared.commit(prefs.brushAssets, prefs.stampStore, existing)
        val count = prepared.batch.entries.size
        return {
            state.rememberPresetEdits()
            publish(state)
            state.chooseStamp(state.stamps.selectedId)
            modal = when (catalog) {
                is DesktopAbrCatalog -> Modal.BrushReport(count, count, prepared.skipped, portable = true)
                is DesktopBundleCatalog -> Modal.StampBundleReport(count, prepared.approximate, prepared.skipped)
            }
        }
    } catch (failure: FileFailure) {
        if (failure.issue != FileError.CHANGED) throw failure
        return { stampsChanged() }
    }
}

internal fun DesktopController.finishStampImport(dialog: Modal.StampPicker, selected: Set<Int>?) {
    if (modal !== dialog || choosing || state.busy) return
    modal = null
    if (selected == null) return
    if (dialog.existing != state.stamps.items) return stampsChanged()
    val snapshot = selected.toSet()
    transferAsset(
        { stageStampImport(dialog.existing, offerSubset = false, selected = snapshot) { dialog.catalog } },
        unsupported = when (dialog.catalog) {
            is DesktopAbrCatalog -> Res.string.abr_unavailable
            is DesktopBundleCatalog -> Res.string.stamp_bundle_unsupported
        },
    ) { publish -> publish() }
}

internal fun DesktopController.removeStamps(selected: List<StudioStamp>) {
    if (state.busy || choosing || modal != null || selected.isEmpty()) return
    val library = state.stamps
    val existing = library.items
    val active = library.customId
    val ids = selected.mapTo(mutableSetOf()) { it.id }
    if (selected.size != ids.size || !existing.containsAll(selected)) {
        session.error = SessionError(Res.string.file_error, description = Res.string.stamp_remove_failed)
        return
    }
    transferAsset(
        { prefs.stampStore.commitRemoval(existing, ids, active) },
        failureMessage = Res.string.stamp_remove_failed,
    ) { publish -> publish(library) }
}

internal fun DesktopController.exportStampBundle(title: String, fallback: String, selected: List<StudioStamp>) {
    if (state.busy || choosing || modal != null || selected.isEmpty()) return
    val stamps = selected.toList()
    if (!state.stamps.items.containsAll(stamps)) {
        session.error = SessionError(Res.string.tip_missing)
        return
    }
    val group = stamps.singleOrNull()?.name ?: fallback
    val library = DesktopStampBundle(prefs.brushAssets, prefs.stampStore)
    val tips = state.presets.customMaskTips
    val patterns = state.presets.customPatterns
    assetFile(
        title, listOf(ReverieBrushManifest.EXT), save = true,
        suggestedName = BrushBundleArchive.fileName(group, native = true),
        transfer = { file ->
            try {
                library.write(file, group, stamps, tips, patterns)
                true
            } catch (failure: FileFailure) {
                if (failure.issue != FileError.FEATURES) throw failure
                false
            }
        },
    ) { ok ->
        if (!ok) session.error = SessionError(Res.string.file_error, description = Res.string.stamp_bundle_missing)
    }
}
