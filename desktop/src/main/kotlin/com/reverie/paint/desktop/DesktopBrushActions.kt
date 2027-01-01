// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.studio.resources.*
import java.awt.EventQueue

internal val brushImportFormats = listOf(ReverieBrushManifest.EXT, "bundle", "zip", "kpp", "myb", "abr")

internal fun DesktopController.installBrushExchange() {
    val exchange = DesktopBrushExchange(prefs.brushAssets)
    val library = state.presets
    val icons = prefs.brushAssets.icons
    library.customThumbnail = icons::thumbnail
    library.captureThumbnail = { render, receive ->
        transferAsset({ icons.install(render()) }, complete = receive)
    }
    library.importThumbnail = { title, receive ->
        assetFile(title, icons.extensions, false, icons::install, complete = receive)
    }
    if (!bundledKrita) {
        library.importBrushes = { title, _ -> importStampBundles(title, libraryPicker = true) }
        library.exportBrushes = { title, details, brushes ->
            val bundle = DesktopStampBundle(prefs.brushAssets, prefs.stampStore)
            assetFile(
                title, listOf(ReverieBrushManifest.EXT), save = true,
                transfer = { bundle.writePresets(it, details, brushes) },
                suggestedName = BrushBundleArchive.fileName(details.title, native = true),
            ) { }
        }
        return
    }
    library.importBrushes = { title, receive ->
        val capacity = BrushCatalog.MAX_COPIES - library.catalog.copies.size
        assetFile(
            title, brushImportFormats, save = false, transfer = { exchange.read(it, capacity) },
            unsupported = Res.string.brush_archive_unsupported,
        ) { batch ->
            // A successful import selects its first preset, after the transfer has released the busy flag.
            EventQueue.invokeLater {
                if (library.importBrushes == null) return@invokeLater
                if (receive(batch)) {
                    reportBrushImport(batch)
                } else {
                    session.error = SessionError(
                        Res.string.file_error, description = Res.string.brush_archive_unsupported,
                    )
                }
            }
        }
    }
    library.exportBrushes = { title, details, brushes ->
        assetFile(
            title, listOf(ReverieBrushManifest.EXT), save = true,
            transfer = { exchange.write(it, details, brushes) },
            suggestedName = BrushBundleArchive.fileName(details.title, native = true),
        ) { }
    }
}
