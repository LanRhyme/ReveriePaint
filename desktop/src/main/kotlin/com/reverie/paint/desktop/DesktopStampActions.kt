// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.StudioStamps
import com.reverie.paint.studio.chooseStamp
import com.reverie.paint.studio.resources.*
import java.io.File

internal fun DesktopController.importStampBundles(title: String, dropped: List<File>? = null) {
    if (state.busy || choosing || modal != null || (dropped != null && !canImportGallery)) return
    val existing = state.stamps.items
    val capacity = StudioStamps.MAX_STAMPS - existing.size
    if (capacity <= 0) {
        session.error = SessionError(Res.string.stamps_limit)
        return
    }
    val library = DesktopStampBundle(prefs.brushAssets, prefs.stampStore)
    fun read(files: List<File>): () -> Unit {
        val staged = library.read(files, capacity)
        val publish = staged.commit(prefs.brushAssets, prefs.stampStore, existing)
        return {
            publish(state)
            state.chooseStamp(state.stamps.selectedId)
            modal = Modal.StampBundleReport(staged.batch.entries.size)
        }
    }
    val unsupported = Res.string.stamp_bundle_unsupported
    if (dropped == null) {
        importAssets(title, listOf(ReverieBrushManifest.EXT), ::read, unsupported) { it() }
    } else {
        transferAsset({ read(dropped) }, unsupported) { it() }
    }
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
