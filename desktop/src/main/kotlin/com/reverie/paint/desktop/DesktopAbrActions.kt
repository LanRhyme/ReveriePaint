// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.chooseStamp
import com.reverie.paint.studio.resources.*

private fun DesktopController.abrChanged() {
    session.error = SessionError(Res.string.file_error, description = Res.string.abr_picker_changed)
}

/** Runs on the asset worker. Only the returned action can touch the composition. */
internal fun DesktopController.stageAbrImport(
    existing: List<StudioStamp>, selected: Set<Int>? = null, inspect: () -> DesktopAbrCatalog,
): () -> Unit {
    try {
        val catalog = inspect()
        if (selected == null && catalog.needsPicker) return { modal = Modal.AbrPicker(catalog, existing) }
        val abr = catalog.prepare(selected)
        val publish = abr.commit(prefs.brushAssets, prefs.stampStore, existing)
        val count = abr.batch.entries.size
        return {
            publish(state)
            state.chooseStamp(state.stamps.selectedId)
            modal = Modal.BrushReport(count, count, abr.skipped, portable = true)
        }
    } catch (failure: FileFailure) {
        if (failure.issue != FileError.CHANGED) throw failure
        return { abrChanged() }
    }
}

internal fun DesktopController.finishAbrImport(dialog: Modal.AbrPicker, selected: Set<Int>?) {
    if (modal !== dialog || choosing || state.busy) return
    modal = null
    if (selected == null) return
    if (dialog.existing != state.stamps.items) return abrChanged()
    val snapshot = selected.toSet()
    transferAsset(
        { stageAbrImport(dialog.existing, snapshot) { dialog.catalog } },
        unsupported = Res.string.abr_unavailable,
    ) { publish -> publish() }
}
