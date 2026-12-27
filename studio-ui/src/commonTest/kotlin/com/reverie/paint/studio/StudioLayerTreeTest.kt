// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import kotlin.test.*

class StudioLayerTreeTest {
    private fun item(id: Long, depth: Int, kind: LayerKind = LayerKind.Paint, source: Int = 0) =
        StudioLayer(id, id.toString(), true, false, 255, node = LayerNode(kind, depth, source))

    // Bottom to top: paper, group [paint, nested [paint]], clone.
    private val doc = StudioDocument(
        16, 16, listOf(
            item(10, 0), item(11, 1), item(12, 2), item(13, 1, LayerKind.Group),
            item(14, 0, LayerKind.Group), item(15, 0, LayerKind.Clone, 2),
        ), 2, false, false, false,
    )

    @Test fun foldingSkipsWholeBranchesAndRetainsTheDocumentIndex() {
        assertEquals(listOf(5, 4, 0), doc.visibleRows(setOf(14L)).map { it.index })
        assertEquals(listOf(5, 4, 3, 1, 0), doc.visibleRows(setOf(13L)).map { it.index })
        assertEquals(listOf(3, 4), doc.ancestors(2).toList())
        assertEquals(3, doc.sibling(1, true))
        assertNull(doc.sibling(2, true))
        assertEquals(0, doc.sibling(4, false))
        assertEquals(4, doc.sibling(0, true))
        assertEquals(listOf(3), doc.groupTargets(1))
        assertEquals(emptyList(), doc.groupTargets(4))
    }

    @Test fun protectedSourcesAndHiddenAncestorsDisableInvalidEdits() {
        assertFalse(doc.canDelete(2))
        assertFalse(doc.canDelete(4))
        assertTrue(doc.canDelete(5))
        assertTrue(doc.editable)
        val layers = doc.layers.toMutableList()
        layers[4] = layers[4].copy(visible = false, locked = true)
        val locked = doc.copy(layers = layers)
        assertFalse(locked.editable)
        assertFalse(locked.canDelete(1))
        assertFalse(locked.canGroup(2))
        assertFalse(doc.copy(active = 4).editable)
        assertNull(FrameDisplay(FrameMode.ONION).projection(doc))
        assertNull(FrameDisplay().adjacent(doc, true))
    }
}
