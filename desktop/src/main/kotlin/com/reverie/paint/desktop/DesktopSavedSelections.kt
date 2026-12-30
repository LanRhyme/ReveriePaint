// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.DocumentInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.PaintingSavedSelection
import com.reverie.paint.studio.SavedSelectionEdit
import java.awt.image.BufferedImage
import java.util.UUID

/** Engine thread only. A brush stroke never re-reads the document's saved masks or their previews. */
internal class DesktopSavedSelections {
    private var revision: Long? = null
    private var items = emptyList<PaintingSavedSelection>()

    fun clear() {
        revision = null
        items = emptyList()
    }

    fun read(info: DocumentInfo, reset: Boolean): List<PaintingSavedSelection> {
        if (!reset && revision == info.storedSelectionRevision) return items
        val rows = Core.storedSelections().map { item ->
            val pixels = Core.storedSelectionThumbnail(item.id)
            val image = if (pixels?.size != 64 * 64) null else {
                val thumbnail = BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB)
                thumbnail.setRGB(0, 0, 64, 64, pixels, 0, 64)
                thumbnail.toComposeImageBitmap()
            }
            val host = item.hostIndex?.let { info.layers[it].id }
            PaintingSavedSelection(item.id, item.name, image, host)
        }
        revision = info.storedSelectionRevision
        items = rows
        return rows
    }

    fun apply(action: SavedSelectionEdit): Boolean = when (action) {
        is SavedSelectionEdit.Save ->
            Core.saveSelection(UUID.randomUUID().toString(), action.name.trim(), action.hostId ?: 0)
        is SavedSelectionEdit.Load -> Core.loadSelection(action.id, action.mode)
        is SavedSelectionEdit.Rename -> Core.renameSelection(action.id, action.name.trim())
        is SavedSelectionEdit.Update -> Core.updateSelection(action.id)
        is SavedSelectionEdit.Delete -> Core.deleteSelection(action.id)
    }
}
