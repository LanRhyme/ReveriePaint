// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.LayerEdit
import com.reverie.paint.studio.StudioDocument

/** Committing a draft may have inserted a row. Resolve every endpoint against its original layer. */
internal fun LayerEdit.afterTextCommit(before: StudioDocument, after: StudioDocument): LayerEdit? {
    fun resolve(old: Int): Int? {
        val id = before.layers.getOrNull(old)?.id ?: return null
        return after.layers.indexOfFirst { it.id == id }.takeIf { it >= 0 }
    }
    val row = resolve(index) ?: return null
    return when (this) {
        is LayerEdit.Branches -> copy(index = row, indices = indices.map { resolve(it) ?: return null })
        is LayerEdit.Node -> copy(index = row, value = if (action.targetsLayer) resolve(value) ?: return null else value)
        is LayerEdit.Move -> copy(index = row, to = resolve(to) ?: return null)
        is LayerEdit.Action -> copy(index = row).takeIf { it.layerId == after.layers[row].id }
        is LayerEdit.Pattern -> copy(index = row).takeIf { it.layerId == after.layers[row].id }
        is LayerEdit.Stroke -> copy(index = row).takeIf { it.layerId == after.layers[row].id }
        is LayerEdit.Composition -> null
        is LayerEdit.Select -> copy(index = row)
        is LayerEdit.Reference -> copy(index = row)
        is LayerEdit.ColorLabel -> copy(index = row)
        is LayerEdit.FromLayer -> copy(index = row)
        is LayerEdit.Show -> copy(index = row)
        is LayerEdit.Lock -> copy(index = row)
        is LayerEdit.Blend -> copy(index = row)
        is LayerEdit.AlphaLock -> copy(index = row)
        is LayerEdit.Opacity -> copy(index = row)
        is LayerEdit.Rename -> copy(index = row)
        is LayerEdit.Remove -> copy(index = row)
    }
}
