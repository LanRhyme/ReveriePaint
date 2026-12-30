// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.CompLayer
import com.reverie.paint.model.CompStyle
import com.reverie.paint.model.LayerComp
import java.util.UUID
import kotlin.test.*

class DesktopMaskCompTest {
    private val red = 0xffff0000.toInt()
    private val mask = intArrayOf(-1, 0xff000000.toInt())

    @AfterTest fun close() = Core.closeDocument()

    private fun restore(id: String? = "mask", enabled: Boolean = true): Boolean {
        val node = LayerNode(
            maskEnabled = enabled, maskSelected = true, maskName = "Edge", maskOpacity = 37, maskUuid = id,
        )
        val layer = LayerInfo(0, "Ink", true, 255, node = node, uuid = "ink")
        return Core.replaceDocument(2, 1, listOf(layer), arrayOf(intArrayOf(red, red)), 0, arrayOf(mask))
    }

    private fun styled(opacity: Int, blend: String = "normal") = LayerComp("Styled", mapOf(
        "ink" to CompLayer(true, CompStyle(128, "normal")),
        "mask" to CompLayer(true, CompStyle(opacity, blend)),
    ))

    @Test fun previewExportAndApplyUseIndependentMaskStyleAndOneHistoryEntry() {
        assertTrue(restore(enabled = false))
        assertTrue(Core.setSelection(1, 0, 1, 1))
        val before = Core.info()
        val host = before.layers.single()
        assertEquals("mask", host.node.maskUuid)
        val comp = styled(83)
        val preview = assertNotNull(Core.renderLayerCompPreview(2, 1, comp))
        val exported = IntArray(2)
        assertTrue(Core.renderLayerComp(comp, exported))
        // Mask opacity belongs to the node. The device retains its own grayscale coverage.
        assertContentEquals(intArrayOf(0x80ff0000.toInt(), 0), exported)
        assertEquals(red, Core.pick(1, 0))
        assertEquals(before, Core.info())
        assertTrue(Core.applyLayerComp(comp))
        val after = Core.info()
        val node = host.node.copy(maskEnabled = true, maskOpacity = 83)
        assertEquals(host.copy(opacity = 128, node = node), after.layers.single())
        assertEquals(before.selection, after.selection)
        assertEquals(before.undoCount + 1, after.undoCount)
        assertContentEquals(mask, IntArray(2).also { assertTrue(Core.readLayer(0, it, true)) })
        assertContentEquals(exported, IntArray(2).also { assertTrue(Core.render(it)) })
        assertContentEquals(preview, ByteArray(8).also { assertTrue(Core.renderFrame(it)) })
        assertTrue(Core.applyLayerComp(comp))
        assertEquals(after, Core.info())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
    }

    @Test fun visibilityOnlyKeepsTheStyleAndMissingMaskEntriesHideOnlyBoundMasks() {
        val hostOnly = LayerComp("Host", mapOf("ink" to CompLayer(true)))
        for (id in listOf(null, "mask")) {
            assertTrue(restore(id))
            val before = Core.info()
            val host = before.layers.single()
            assertTrue(Core.applyLayerComp(hostOnly))
            assertEquals(host.copy(node = host.node.copy(maskEnabled = id == null)), Core.info().layers.single())
            assertEquals(if (id == null) 0 else red, Core.pick(1, 0))
            if (id == null) assertEquals(before, Core.info())
        }
        val show = LayerComp("Show", hostOnly.layers + ("mask" to CompLayer(true)))
        assertTrue(Core.applyLayerComp(show))
        assertEquals(0, Core.pick(1, 0))
        assertEquals(37, Core.info().layers.single().node.maskOpacity)
        assertTrue(Core.undo())
        assertEquals(red, Core.pick(1, 0))
        assertTrue(Core.redo())
        assertEquals(0, Core.pick(1, 0))
    }

    @Test fun bindingFollowsTheSameMaskAcrossEditsButNeverItsReplacementOrDuplicate() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertTrue(Core.editNode(0, NodeAction.InvertMask))
        assertTrue(Core.undo())
        val before = Core.info()
        Core.ensureLayerUuids()
        val bound = Core.info()
        val host = bound.layers.single()
        val first = assertNotNull(host.node.maskUuid)
        assertEquals(first, UUID.fromString(first).toString())
        assertNotEquals(first, host.uuid)
        val unbound = host.copy(uuid = null, node = host.node.copy(maskUuid = null))
        assertEquals(before, bound.copy(layers = listOf(unbound)))
        assertTrue(Core.redo())
        assertEquals(first, Core.info().layers.single().node.maskUuid)
        assertTrue(Core.editNode(0, NodeAction.RemoveMask))
        assertNull(Core.info().layers.single().node.maskUuid)
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        Core.ensureLayerUuids()
        val replacement = Core.info().layers.single()
        assertEquals(host.uuid, replacement.uuid)
        val second = assertNotNull(replacement.node.maskUuid)
        assertNotEquals(first, second)
        assertTrue(Core.undo())
        assertNull(Core.info().layers.single().node.maskUuid)
        assertTrue(Core.undo())
        assertEquals(first, Core.info().layers.single().node.maskUuid)
        repeat(2) { assertTrue(Core.redo()) }
        assertEquals(replacement, Core.info().layers.single())
        assertTrue(Core.duplicateLayer(0, "Ink"))
        Core.ensureLayerUuids()
        val copy = Core.info()
        val ids = copy.layers.flatMap { listOf(assertNotNull(it.uuid), assertNotNull(it.node.maskUuid)) }
        assertEquals(5, (ids + first).distinct().size)
        assertTrue(Core.undo())
        assertTrue(Core.redo())
        Core.ensureLayerUuids()
        assertEquals(copy, Core.info())
        val old = LayerComp("Old", mapOf(assertNotNull(host.uuid) to CompLayer(true), first to CompLayer(true)))
        assertTrue(Core.applyLayerComp(old))
        val layers = Core.info().layers
        assertEquals(listOf(true, false), layers.map { it.visible })
        assertEquals(listOf(false, false), layers.map { it.node.maskEnabled })
    }

    @Test fun invalidMaskStyleOrCollidingIdentityCannotChangeTheLiveLayerOrDiscardRedo() {
        assertTrue(restore())
        assertTrue(Core.editNode(0, NodeAction.InvertMask))
        assertTrue(Core.undo())
        val before = Core.info()
        assertFalse(restore("ink"))
        for (bad in listOf(styled(-1), styled(256), styled(255, "multiply"))) {
            assertNull(Core.renderLayerCompPreview(2, 1, bad))
            assertFalse(Core.renderLayerComp(bad, IntArray(2)))
            assertFalse(Core.applyLayerComp(bad))
            assertEquals(before, Core.info())
        }
        assertTrue(Core.redo())
        assertEquals(red, Core.pick(1, 0))
    }
}
