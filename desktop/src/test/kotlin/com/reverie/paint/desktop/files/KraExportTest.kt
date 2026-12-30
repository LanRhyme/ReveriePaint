// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterSelection
import com.reverie.paint.document.readEntry
import com.reverie.paint.model.AuthorProfile
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class KraExportTest {
    private val folder = createTempDirectory("kra-export").toFile()
    private val file = folder.resolve("Export.KrA")

    @AfterTest fun cleanup() {
        Core.closeDocument()
        folder.deleteRecursively()
    }

    @Test fun linkedClonesKeepTheirSourceThroughRenameReorderAndReopen() {
        val layers = listOf(
            LayerInfo(0, "Repeat", true, 255, node = LayerNode(LayerKind.Clone, 1, 3)),
            LayerInfo(0, "Folder", true, 255, node = LayerNode(LayerKind.Group)),
            LayerInfo(0, "Ink", false, 255),
            LayerInfo(0, "Ink", false, 255, node = LayerNode(maskEnabled = true, maskName = "Hidden")),
            LayerInfo(0, "Second", false, 176, node = LayerNode(LayerKind.Clone, argument = 3)),
        )
        val ink = IntArray(6) { 0xff102030.toInt() }
        val pixels = arrayOf(IntArray(0), IntArray(0), IntArray(6) { -1 }, ink, IntArray(0))
        val black = IntArray(6) { 0xff000000.toInt() }
        assertTrue(Core.replaceDocument(3, 2, layers, pixels, 4, arrayOf(null, null, null, black, null)))
        DocumentFiles.export(file)
        ZipFile(file).use { zip ->
            val xml = zip.readEntry("maindoc.xml").decodeToString()
            assertEquals(2, """nodetype="clonelayer"""".toRegex().findAll(xml).count())
            assertEquals(2, """clonetype="1"""".toRegex().findAll(xml).count())
            for (index in listOf(0, 4)) assertNull(zip.getEntry("Artwork/layers/layer$index"))
        }
        assertTrue(Core.newDocument(1, 1))
        assertFalse(DocumentFiles.open(file))
        assertEquals(4, Core.info().active)
        fun checkLinks(source: Int, expected: IntArray) {
            val current = Core.info().layers
            for (index in listOf(0, 4)) {
                assertEquals(LayerKind.Clone, current[index].node.kind)
                assertEquals(source, current[index].node.argument)
            }
            assertTrue(Core.render(pixels[2]))
            assertContentEquals(expected, pixels[2])
        }
        checkLinks(3, ink)
        assertTrue(Core.renameLayer(3, "Source <&>"))
        assertTrue(Core.moveLayer(3, 2))
        checkLinks(2, ink)
        assertTrue(Core.setLayerVisible(2, true))
        assertTrue(Core.selectLayer(2))
        assertTrue(Core.fillLayerForeground(2, -1, 1f))
        checkLinks(2, IntArray(6) { -1 })
        assertTrue(Core.undo())
        checkLinks(2, ink)
        val copy = folder.resolve("Again.kra")
        DocumentFiles.export(copy)
        assertFalse(DocumentFiles.open(copy))
        assertEquals("Source <&>", Core.info().layers[2].name)
        checkLinks(2, ink)
    }

    @Test fun independentLocalSelectionsAndTransparencyCoexistAcrossGroupAndTileBoundaries() {
        val width = 65
        val height = 66
        val area = width * height
        val layers = listOf(
            LayerInfo(0, "Ink", true, 255, node = LayerNode(depth = 1, maskEnabled = true, maskName = "Wash")),
            LayerInfo(0, "Group", true, 255, node = LayerNode(LayerKind.Group)),
            LayerInfo(0, "Ink", true, 255),
        )
        val selections = listOf(
            RasterSelection("local-1", "Area & <ink>", 0),
            RasterSelection("local-2", "Area & <ink>", 0),
            RasterSelection("local-3", "Outside", 2),
        )
        val coverage = arrayOf(
            ByteArray(area) { it.toByte() }, ByteArray(area) { if (it == area - 1) -1 else 0 },
            ByteArray(area) { if (it == 0) 88 else 0 },
        )
        val pixels = arrayOf(IntArray(area) { -1 }, IntArray(0), IntArray(area))
        val alpha = IntArray(area) { if (it == 0) 0xff707070.toInt() else -1 }
        assertTrue(Core.replaceDocument(
            width, height, layers, pixels, 2, arrayOf(alpha, null, null), selections, coverage,
        ))
        val before = Core.info()
        DocumentFiles.export(file)
        assertEquals(before, Core.info())
        ZipFile(file).use { zip ->
            val xml = zip.readEntry("maindoc.xml").decodeToString()
            assertEquals(3, "nodetype=\"selectionmask\"".toRegex().findAll(xml).count())
            assertContentEquals(byteArrayOf(-1), zip.readEntry("Artwork/layers/mask0.pixelselection.defaultpixel"))
            for (i in 3..5) assertContentEquals(
                byteArrayOf(0), zip.readEntry("Artwork/layers/mask$i.pixelselection.defaultpixel"),
            )
        }
        assertTrue(Core.newDocument(1, 1))
        assertFalse(DocumentFiles.open(file))
        assertEquals(2, Core.info().active)
        val saved = Core.storedSelections()
        assertEquals(3, saved.map { it.id }.distinct().size)
        assertEquals(selections.map { it.name to it.hostIndex }, saved.map { it.name to it.hostIndex })
        saved.forEachIndexed { index, item ->
            assertContentEquals(coverage[index], Core.storedSelectionMask(item.id))
        }
        val restored = IntArray(area)
        assertTrue(Core.readLayer(0, restored, mask = true))
        assertContentEquals(alpha, restored)
    }

    @Test fun editableGroupAndMaskReopenWithStraightPixelsAndMatchingPreview() {
        val node = LayerNode(depth = 1, maskEnabled = true, maskLocked = true, maskName = "Coverage & ink")
        val layers = listOf(
            LayerInfo(0, "Paper", true, 255, locked = true, isBackground = true),
            LayerInfo(0, "Ink <&> 🍃", true, 187, blendMode = "multiply", alphaLocked = true, node = node,
                uuid = "{42319f9d-14be-4c88-b0c3-8e174806abe2}", colorLabel = 7),
            LayerInfo(0, "Studies", true, 213, node = LayerNode(LayerKind.Group)),
            LayerInfo(0, "Hidden", false, 60),
        )
        val paint = arrayOf(
            intArrayOf(-1, -1, -1), intArrayOf(0x00010203, 0x7f443322, 0xffaa4433.toInt()),
            IntArray(0), intArrayOf(0x00fedcba, 0x12345678, -1),
        )
        val mask = intArrayOf(-1, 0xff808080.toInt(), 0xff000000.toInt())
        assertTrue(Core.replaceDocument(3, 1, layers, paint, 1, arrayOf(null, mask, null, null)))
        val before = Core.info()
        val merged = IntArray(3).also { assertTrue(Core.render(it)) }
        DocumentFiles.export(file, 600, AuthorProfile(name = "Amy & Kai", copyright = "<test>"))
        assertEquals(before, Core.info())
        ZipFile(file).use { zip ->
            val first = zip.entries().nextElement()
            assertEquals("mimetype", first.name)
            assertEquals(ZipEntry.STORED, first.method)
            assertEquals("application/x-krita", zip.readEntry(first.name).decodeToString())
            val author = zip.readEntry("documentinfo.xml").decodeToString()
            assertTrue("Amy &amp; Kai" in author && "&lt;test&gt;" in author)
            assertContentEquals(byteArrayOf(-1), zip.readEntry("Artwork/layers/mask1.pixelselection.defaultpixel"))
            assertNull(zip.getEntry("Artwork/layers/layer2"))
            val png = ImageIO.read(zip.readEntry("mergedimage.png").inputStream())
            assertContentEquals(merged, png.getRGB(0, 0, 3, 1, null, 0, 3))
        }
        assertNotNull(readRecentPreview(file)?.image)
        Core.closeDocument()
        val opened = DocumentFiles.load(file)
        assertFalse(opened.writable)
        assertEquals(600, opened.metadata.dpi)
        val restored = Core.info()
        assertEquals(1, restored.active)
        assertEquals(layers, restored.layers.mapIndexed { i, layer ->
            layer.copy(id = 0, uuid = layer.uuid.takeIf { layers[i].uuid != null })
        })
        for (i in listOf(0, 1, 3)) {
            assertContentEquals(paint[i], IntArray(3).also { assertTrue(Core.readLayer(i, it)) })
        }
        assertContentEquals(mask, IntArray(3).also { assertTrue(Core.readLayer(1, it, mask = true)) })
        assertContentEquals(merged, IntArray(3).also { assertTrue(Core.render(it)) })
    }

    @Test fun neverReplaceAnExistingKraOrPublishInvalidDpiOrStaleDestinations() {
        assertTrue(Core.newDocument(4, 3))
        val failure = assertFailsWith<FileFailure> { DocumentFiles.export(file, 1201) }
        assertEquals(FileError.LIMIT, failure.issue)
        assertFalse(file.exists())
        val stale = FileVersion.observe(file)
        assertTrue(file.createNewFile())
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            DocumentFiles.export(file, 300, null, stale)
        }.issue)
        assertEquals(0L, file.length())
        DocumentFiles.export(file, null, AuthorProfile(enabled = false, name = "DoNotShare"))
        val original = file.readBytes()
        ZipFile(file).use { assertFalse("DoNotShare" in it.readEntry("documentinfo.xml").decodeToString()) }
        assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { DocumentFiles.export(file) }.issue)
        assertContentEquals(original, file.readBytes())
        assertEquals(listOf(file), folder.listFiles()!!.toList())
    }

    @Test fun rejectSavedSelectionsAndNonPortableMasksBeforePublishingAnyBytes() {
        val layer = LayerInfo(0, "Ink", true, 255)
        val paint = arrayOf(intArrayOf(-1))
        fun reject() {
            assertEquals(FileError.KRA_FEATURES, assertFailsWith<FileFailure> { DocumentFiles.export(file) }.issue)
            assertTrue(folder.listFiles()!!.isEmpty())
        }
        assertTrue(Core.replaceDocument(
            1, 1, listOf(layer), paint, 0, selections = listOf(RasterSelection("id", "Area")),
            selectionMasks = arrayOf(byteArrayOf(-1)),
        ))
        reject()
        for (node in listOf(
            LayerNode(maskEnabled = true, maskOpacity = 137),
            LayerNode(maskEnabled = true, maskDefaultBlack = true),
        )) {
            assertTrue(Core.replaceDocument(1, 1, listOf(layer.copy(node = node)), paint, 0, arrayOf(intArrayOf(-1))))
            reject()
        }
    }
}
