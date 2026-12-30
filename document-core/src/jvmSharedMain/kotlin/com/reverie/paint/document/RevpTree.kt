// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import org.w3c.dom.Element

internal const val CLONE_TAG = "clonelayer"
internal const val GROUP_TAG = "group"
internal const val MASK_TAG = "transparencymask"
internal const val SELECTION_TAG = "selectionmask"
internal const val ADJUSTMENT_TAG = "adjustmentlayer"

/** XML preorder is the physical JSON/PNG order. Keep the desktop order separately until IDs are bound. */
internal class RevpTree(root: Element, limit: Int) {
    val nodes = mutableListOf<Element>()
    val depths = mutableListOf<Int>()
    val hosts = mutableListOf<Int>()
    // Child order follows the Android tree. A selection can precede a transparency mask.
    val maskHosts = mutableMapOf<Int, Int>()
    val transparencyByHost = mutableMapOf<Int, Int>()
    val selectionRows = mutableListOf<Int>()

    init {
        fun append(node: Element, depth: Int): Int {
            if (nodes.size >= limit) fail(ProjectIssue.LIMIT)
            nodes.add(node)
            depths.add(depth)
            return nodes.lastIndex
        }

        fun visit(parent: Element, depth: Int) {
            for (node in parent.children("paintlayer", limit, ADJUSTMENT_TAG, GENERATOR_TAG, GROUP_TAG, CLONE_TAG)) {
                if (depth > LayerNode.MAX_DEPTH) fail(ProjectIssue.LIMIT)
                val index = append(node, depth)
                when (node.tagName) {
                    GROUP_TAG -> visit(node, depth + 1)
                    "paintlayer" -> for (mask in node.children(MASK_TAG, MAX_STORED_SELECTIONS + 1, SELECTION_TAG)) {
                        // Sibling masks and masks on the reserved paper have no unambiguous desktop host.
                        supported(index > 0)
                        mask.children()
                        val row = append(mask, depth + 1)
                        maskHosts[row] = index
                        if (mask.tagName == MASK_TAG) {
                            supported(transparencyByHost.put(index, row) == null)
                        } else {
                            selectionRows.add(row)
                        }
                    }
                    else -> node.children()
                }
                hosts.add(index)
            }
        }
        visit(root, 0)
    }
}

/** Physical rows also contain attached masks, which are not independent desktop layers. */
internal class RevpRows(document: RasterDocument, existingPaper: Boolean, paper: RasterLayer) {
    val indices = document.revpLayerIndices(existingPaper)
    val layers = mutableListOf<RasterLayer>()
    val masks = mutableSetOf<Int>()
    val sources = IntArray(document.planeCount + if (existingPaper) 0 else 1) { -1 }

    init {
        if (!existingPaper) layers.add(paper)
        for (source in document.layers.indices.sortedBy { indices[it] }) {
            val layer = document.layers[source]
            sources[layers.size] = source
            layers.add(layer)
            val node = layer.node
            val enabled = node.maskEnabled ?: continue
            masks.add(layers.size)
            layers.add(RasterLayer(
                node.maskName, enabled, node.maskOpacity, node.maskLocked,
                node = LayerNode(depth = node.depth + 1), uuid = node.maskUuid,
            ))
        }
    }
}
