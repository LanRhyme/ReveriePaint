// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import org.w3c.dom.Element

internal const val CLONE_TAG = "clonelayer"
internal const val GROUP_TAG = "group"
internal const val MASK_TAG = "transparencymask"
internal const val LEGACY_MASK_ATTRIBUTE = "is_transparency_mask"
internal const val SELECTION_TAG = "selectionmask"
internal const val ADJUSTMENT_TAG = "adjustmentlayer"

internal val Element.isRevpMask get() = tagName == MASK_TAG || tagName == SELECTION_TAG
internal val Element.legacyRevpMask get() = tagName == MASK_TAG && getAttribute(LEGACY_MASK_ATTRIBUTE) == "1"

/** XML preorder is the physical JSON/PNG order. Keep the desktop order separately until IDs are bound. */
internal class RevpTree(
    root: Element, limit: Int, legacyMaskDepth: (Int) -> Int = { fail(ProjectIssue.FEATURES) },
) {
    val nodes = mutableListOf<Element>()
    val depths = mutableListOf<Int>()
    val hosts = mutableListOf<Int>()
    // Child order follows the Android tree. A selection can precede a transparency mask.
    val maskHosts = mutableMapOf<Int, Int>()
    val transparencyByHost = mutableMapOf<Int, Int>()
    val selectionRows = mutableListOf<Int>()
    var hasLegacyMaskSiblings = false
        private set

    init {
        fun append(node: Element, depth: Int): Int {
            if (nodes.size >= limit) fail(ProjectIssue.LIMIT)
            nodes.add(node)
            depths.add(depth)
            return nodes.lastIndex
        }

        fun attach(mask: Element, parent: Int?, depth: Int, previous: Int? = null) {
            // Android's old paint-device masks were saved first as nested elements and later as
            // siblings immediately after the host. The flat manifest always records host depth + 1.
            val savedDepth = if (mask.legacyRevpMask) legacyMaskDepth(nodes.size) else depth
            val host = when (savedDepth) {
                depth -> parent
                depth + 1 -> {
                    hasLegacyMaskSiblings = true
                    previous
                }
                else -> fail(ProjectIssue.DAMAGED)
            } ?: fail(ProjectIssue.FEATURES)
            // The reserved paper cannot own masks.
            supported(host > 0)
            mask.children()
            val row = append(mask, savedDepth)
            maskHosts[row] = host
            if (mask.tagName == MASK_TAG) {
                supported(transparencyByHost.put(host, row) == null)
            } else {
                selectionRows.add(row)
            }
        }

        fun visit(parent: Element, depth: Int, group: Int? = null) {
            val children = parent.children(
                "paintlayer", limit, ADJUSTMENT_TAG, GENERATOR_TAG, GROUP_TAG, CLONE_TAG, MASK_TAG, SELECTION_TAG,
            )
            var previous: Int? = null
            for (node in children) {
                // Android can interleave local selections and transparency with the group's layers.
                // They consume physical rows but no level in the desktop tree, even at maximum depth.
                if (node.isRevpMask) {
                    attach(node, group, depth, previous)
                    previous = null
                    continue
                }
                if (depth > LayerNode.MAX_DEPTH) fail(ProjectIssue.LIMIT)
                val index = append(node, depth)
                when (node.tagName) {
                    GROUP_TAG -> visit(node, depth + 1, index)
                    "paintlayer", GENERATOR_TAG -> {
                        for (mask in node.children(MASK_TAG, MAX_STORED_SELECTIONS + 1, SELECTION_TAG)) {
                            attach(mask, index, depth + 1)
                        }
                    }
                    CLONE_TAG -> for (mask in node.children(SELECTION_TAG, MAX_STORED_SELECTIONS)) {
                        attach(mask, index, depth + 1)
                    }
                    else -> node.children()
                }
                // The previous sibling of a mask may be a group, never the last row of that group's subtree.
                previous = index
                hosts.add(index)
            }
        }
        visit(root, 0)
    }
}

/** Physical rows also contain attached masks, which are not independent desktop layers. */
internal class RevpRows(document: RasterDocument, existingPaper: Boolean, paper: RasterLayer) {
    val indices = document.revpLayerIndices(existingPaper)
    val maskIndices = document.revpMaskIndices(existingPaper)
    val masks = mutableSetOf<Int>()
    val sources = IntArray(document.planeCount + if (existingPaper) 0 else 1) { -1 }
    val layers = MutableList(sources.size) { paper }

    init {
        for ((source, layer) in document.layers.withIndex()) {
            val row = indices[source]
            sources[row] = source
            layers[row] = layer
            val node = layer.node
            val enabled = node.maskEnabled ?: continue
            val mask = maskIndices[source]
            masks.add(mask)
            layers[mask] = RasterLayer(
                node.maskName, enabled, node.maskOpacity, node.maskLocked,
                node = LayerNode(depth = node.depth + 1), uuid = node.maskUuid,
            )
        }
    }
}
