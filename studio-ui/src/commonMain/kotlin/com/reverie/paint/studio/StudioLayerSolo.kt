// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerKind

/** The host and its mask share an ID in the layer list. Editing a different plane does not redirect the preview. */
data class LayerSolo(val id: Long, val mask: Boolean = false, val raw: Boolean = false)

internal val StudioLayer.supportsRawSolo get() = node.paint || node.kind == LayerKind.Clone

internal fun StudioDocument.soloIndex(solo: LayerSolo): Int? {
    val index = layers.indexOfFirst { it.id == solo.id }
    val layer = layers.getOrNull(index) ?: return null
    if (solo.mask) return index.takeIf { layer.node.hasMask && !solo.raw }
    return index.takeUnless { layer.node.adjustment || solo.raw && !layer.supportsRawSolo }
}

/** Match the render tree rather than the currently expanded rows. A grayscale mask occupies its host row alone. */
internal fun StudioDocument.soloRows(solo: LayerSolo): Set<Int>? {
    val index = soloIndex(solo) ?: return null
    if (solo.mask) return setOf(index)
    return buildSet {
        layers.indexOfFirst { it.isBackground && it.visible }.takeIf { it >= 0 }?.let { add(it) }
        addAll(ancestors(index))
        addAll(firstChildOrSelf(index)..index)
    }
}
