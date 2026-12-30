// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.StoredSelectionInfo
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.ClipboardOwner
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.IOException
import kotlin.test.*

class DesktopClipboardTest {
    private val system = Clipboard("isolated")
    private val clipboard = DesktopClipboard { system }
    private val ink = LayerInfo(1, "Ink", true, 255)
    private val red = 0xffe13847.toInt()
    private val blue = 0x010159b3

    @AfterTest fun close() = Core.closeDocument()

    private fun pixels() = Core.info().let { doc ->
        IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(doc.active, it)) }
    }

    private fun external(value: () -> Any) {
        system.setContents(object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
            override fun getTransferData(flavor: DataFlavor): Any {
                if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
                return value()
            }
        }, null)
    }

    private fun read(x: Int, y: Int, width: Int, height: Int, expected: IntArray): DesktopClipboardImage {
        val image = assertNotNull(clipboard.read())
        assertEquals(x, image.x)
        assertEquals(y, image.y)
        assertEquals(width, image.width)
        assertEquals(height, image.height)
        assertContentEquals(expected, image.argb)
        return image
    }

    @Test fun canvasMenuChecksInkInsideTheShapeWithoutReadingOrReplacingTheClipboard() {
        val source = IntArray(16 * 16).also { it[0] = blue }
        assertTrue(Core.replaceDocument(16, 16, listOf(ink), arrayOf(source), 0))
        system.setContents(StringSelection("preserve"), null)
        assertEquals(3, clipboard.capabilities())
        assertTrue(Core.selectEllipse(0, 0, 16, 16))
        val before = Core.info()
        assertEquals(0, clipboard.capabilities())
        assertEquals("preserve", system.getData(DataFlavor.stringFlavor))
        external { fail("Menu must not request external pixels") }
        assertEquals(4, clipboard.capabilities())
        assertEquals(before, Core.info())
        assertContentEquals(source, pixels())
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertEquals(7, clipboard.capabilities())
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertEquals(5, clipboard.capabilities())
        assertNull(DesktopClipboard { error("Clipboard busy") }.capabilities())
    }

    @Test fun canvasMenuHonorsParentLocksAndSelectedMaskInsteadOfThePaintPlane() {
        val child = ink.copy(node = LayerNode(depth = 1))
        val parent = ink.copy(id = 2, name = "Group", locked = true, node = LayerNode(LayerKind.Group))
        assertTrue(Core.replaceDocument(2, 1, listOf(child, parent), arrayOf(intArrayOf(0, blue), intArrayOf()), 0))
        assertEquals(1, clipboard.capabilities())
        assertTrue(clipboard.copy(cut = false))
        assertEquals(5, clipboard.capabilities())
        assertTrue(Core.selectLayer(1))
        assertEquals(4, clipboard.capabilities())
        assertTrue(Core.newDocument(2, 1, 0))
        assertEquals(4, clipboard.capabilities())
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertEquals(7, clipboard.capabilities())
        read(1, 0, 1, 1, intArrayOf(blue))
    }

    @Test fun onlyTheSelectedGroupMaskIsACopyOrCutTarget() {
        val child = ink.copy(node = LayerNode(depth = 1))
        val parent = ink.copy(id = 2, name = "Group", node = LayerNode(LayerKind.Group))
        val data = intArrayOf(red, red)
        assertTrue(Core.replaceDocument(2, 1, listOf(child, parent), arrayOf(data, intArrayOf()), 1))
        assertEquals(0, clipboard.capabilities())
        assertFalse(clipboard.copy(cut = true))
        assertTrue(Core.editNode(1, NodeAction.AddMask))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.fill(0, 0, 0xff000000.toInt()))
        assertTrue(Core.deselect())
        assertEquals(3, clipboard.capabilities())
        assertTrue(Core.editNode(1, NodeAction.LockMask, 1))
        assertEquals(1, clipboard.capabilities())
        assertFalse(clipboard.copy(cut = true))
        assertTrue(Core.editNode(1, NodeAction.LockMask, 0))
        assertTrue(clipboard.copy(cut = true))
        read(0, 0, 2, 1, intArrayOf(0xff000000.toInt(), -1))
        assertTrue(Core.undo())
        assertEquals(0, Core.pick(0, 0))
        assertEquals(red, Core.pick(1, 0))
        assertTrue(Core.selectLayer(1))
        assertFalse(clipboard.copy(cut = false))
        assertEquals(4, clipboard.capabilities())
        assertContentEquals(data, IntArray(2).also { assertTrue(Core.readLayer(0, it)) })
    }

    @Test fun selectedContentKeepsItsTightOriginWhenTheSelectionChangesOrDisappears() {
        val data = IntArray(8 * 6).also {
            it[0] = red
            it[2 * 8 + 3] = blue
            it[3 * 8 + 5] = red
        }
        assertTrue(Core.replaceDocument(8, 6, listOf(ink), arrayOf(data), 0))
        assertTrue(Core.setSelection(1, 1, 6, 4))
        val before = Core.info()
        assertTrue(clipboard.copy(cut = false))
        assertEquals(before, Core.info())
        val expected = intArrayOf(blue, 0, 0, 0, 0, red)
        val exported = assertIs<BufferedImage>(system.getData(DataFlavor.imageFlavor))
        assertEquals(3, exported.width)
        assertEquals(2, exported.height)
        assertContentEquals(expected, exported.getRGB(0, 0, 3, 2, null, 0, 3))
        exported.setRGB(0, 0, red)
        assertTrue(Core.setSelection(0, 0, 1, 1))
        read(3, 2, 3, 2, expected).argb.fill(0)
        assertTrue(Core.deselect())
        read(3, 2, 3, 2, expected)
        assertContentEquals(data, pixels())
    }

    @Test fun copyingWithoutSelectionUsesTheInkBoundsAndExternalTransfersReplaceTheOrigin() {
        val data = IntArray(12 * 8).also { it[9 + 6 * 12] = blue }
        assertTrue(Core.replaceDocument(12, 8, listOf(ink), arrayOf(data), 0))
        assertTrue(clipboard.copy(cut = false))
        read(9, 6, 1, 1, intArrayOf(blue))
        val sameImage = assertIs<BufferedImage>(system.getData(DataFlavor.imageFlavor))
        external { sameImage }
        read(5, 3, 1, 1, intArrayOf(blue))
        val larger = BufferedImage(5, 3, BufferedImage.TYPE_INT_ARGB)
        larger.setRGB(2, 1, red)
        val view = larger.getSubimage(1, 1, 3, 1)
        external { view }
        read(4, 3, 3, 1, intArrayOf(0, red, 0))
        assertTrue(Core.setSelection(2, 1, 1, 1))
        read(2, 1, 3, 1, intArrayOf(0, red, 0))
        assertTrue(Core.deselect())
        assertTrue(clipboard.copy(cut = false))
        read(9, 6, 1, 1, intArrayOf(blue))
        assertTrue(Core.newDocument(5, 5, 0))
        read(2, 2, 1, 1, intArrayOf(blue))
    }

    @Test fun rightAndBottomEdgesKeepTheWholeImageMovableEvenAcrossDocuments() {
        val input = IntArray(20 * 10) { red }
        val source = IntArray(200 * 200)
        for (y in 96..105) input.copyInto(source, y * 200 + 96, 0, 20)
        assertTrue(Core.replaceDocument(200, 200, listOf(ink), arrayOf(source), 0))
        assertTrue(clipboard.copy(cut = false))
        assertTrue(Core.newDocument(100, 100, 0))
        read(80, 90, 20, 10, input)
        assertTrue(Core.setSelection(96, 96, 2, 2))
        external {
            BufferedImage(20, 10, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, 20, 10, input, 0, 20) }
        }
        val info = Core.info()
        val target = intArrayOf(info.active)
        with(read(80, 90, 20, 10, input)) {
            assertTrue(Core.beginClipboardTransform(info.revision, info.layers[info.active].id, argb, width, height, x, y))
        }
        val bounds = intArrayOf(80, 90, 20, 10)
        assertContentEquals(bounds, Core.transformBounds(target, 3))
        assertTrue(Core.applyLayersTransform(target, bounds, -40f, -45f, 1f, 1f, 0f, true, 3))
        val output = pixels()
        assertEquals(200, output.count { it == red })
        for (y in 45..54) for (x in 40..59) assertEquals(red, output[y * 100 + x])
    }

    @Test fun cutCommitsOnlyAfterTheClipboardAcceptsAndUndoesInOneStep() {
        val source = intArrayOf(red, blue, red)
        assertTrue(Core.replaceDocument(3, 1, listOf(ink), arrayOf(source), 0))
        assertTrue(Core.setSelection(1, 0, 1, 1))
        val before = Core.info()
        val busy = object : Clipboard("busy") {
            override fun setContents(contents: Transferable, owner: ClipboardOwner?) {
                throw IllegalStateException("Clipboard unavailable")
            }
        }
        assertFalse(DesktopClipboard { busy }.copy(cut = true))
        assertEquals(before, Core.info())
        assertContentEquals(source, pixels())
        assertTrue(clipboard.copy(cut = true))
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        assertEquals(before.selection, Core.info().selection)
        assertContentEquals(intArrayOf(red, 0, red), pixels())
        read(1, 0, 1, 1, intArrayOf(blue))
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
        assertTrue(Core.redo())
        assertContentEquals(intArrayOf(red, 0, red), pixels())
        read(1, 0, 1, 1, intArrayOf(blue))
    }

    @Test fun cutWithoutSelectionPreservesLowAlphaAndCanBeUndone() {
        val source = intArrayOf(0, blue, 0)
        assertTrue(Core.replaceDocument(3, 1, listOf(ink), arrayOf(source), 0))
        assertTrue(clipboard.copy(cut = true))
        read(1, 0, 1, 1, intArrayOf(blue))
        assertContentEquals(IntArray(3), pixels())
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
        assertNull(Core.info().selection)
    }

    @Test fun menuProbeMatchesTheClippedAlphaOfTheActivePlaneAcrossTileBoundaries() {
        val width = 263
        val other = IntArray(width) { blue }
        for (coverage in listOf(0, 1, 127, 128, 255)) {
            val source = IntArray(width).also { it[257] = 0x01ffffff }
            val mask = ByteArray(width).also { it[61] = -1; it[257] = coverage.toByte(); it[262] = -1 }
            assertTrue(Core.replaceDocument(
                width, 1, listOf(ink, ink.copy(id = 2, name = "Other")), arrayOf(source, other), 0,
                selections = listOf(StoredSelectionInfo("soft", "Soft")), selectionMasks = arrayOf(mask),
            ))
            assertTrue(Core.loadSelection("soft", 0))
            val reference = IntArray(Core.info().selection!!.width)
            assertTrue(Core.copySelection(reference))
            assertEquals(reference.any { it ushr 24 != 0 }, Core.hasCopyablePixels(), "coverage=$coverage")
        }
    }

    @Test fun softSelectionMasksTheClipboardAndTheSourceExactlyOnce() {
        val source = intArrayOf(red, 0, red, red)
        assertTrue(Core.replaceDocument(
            4, 1, listOf(ink), arrayOf(source), 0,
            selections = listOf(StoredSelectionInfo("soft", "Soft")),
            selectionMasks = arrayOf(byteArrayOf(0, 1, 128.toByte(), 0)),
        ))
        assertTrue(Core.loadSelection("soft", 0))
        assertTrue(clipboard.copy(cut = true))
        read(2, 0, 1, 1, intArrayOf(0x80e13847.toInt()))
        assertContentEquals(intArrayOf(red, 0, 0x7fe13847, red), pixels())
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
    }

    @Test fun blankResultsAndProtectedCutsDoNotReplaceThePreviousImage() {
        assertTrue(Core.replaceDocument(2, 1, listOf(ink), arrayOf(intArrayOf(red, 0)), 0))
        assertTrue(clipboard.copy(cut = false))
        assertTrue(Core.setSelection(1, 0, 1, 1))
        val before = Core.info()
        assertFalse(clipboard.copy(cut = false))
        assertFalse(clipboard.copy(cut = true))
        assertEquals(before, Core.info())
        read(0, 0, 1, 1, intArrayOf(red))
        assertTrue(Core.deselect())
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertFalse(clipboard.copy(cut = true))
        val child = ink.copy(node = LayerNode(depth = 1))
        val parent = ink.copy(id = 2, name = "Group", locked = true, node = LayerNode(LayerKind.Group))
        assertTrue(Core.replaceDocument(2, 1, listOf(child, parent), arrayOf(intArrayOf(0, blue), intArrayOf()), 0))
        assertFalse(clipboard.copy(cut = true))
        read(0, 0, 1, 1, intArrayOf(red))
        assertTrue(clipboard.copy(cut = false))
        read(1, 0, 1, 1, intArrayOf(blue))
    }

    @Test fun externalNonImageBrokenTransparentAndOversizedDataCannotStartAPaste() {
        assertTrue(Core.newDocument(6, 3, 0))
        val before = Core.info()
        assertNull(clipboard.read())
        system.setContents(StringSelection("Text"), null)
        assertNull(clipboard.read())
        external { "Image flavor with invalid contents" }
        assertNull(clipboard.read())
        external { throw IOException("Unavailable") }
        assertNull(clipboard.read())
        external { throw OutOfMemoryError("Clipboard transfer failed") }
        assertNull(clipboard.read())
        external { BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, 0x00123456) } }
        assertNull(clipboard.read())
        external { BufferedImage(Core.MAX_SIDE + 1, 1, BufferedImage.TYPE_INT_RGB) }
        assertNull(clipboard.read())
        assertEquals(before, Core.info())
    }
}
