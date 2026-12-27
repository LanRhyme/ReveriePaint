// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode

/** Branches are stored bottom-first. UI positions never cross the document boundary. */
internal fun StudioDocument.parent(index: Int): Int {
    val depth = layers[index].node.depth
    if (depth == 0) return -1
    return (index + 1..layers.lastIndex).firstOrNull { layers[it].node.depth < depth } ?: -1
}

internal fun StudioDocument.canEdit(index: Int): Boolean {
    var i = index
    while (i in layers.indices) {
        if (!layers[i].visible || layers[i].locked) return false
        i = parent(i)
    }
    return index in layers.indices
}

internal fun StudioDocument.firstChildOrSelf(index: Int): Int {
    var i = index
    while (i > 0 && layers[i - 1].node.depth > layers[index].node.depth) i--
    return i
}

internal fun StudioDocument.sibling(index: Int, up: Boolean): Int? {
    val depth = layers[index].node.depth
    if (!up) return (firstChildOrSelf(index) - 1).takeIf { it >= 0 && layers[it].node.depth == depth }
    val next = (index + 1..layers.lastIndex).firstOrNull { layers[it].node.depth <= depth }
    return next?.takeIf { layers[it].node.depth == depth }
}

internal fun StudioDocument.canDelete(index: Int): Boolean {
    if (index !in layers.indices || !unlocked(index)) return false
    val first = firstChildOrSelf(index)
    if (index - first + 1 >= layers.size || (first..index).any { layers[it].locked }) return false
    return layers.indices.none {
        val node = layers[it].node
        it !in first..index && node.kind == LayerKind.Clone && node.argument in first..index
    }
}

internal fun StudioDocument.ancestors(index: Int): Sequence<Int> =
    generateSequence(parent(index)) { parent(it) }.takeWhile { it >= 0 }

internal fun StudioDocument.unlocked(index: Int): Boolean =
    index == -1 || (index in layers.indices && !layers[index].locked && ancestors(index).none { layers[it].locked })

internal fun StudioDocument.branchHeight(index: Int): Int =
    (firstChildOrSelf(index)..index).maxOf { layers[it].node.depth } - layers[index].node.depth

internal fun StudioDocument.canGroup(index: Int): Boolean =
    index in layers.indices && unlocked(index) && layers[index].node.depth + branchHeight(index) < LayerNode.MAX_DEPTH

internal fun StudioDocument.groupTargets(index: Int): List<Int> {
    val branch = firstChildOrSelf(index)..index
    val height = branchHeight(index)
    val parent = parent(index)
    return layers.indices.reversed().filter {
        layers[it].node.group && it !in branch && it != parent && unlocked(it) &&
            layers[it].node.depth + height < LayerNode.MAX_DEPTH
    }
}

internal fun StudioDocument.canMergeSources(): Boolean =
    layers.none { it.node.kind == LayerKind.Clone && it.node.argument in active - 1..active }

internal data class LayerTreeRow(val index: Int, val hasNextSibling: Boolean, val openDepths: Set<Int>)

internal fun StudioDocument.visibleRows(collapsed: Set<Long>): List<LayerTreeRow> = buildList {
    var hiddenBelow = Int.MAX_VALUE
    val open = mutableSetOf<Int>()
    for (index in layers.indices.reversed()) {
        val layer = layers[index]
        val depth = layer.node.depth
        if (depth > hiddenBelow) continue
        hiddenBelow = if (layer.node.group && layer.id in collapsed) depth else Int.MAX_VALUE
        open.removeAll { it >= depth }
        val next = sibling(index, false) != null
        if (next) open.add(depth)
        add(LayerTreeRow(index, next, open.toSet()))
    }
}
