/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.R
import java.util.UUID

/** Native clone preserves the preorder of descendants, including masks and nested groups.
 * Bind the editable text and 3D side tables by position, never by potentially duplicate names. */
internal fun copiedGroupChildren(
    layers: List<PaintViewModel.LayerUiState>,
    sourceId: Long,
    copyId: Long,
): List<Pair<Long, PaintViewModel.LayerUiState>> {
    val src = layers.indexOfFirst { it.id == sourceId && it.isGroup }
    val dst = layers.indexOfFirst { it.id == copyId && it.isGroup }
    if (src < 0 || dst <= src || layers[src].depth != layers[dst].depth) return emptyList()
    val depth = layers[src].depth
    val pairs = mutableListOf<Pair<Long, PaintViewModel.LayerUiState>>()
    var offset = 1
    while (true) {
        val original = layers.getOrNull(src + offset)?.takeIf { it.depth > depth }
        val cloned = layers.getOrNull(dst + offset)?.takeIf { it.depth > depth }
        if (original == null && cloned == null) return pairs
        if (original == null || cloned == null || original.depth != cloned.depth ||
            original.nodeType != cloned.nodeType
        ) return emptyList()
        pairs += original.id to cloned
        offset++
    }
}

internal fun PaintViewModel.copyLayerGroup(source: PaintViewModel.LayerUiState) {
    if (source.isBackground || renderHandler == null || isBlockingLoading || isHistoryBlockedByTransform) return
    val session = documentTasks
    val title = getString(R.string.layer_op_duplicate_group)
    val text = activeTextLayers
    val models = active3DLayers
    var copyId: Long? = null
    isCopyingLayer = true
    runLayerCore(after = {
        isCopyingLayer = false
        if (session !== documentTasks) return@runLayerCore
        val id = copyId
        if (id == null) {
            showActionToast(R.string.layer_group_copy_failed, R.drawable.ic_copy)
            return@runLayerCore
        }
        clearLayerSelection()
        notifyLayerChanged()
        if (text.isNotEmpty() || models.isNotEmpty()) {
            val children = copiedGroupChildren(layers, source.id, id)
            activeTextLayers = activeTextLayers + children.mapNotNull { (oldId, layer) ->
                text[oldId]?.let { items ->
                    layer.id to items.map { it.copy(id = UUID.randomUUID().toString()) }
                }
            }
            active3DLayers = active3DLayers + children.mapNotNull { (oldId, layer) ->
                models[oldId]?.let {
                    layer.id to it.copy(layerId = layer.id, layerIndex = layer.index, layerName = layer.name)
                }
            }
            syncTextLayerToolLockState()
        }
    }) {
        val i = source.index
        if (session !== documentTasks || i !in 1 until ReverieCoreBridge.layerCount() ||
            ReverieCoreBridge.layerId(i) != source.id || !ReverieCoreBridge.layerIsGroup(i)
        ) return@runLayerCore
        val name = ReverieCoreBridge.layerName(i)
        val names = (0 until ReverieCoreBridge.layerCount()).mapTo(HashSet(), ReverieCoreBridge::layerName)
        var candidate = getString(R.string.project_default_copy_name, name)
        var suffix = 2
        while (candidate.isNotBlank() && candidate in names) {
            candidate = getString(R.string.project_default_copy_name_indexed, name, suffix++)
        }
        ReverieCoreBridge.beginUndoMacro(title)
        try {
            val index = ReverieCoreBridge.copyLayer(i)
            if (index !in 1 until ReverieCoreBridge.layerCount() || index == i ||
                !ReverieCoreBridge.layerIsGroup(index)
            ) return@runLayerCore
            copyId = ReverieCoreBridge.layerId(index)
            if (candidate.isNotBlank() && ReverieCoreBridge.layerName(index) != candidate) {
                ReverieCoreBridge.setLayerName(index, candidate)
            }
        } finally {
            ReverieCoreBridge.endUndoMacro()
        }
    }
}
