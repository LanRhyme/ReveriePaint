// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.reverie.paint.desktop.core.DocumentInfo
import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.MAX_MANIFEST_BYTES
import com.reverie.paint.document.isSelectionLabel
import com.reverie.paint.model.CompLayer
import com.reverie.paint.model.CompStyle
import com.reverie.paint.model.LayerComp
import com.reverie.paint.model.LayerComps
import com.reverie.paint.model.TransformPreviewPolicy
import com.reverie.paint.studio.CompEdit
import com.reverie.paint.studio.StudioDocument

private fun LayerInfo.maskState() =
    CompLayer(checkNotNull(node.maskEnabled), CompStyle(node.maskOpacity, "normal"))

/** The UI folds each mask into its host. The comp book addresses both nodes independently. */
private fun List<LayerInfo>.compStates(previous: StudioDocument? = null): Map<String, CompLayer> = buildMap {
    val known = previous?.layers?.associate { it.id to it.node.maskUuid }.orEmpty()
    for (layer in this@compStates) {
        if (layer.id !in known) {
            val state = CompLayer(layer.visible, CompStyle(layer.opacity, layer.blendMode))
            check(put(checkNotNull(layer.uuid), state) == null)
        }
        if (layer.node.hasMask && layer.node.maskUuid != known[layer.id]) {
            check(put(checkNotNull(layer.node.maskUuid), layer.maskState()) == null)
        }
    }
}

private fun DocumentInfo.withLayerIds(): DocumentInfo {
    if (layers.none { it.uuid == null || it.node.hasMask && it.node.maskUuid == null }) return this
    Core.ensureLayerUuids()
    return Core.info()
}

/** Adding a mask is a new node even when the host's index and runtime ID are unchanged. */
internal fun DesktopProjectStats.syncComps(info: DocumentInfo, previous: StudioDocument?): DocumentInfo {
    if (layerComps.items.isEmpty()) return info
    val current = info.withLayerIds()
    if (previous == null || !layerComps.includeNew) return current
    val layers = current.layers
    if (layers.size == previous.layers.size && layers.indices.all {
            val old = previous.layers[it]
            layers[it].id == old.id && layers[it].node.maskUuid == old.node.maskUuid
        }
    ) return current
    layerComps = layerComps.addLayers(layers.compStates(previous))
    return current
}

internal fun DesktopProjectStats.editComp(change: CompEdit): Boolean {
    val before = layerComps
    fun index(comp: LayerComp) = before.items.indexOfFirst { it.id == comp.id }
    layerComps = when (change) {
        is CompEdit.Capture -> {
            if (!isSelectionLabel(change.name.trim(), MAX_MANIFEST_BYTES)) return false
            val replace = change.replace?.let { index(it).takeIf { i -> i >= 0 } ?: return false }
            val layers = Core.info().withLayerIds().layers
            before.capture(change.name, layers.compStates(), change.style, replace)
        }
        is CompEdit.Rename -> {
            if (!isSelectionLabel(change.name.trim(), MAX_MANIFEST_BYTES)) return false
            val i = index(change.comp)
            if (i < 0) return false
            before.copy(items = before.items.toMutableList().apply {
                this[i] = this[i].copy(name = change.name.trim())
            })
        }
        is CompEdit.Delete -> before.copy(items = before.items.filterNot { it.id == change.comp.id })
        is CompEdit.IncludeNew -> before.copy(includeNew = change.enabled)
        is CompEdit.Apply -> return Core.applyLayerComp(before.current(change.comp) ?: return false)
    }
    return true
}

/** Held across the file chooser and overwrite prompt. Never render a replacement document or comp. */
internal data class CompExportRequest(
    val document: StudioDocument,
    val items: List<LayerComp>,
    val archive: Boolean,
) {
    val extension get() = if (archive) "zip" else "png"

    fun matches(current: StudioDocument?, comps: LayerComps): Boolean =
        current === document && if (archive) items == comps.items else comps.current(items.single()) == items.single()
}

internal fun StudioDocument.previewComp(comp: LayerComp, maxSide: Int): ImageBitmap? {
    if (maxSide !in 1..Core.MAX_CANVAS_PREVIEW_SIDE) return null
    val (w, h) = TransformPreviewPolicy.previewSize(width, height, maxDim = maxSide)
    val bytes = Core.renderLayerCompPreview(w, h, comp) ?: return null
    return previewBitmap(w, h, bytes).asComposeImageBitmap()
}
