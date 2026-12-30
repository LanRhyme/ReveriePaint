// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.DesktopTypography
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.OpenedDocument
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.desktop.files.openForDisplay
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.TypographyConfig
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopTextCanvasTest {
    private val directory = createTempDirectory("text-canvas").toFile()
    private val ink = LayerInfo(1, "Ink", true, 255)
    private val title = TypographyConfig(
        text = "Ink", fontFamilyName = "system:sans", fontSize = 20f, boxWidth = 84f, posX = 41f, posY = 34f,
    )
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val black = 0xff000000.toInt()

    @AfterTest fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun pixels(index: Int, mask: Boolean = false) = Core.info().let { doc ->
        IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(index, it, mask)) }
    }

    @Test fun movedGlyphsMatchTheirEditableBoxAfterCropPaddingTranslationAndReopening() {
        fun glyphs(item: TypographyConfig, w: Int, h: Int) = DesktopTypography.render(listOf(item), w, h, 1.0)
        val original = glyphs(title, 150, 102)
        assertTrue(original.any { it != 0 })
        val text = ink.copy(node = LayerNode(textItems = listOf(title)))
        assertTrue(Core.replaceDocument(150, 102, listOf(text), arrayOf(original), 0))
        assertTrue(Core.cropCanvas(12, 7, 126, 82))
        val cropped = title.copy(posX = 29f, posY = 27f)
        assertContentEquals(glyphs(cropped, 126, 82), pixels(0))
        assertEquals(listOf(cropped), Core.info().layers.single().node.textItems)
        assertTrue(Core.resizeCanvas(168, 120, 7, 14))
        assertTrue(Core.resizeCanvas(168, 120, -5, 4))
        val moved = title.copy(posX = 31f, posY = 45f)
        val expected = glyphs(moved, 168, 120)
        assertContentEquals(expected, pixels(0))
        assertEquals(3, Core.info().undoCount)
        repeat(3) { assertTrue(Core.undo()) }
        assertContentEquals(original, pixels(0))
        assertEquals(listOf(title), Core.info().layers.single().node.textItems)
        repeat(3) { assertTrue(Core.redo()) }
        for (extension in listOf("revp", "ora")) {
            val file = directory.resolve("Caption.$extension")
            DocumentFiles.save(file)
            Core.closeDocument()
            assertTrue(DocumentFiles.open(file))
            val doc = Core.info()
            val layer = doc.layers.single()
            assertEquals(listOf(moved), layer.node.textItems)
            assertContentEquals(expected, pixels(0))
            val revised = layer.node.textItems.single().copy(textColor = "#FF0000")
            val next = glyphs(revised, doc.width, doc.height)
            assertTrue(Core.commitTextLayer(doc.revision, layer.id, layer.name, next, listOf(revised)))
            val changed = pixels(0)
            for (i in expected.indices) assertEquals(expected[i] ushr 24, changed[i] ushr 24)
            assertTrue(Core.undo())
            assertContentEquals(expected, pixels(0))
        }
    }

    @Test fun hiddenLockedTextMovesWithMotionMasksPatternsAndFramesWithoutOpeningItsFont() {
        val item = title.copy(
            text = "A🖌", fontFamilyName = "Unknown", fontPath = "missing.ttf", posX = 2.25f, posY = 2.5f,
            rotationDeg = 27f, isVertical = true,
        )
        val edge = title.copy(id = "edge", posX = 0f, posY = 0f)
        val host = ink.copy(id = 2, visible = false, locked = true, node = LayerNode(
            textItems = listOf(item, edge), maskEnabled = true, maskLocked = true, maskDefaultBlack = true,
        ))
        val generator = ink.copy(id = 3, node = LayerNode(LayerKind.Pattern, argument = (2 shl 16) or 2))
        val tile = intArrayOf(red, blue, black, -1)
        val track = RasterTrack(0, listOf(RasterKeyframe(0), RasterKeyframe(2)))
        val pivot = LayerPose(0, tx = 1f, px = 2.5f, py = 2.5f)
        val timeline = RasterTimeline(12, 0, 2, 0, listOf(track), motion = mapOf(1 to listOf(pivot)))
        fun original(color: Int) = IntArray(20).also { it[12] = color }
        val glyphs = original(blue).also { it[0] = red }
        val mask = IntArray(20) { black }.also { it[12] = -1 }
        assertTrue(Core.replaceTimeline(
            5, 4, listOf(ink, host, generator), arrayOf(original(red), glyphs, tile), 0,
            arrayOf(null, mask, null), emptyList(), emptyArray(), timeline,
            read = { original(if (it.time == 0) red else blue) },
        ))
        assertTrue(Core.setSelection(2, 2, 1, 1))
        assertTrue(Core.saveSelection("point", "Point"))
        assertTrue(Core.cropCanvas(1, 1, 3, 2))
        assertEquals(edge.copy(posX = -1f, posY = -1f), Core.info().layers[1].node.textItems.last())
        assertTrue(Core.resizeCanvas(6, 4, 2, 1))
        fun verify() {
            val doc = Core.info()
            val shifted = doc.layers[1]
            assertTrue(!shifted.visible && shifted.locked && shifted.node.maskLocked)
            assertEquals(listOf(item.copy(posX = 3.25f), edge.copy(posX = 1f)), shifted.node.textItems)
            assertContentEquals(IntArray(24).also { it[15] = blue }, pixels(1))
            assertContentEquals(IntArray(24) { black }.also { it[15] = -1 }, pixels(1, mask = true))
            assertContentEquals(intArrayOf(blue, red, -1, black), Core.fillLayerPattern(2))
            assertContentEquals(ByteArray(24).also { it[15] = -1 }, Core.storedSelectionMask("point"))
            assertEquals(timeline.copy(motion = mapOf(1 to listOf(pivot.copy(px = 3.5f)))), Core.timeline())
            for (time in listOf(0, 2)) {
                val key = IntArray(24)
                assertTrue(Core.readTimelineKey(0, time, key))
                assertContentEquals(IntArray(24).also { it[15] = if (time == 0) red else blue }, key)
            }
        }
        verify()
        assertEquals(SelectionRect(3, 2, 1, 1), Core.info().selection)
        repeat(2) { assertTrue(Core.undo()) }
        assertContentEquals(glyphs, pixels(1))
        assertEquals(listOf(item, edge), Core.info().layers[1].node.textItems)
        repeat(2) { assertTrue(Core.redo()) }
        verify()
        val saved = DocumentFiles.saveProject(directory.resolve("Hidden.revp"), null)
        RecoveryStore(directory.resolve("autosave")).use { store ->
            store.checkpoint()
            for (version in listOf(saved, store.snapshots().single())) {
                Core.closeDocument()
                assertIs<OpenedDocument>(openForDisplay(version, recovery = version != saved))
                verify()
            }
        }
    }

    @Test fun anOutOfRangeItemRejectsTheWholeMoveAndKeepsRedo() {
        val first = ink.copy(node = LayerNode(textItems = listOf(title)))
        val edge = title.copy(id = "edge", posX = 16384f, posY = -8192f)
        val last = first.copy(id = 2, locked = true, node = LayerNode(textItems = listOf(edge)))
        assertTrue(Core.replaceDocument(3, 2, listOf(first, last), arrayOf(IntArray(6), IntArray(6)), 0))
        assertTrue(Core.addLayer("Keep"))
        assertTrue(Core.undo())
        val before = Core.info()
        assertFalse(Core.resizeCanvas(4, 2, 1, 0))
        assertFalse(Core.cropCanvas(0, 1, 3, 1))
        assertFalse(Core.resizeImage(6, 4, true))
        assertFalse(Core.flipCanvas(false))
        assertFalse(Core.rotateCanvas(true))
        assertEquals(before, Core.info())
        assertTrue(Core.redo())
        assertTrue(Core.undo())
        assertTrue(Core.resizeCanvas(4, 3, 0, 0))
        assertTrue(Core.cropCanvas(0, 0, 2, 2))
        assertEquals(before.layers, Core.info().layers)
    }
}
