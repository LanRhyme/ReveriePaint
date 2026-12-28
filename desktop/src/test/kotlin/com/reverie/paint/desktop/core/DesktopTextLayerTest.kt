// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.TypographyConfig
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DesktopTextLayerTest {
    private val item = TypographyConfig(text = "Reverie ✨\n\uD83D\uDC99".repeat(120), fontSize = 27f)
    private val first = intArrayOf(-1, 0, 0, 0)
    private val second = intArrayOf(0, 0, -1, 0)

    @AfterTest fun close() = Core.closeDocument()

    private fun make(): Long {
        assertTrue(Core.newDocument(2, 2, 0))
        assertTrue(Core.commitTextLayer(Core.info().revision, 0, "Text", first, listOf(item)))
        return Core.info().layers.last().id
    }

    private fun checkLayer(index: Int, expected: IntArray, vararg items: TypographyConfig) {
        assertEquals(items.toList(), Core.info().layers[index].node.textItems)
        assertContentEquals(expected, IntArray(4).also { assertTrue(Core.readLayer(index, it)) })
    }

    @Test fun pixelsAndTextCommitTogetherEvenIfGlyphsDoNotChange() {
        val id = make()
        val original = Core.info()
        val moved = item.copy(posY = 30f)
        assertTrue(Core.commitTextLayer(original.revision, id, "Text", second, listOf(moved)))
        val added = item.copy(id = "subtitle", text = "caption")
        val next = listOf(moved, added)
        assertFalse(Core.commitTextLayer(original.revision, id, "Text", first, next))
        assertTrue(Core.commitTextLayer(Core.info().revision, id, "Text", second, next))
        assertEquals(original.undoCount + 2, Core.info().undoCount)
        checkLayer(1, second, moved, added)
        assertTrue(Core.undo())
        checkLayer(1, second, moved)
        assertTrue(Core.undo())
        checkLayer(1, first, item)
        assertTrue(Core.undo())
        assertEquals(1, Core.info().layers.size)
        repeat(3) { assertTrue(Core.redo()) }
        checkLayer(1, second, moved, added)
        assertTrue(Core.commitTextLayer(Core.info().revision, id, "", IntArray(0), emptyList()))
        checkLayer(1, IntArray(4))
        assertEquals("Text", Core.info().layers.last().name)
        assertTrue(Core.undo())
        checkLayer(1, second, moved, added)
    }

    @Test fun previewErasesOldGlyphsInADetachedStackBeforeReapplyingOpacity() {
        val id = make()
        assertTrue(Core.setLayerOpacity(1, 128))
        val doc = Core.info()
        val preview = checkNotNull(Core.renderTextPreview(2, 2, doc.revision, id, second))
        assertEquals(0, preview[3].toInt())
        assertEquals(128, preview[11].toInt() and 255)
        checkLayer(1, first, item)
        assertEquals(doc, Core.info())
        assertTrue(Core.commitTextLayer(doc.revision, id, "Text", second, listOf(item.copy(posX = 2f))))
        assertContentEquals(preview, ByteArray(16).also { assertTrue(Core.renderFrame(it)) })
        assertEquals(null, Core.renderTextPreview(2, 2, doc.revision, id, first))
        val inserted = checkNotNull(Core.renderTextPreview(2, 2, Core.info().revision, 0, first))
        assertEquals(255, inserted[3].toInt() and 255)
        assertEquals(128, inserted[11].toInt() and 255)
        assertEquals(2, Core.info().layers.size)
    }

    @Test fun editableObjectsProtectThePaintPlaneAndRasterizeReversibly() {
        val id = make()
        val doc = Core.info()
        assertFalse(Core.clearLayer())
        assertFalse(Core.fill(0, 0, -1))
        assertFalse(Core.mergeDown(1))
        assertFalse(Core.flipLayer(true))
        assertFalse(Core.setLayerAlphaLocked(1, true))
        assertFalse(Core.rotateCanvas(true))
        assertFalse(Core.commitTextLayer(doc.revision, id, "", second, listOf(item.copy(fontSize = Float.NaN))))
        assertFalse(Core.commitTextLayer(doc.revision, id, "", IntArray(2), listOf(item)))
        assertFalse(Core.commitTextLayer(doc.revision, 0, "Other", first, listOf(item.copy(id = item.id.uppercase()))))
        assertEquals(doc, Core.info())
        assertTrue(Core.setLayerLocked(1, true))
        assertFalse(Core.commitTextLayer(Core.info().revision, id, "Text", second, listOf(item)))
        assertTrue(Core.setLayerLocked(1, false))
        assertTrue(Core.editNode(1, NodeAction.Rasterize))
        checkLayer(1, first)
        assertTrue(Core.clearLayer())
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        checkLayer(1, first, item)
    }

    @Test fun projectsAndRecoveryReopenWithEditableItemsAndMatchingPixels() {
        val dir = Files.createTempDirectory("text-items").toFile()
        try {
            val id = make()
            val vertical = item.copy(id = "2", text = "ABC", isVertical = true, rotationDeg = 30f)
            val items = listOf(item, vertical)
            assertTrue(Core.commitTextLayer(Core.info().revision, id, "Text", second, items))
            assertTrue(Core.renameLayer(0, "Text"))
            val files = listOf(dir.resolve("test.revp"), dir.resolve("test.ora"))
            files.forEach(DocumentFiles::save)
            val recovery = dir.resolve("recovery.ora")
            RecoveryStore(dir.resolve("store")).use { store ->
                store.checkpoint()
                store.copySnapshot(store.snapshots().single(), FileVersion.observe(recovery))
            }
            for (file in files + recovery) {
                Core.closeDocument()
                assertTrue(DocumentFiles.open(file), file.name)
                val doc = Core.info()
                assertEquals(2, doc.layers.size)
                checkLayer(0, IntArray(4))
                checkLayer(1, second, item, vertical)
                assertTrue(Core.commitTextLayer(doc.revision, doc.layers[1].id, "Text", first, listOf(item)))
                checkLayer(1, first, item)
                assertTrue(Core.undo())
                checkLayer(1, second, item, vertical)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun importingAndCopyingAGroupKeepsMaskAndGivesEachObjectANewIdentity() {
        val text = LayerNode(depth = 1, maskEnabled = true, textItems = listOf(item))
        val layer = LayerInfo(1, "Same", true, 255, node = text)
        val group = layer.copy(id = 2, node = LayerNode(kind = LayerKind.Group))
        assertTrue(Core.replaceDocument(2, 2, listOf(layer, group), arrayOf(first, IntArray(0)), 1, arrayOf(second, null)))
        checkLayer(0, first, item)
        assertTrue(Core.duplicateLayer(1, "Other"))
        val copy = Core.info().layers[2].node
        assertTrue(copy.hasMask)
        val another = copy.textItems.single()
        assertNotEquals(item.id, another.id)
        assertEquals(item.copy(id = another.id), another)
        assertTrue(Core.undo())
        assertEquals(2, Core.info().layers.size)
        assertTrue(Core.redo())
        checkLayer(2, first, another)
        assertTrue(Core.selectLayer(2))
        assertTrue(Core.editNode(2, NodeAction.SelectMask))
        assertTrue(Core.clearLayer())
        checkLayer(2, first, another)
        checkLayer(0, first, item)
    }
}
