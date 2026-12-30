// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.CompLayer
import com.reverie.paint.model.CompStyle
import com.reverie.paint.model.LayerComp
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopLayerCompTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()

    @AfterTest fun close() = Core.closeDocument()

    @Test fun bindingArchiveIdsIsLazyAndPreservesHistoryIncludingAnUndoneReference() {
        assertTrue(Core.newDocument(4, 2, 0))
        val first = Core.info().layers.single()
        assertNull(first.uuid)
        assertTrue(Core.duplicateLayer(0, "Second"))
        assertTrue(Core.setReferenceLayer(first.id, true))
        val marked = Core.info()
        val reference = assertNotNull(marked.layers.first().uuid)
        assertTrue(Core.undo())
        val before = Core.info()
        Core.ensureLayerUuids()
        val bound = Core.info()
        val second = assertNotNull(bound.layers.last().uuid)
        assertNotEquals(reference, second)
        assertEquals(second, UUID.fromString(second).toString())
        assertEquals(reference, bound.layers.first().uuid)
        assertEquals(before, bound.copy(layers = bound.layers.map { it.copy(uuid = null) }))
        Core.ensureLayerUuids()
        assertEquals(bound, Core.info())
        assertTrue(Core.redo())
        assertEquals(marked.layers.first(), Core.info().layers.first())
        assertEquals(second, Core.info().layers.last().uuid)
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertEquals(reference, Core.info().layers.single().uuid)
        assertTrue(Core.redo())
        assertEquals(bound, Core.info())
    }

    @Test fun visibilityFollowsIdentityAfterReorderAndHidesLaterLayersWithoutChangingTheirStyle() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.setLayerOpacity(0, 101))
        Core.ensureLayerUuids()
        val original = Core.info().layers.single()
        val comp = LayerComp("One", mapOf(assertNotNull(original.uuid) to CompLayer(true)))
        assertTrue(Core.duplicateLayer(0, original.name))
        Core.ensureLayerUuids()
        assertTrue(Core.setLayerBlendMode(1, "multiply"))
        assertTrue(Core.moveLayer(1, 0))
        val before = Core.info()
        assertTrue(Core.applyLayerComp(comp))
        val applied = Core.info()
        assertEquals(before.layers.first().copy(visible = false), applied.layers.first())
        assertEquals(original, applied.layers.last())
        assertEquals(before.undoCount + 1, applied.undoCount)
        assertTrue(Core.applyLayerComp(comp))
        assertEquals(applied, Core.info())
        assertTrue(Core.undo())
        assertEquals(before.layers, Core.info().layers)
        assertTrue(Core.redo())
        assertEquals(applied, Core.info())
    }

    @Test fun previewAndCommitShareAProjectionAndKeepTheMaskTargetPaperAndSelectionIntact() {
        val paper = LayerInfo(0, "Paper", true, 255, locked = true, isBackground = true, uuid = "paper")
        val node = LayerNode(maskEnabled = true, maskSelected = true)
        val ink = LayerInfo(0, "Ink", false, 255, locked = true, node = node, uuid = "ink")
        assertTrue(Core.replaceDocument(
            2, 1, listOf(paper, ink), arrayOf(intArrayOf(-1, -1), intArrayOf(red, red)), 1,
            arrayOf(null, intArrayOf(-1, 0xff000000.toInt())),
        ))
        assertTrue(Core.setSelection(1, 0, 1, 1))
        val before = Core.info()
        val comp = LayerComp("Styled", mapOf(
            "paper" to CompLayer(false, CompStyle(0, "unsupported")),
            "ink" to CompLayer(true, CompStyle(128, "multiply")),
        ))
        val preview = assertNotNull(Core.renderLayerCompPreview(2, 1, comp))
        assertEquals(128, preview[3].toInt() and 255)
        assertEquals(0, preview[7].toInt())
        assertEquals(-1, Core.pick(0, 0))
        assertEquals(before, Core.info())
        assertTrue(Core.applyLayerComp(comp))
        val applied = Core.info()
        assertEquals(before.undoCount + 1, applied.undoCount)
        assertEquals(before.layers[0].copy(visible = false), applied.layers.first())
        assertEquals(
            before.layers[1].copy(visible = true, opacity = 128, blendMode = "multiply"), applied.layers.last(),
        )
        assertEquals(before.active, applied.active)
        assertEquals(before.selection, applied.selection)
        assertContentEquals(preview, ByteArray(8).also { assertTrue(Core.renderFrame(it)) })
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertContentEquals(preview, Core.renderLayerCompPreview(2, 1, comp))
        assertTrue(Core.redo())
        assertEquals(applied, Core.info())
    }

    @Test fun unmatchedUnsupportedOrBusyRequestsCannotPartiallyMutateAStackOrClearRedo() {
        assertTrue(Core.newDocument(4, 4))
        Core.ensureLayerUuids()
        assertTrue(Core.setLayerVisible(1, false))
        assertTrue(Core.undo())
        val before = Core.info()
        val paper = assertNotNull(before.layers[0].uuid)
        val ink = assertNotNull(before.layers[1].uuid)
        val valid = LayerComp("Plain", mapOf(paper to CompLayer(false), ink to CompLayer(true)))
        fun styled(style: CompStyle) = LayerComp("Broken", mapOf(
            paper to CompLayer(false, CompStyle(255, "normal")), ink to CompLayer(true, style),
        ))
        for (bad in listOf(
            LayerComp("Missing", mapOf("unrelated" to CompLayer(false))),
            styled(CompStyle(-1, "normal")), styled(CompStyle(256, "normal")), styled(CompStyle(255, "unsupported")),
        )) {
            assertFalse(Core.applyLayerComp(bad))
            assertNull(Core.renderLayerCompPreview(2, 2, bad))
            assertEquals(before, Core.info())
        }
        assertNull(Core.renderLayerCompPreview(0, 1, valid))
        assertNull(Core.renderLayerCompPreview(1, Core.MAX_CANVAS_PREVIEW_SIDE + 1, valid))
        assertTrue(Core.beginStroke(.5f, .5f, 1f, blue, 2f, Core.ROUND))
        assertFalse(Core.applyLayerComp(valid))
        assertNull(Core.renderLayerCompPreview(2, 2, valid))
        Core.cancelStroke()
        assertEquals(before, Core.info())
        assertTrue(Core.redo())
    }
}
