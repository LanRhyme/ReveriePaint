// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.JdkProjectXml
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.readEntry
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import org.json.JSONObject
import org.w3c.dom.Element

class RevpMaskExportTest {
    private val directory = createTempDirectory("revp-mask-export-").toFile()
    private val file = directory.resolve("drawing.revp")
    private val black = 0xff000000.toInt()
    private val gray = 0xff808080.toInt()
    private val red = 0xffff0000.toInt()

    @AfterTest fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun pixels(index: Int, mask: Boolean = false) =
        IntArray(Core.info().width).also { assertTrue(Core.readLayer(index, it, mask)) }

    @Test fun maskAndFilterOccupySeparatePhysicalSlotsAndOnlyTheMaskOwnsAPng() {
        val ink = intArrayOf(red, black, -1)
        val mask = intArrayOf(black, gray, -1)
        val top = intArrayOf(0, 0, red)
        val node = LayerNode(
            maskEnabled = true, maskSelected = true, maskDefaultBlack = true, maskLocked = true,
            maskName = "Light & 影", maskOpacity = 73,
        )
        val filter = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode())
        val layers = listOf(
            LayerInfo(0, "Ink", true, 255, node = node),
            LayerInfo(1, "Invert", true, 255, node = filter),
            LayerInfo(2, "Top", true, 255),
        )
        assertTrue(Core.replaceDocument(
            3, 1, layers, arrayOf(ink, intArrayOf(), top), 0, arrayOf(mask, null, null),
        ))
        val projection = IntArray(3).also { assertTrue(Core.render(it)) }
        // The first save selects the mask. Overwrite the same file selecting the host and the layer above.
        for ((physical, active) in listOf(2 to 0, 1 to 0, 4 to 2)) {
            if (physical != 2) assertTrue(Core.selectLayer(active))
            DocumentFiles.save(file)
            ZipFile(file).use { zip ->
                val meta = JSONObject(zip.readEntry("meta.json").decodeToString())
                assertEquals(5, meta.getInt("layerCount"))
                assertEquals(physical, meta.getInt("selectedLayerIndex"))
                assertEquals(physical, meta.getInt("activeLayerIndex"))
                val rows = meta.getJSONArray("layers")
                assertEquals(listOf(0, 0, 10, 3, 0), List(rows.length()) { rows.getJSONObject(it).getInt("nodeType") })
                val row = rows.getJSONObject(2)
                assertEquals(2, row.getInt("index"))
                assertEquals(1, row.getInt("depth"))
                assertEquals(node.maskName, row.getString("name"))
                assertTrue(row.getBoolean("locked"))
                assertEquals(73 / 255.0, row.getDouble("opacity"), 1e-8)
                val tree = JdkProjectXml.read(zip.readEntry("layers.xml"), "layers")
                val masks = tree.getElementsByTagName("transparencymask")
                assertEquals(1, masks.length)
                val child = masks.item(0) as Element
                assertEquals("layer_001.png", (child.parentNode as Element).getAttribute("filename"))
                assertEquals("layer_002.png", child.getAttribute("filename"))
                assertEquals("73", child.getAttribute("opacity"))
                assertNull(zip.getEntry("layer_003.png"))
                assertNotNull(zip.getEntry("layer_004.png"))
                val image = ImageIO.read(zip.readEntry("layer_002.png").inputStream())
                assertEquals(3, image.width)
                assertEquals(1, image.height)
                // Read samples directly so a Gray8 stream does not get an sRGB transfer curve.
                for (x in mask.indices) {
                    assertEquals(255, image.getRGB(x, 0) ushr 24)
                    for (channel in 0 until image.colorModel.numColorComponents) {
                        assertEquals(mask[x] and 255, image.raster.getSample(x, 0, channel))
                    }
                }
            }
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(file))
            val doc = Core.info()
            assertEquals(active, doc.active)
            assertEquals(layers.map { it.name }, doc.layers.map { it.name })
            assertEquals(node.copy(maskSelected = physical == 2), doc.layers[0].node)
            assertEquals(filter, doc.layers[1].node)
            assertContentEquals(ink, pixels(0))
            assertContentEquals(mask, pixels(0, mask = true))
            assertContentEquals(top, pixels(2))
            assertContentEquals(projection, IntArray(3).also { assertTrue(Core.render(it)) })
        }
    }

    private fun install(mask: IntArray, defaultBlack: Boolean) {
        val node = LayerNode(maskEnabled = true, maskDefaultBlack = defaultBlack)
        val layers = listOf(LayerInfo(0, "Masked", true, 255, node = node))
        assertTrue(Core.replaceDocument(mask.size, 1, layers, arrayOf(IntArray(mask.size) { red }), 0, arrayOf(mask)))
    }

    @Test fun onePixelCanvasWithMatchingBlackOrWhiteDefaultNeedsNoExtension() {
        for (value in listOf(-1, black)) {
            install(intArrayOf(value), defaultBlack = value == black)
            assertFalse(DocumentFiles.saveProjectWithReport(file, null).maskDefaults)
            assertTrue(Core.newDocument(2, 2))
            assertTrue(DocumentFiles.open(file))
            assertEquals(value == black, Core.info().layers.single().node.maskDefaultBlack)
            assertTrue(Core.resizeCanvas(3, 1, 1, 0))
            assertContentEquals(IntArray(3) { value }, pixels(0, mask = true))
        }
    }

    @Test fun editedMasksPreserveTheirDefaultAcrossOverwriteAndCanvasExpansion() {
        for (mask in listOf(
            intArrayOf(black, gray, -1), intArrayOf(-1, -1), intArrayOf(black), intArrayOf(-1), intArrayOf(gray),
        )) for (defaultBlack in listOf(false, true)) {
            install(mask, defaultBlack)
            val padding = if (defaultBlack) black else -1
            val explicit = if (mask.size == 1) mask.single() != padding else mask.any { it != -1 } != defaultBlack
            val saved = DocumentFiles.saveProjectWithReport(file, null)
            assertEquals(explicit, saved.maskDefaults)
            assertTrue(Core.newDocument(2, 2))
            assertTrue(DocumentFiles.open(file))
            assertEquals(defaultBlack, Core.info().layers.single().node.maskDefaultBlack)
            assertContentEquals(mask, pixels(0, true))
            // Replacing a verified project keeps the override. Another document can remove it.
            assertEquals(explicit, DocumentFiles.saveProjectWithReport(file, saved.version).maskDefaults)
            assertTrue(Core.resizeCanvas(mask.size + 2, 1, 1, 0))
            assertContentEquals(intArrayOf(padding) + mask + padding, pixels(0, true))
        }
    }

    @Test fun maskedGroupAndChildUseSeparateDefaultsWithoutOverwritingVerifiedPaperPixels() {
        val ink = LayerNode(depth = 1, maskEnabled = true)
        val group = LayerNode(LayerKind.Group, maskEnabled = false, maskDefaultBlack = true)
        val paper = LayerInfo(0, "Paper", true, 255, locked = true, alphaLocked = true, isBackground = true)
        val layers = listOf(paper, LayerInfo(0, "Ink", true, 255, node = ink), LayerInfo(0, "Group", true, 255, node = group))
        val white = intArrayOf(-1, -1)
        assertTrue(Core.replaceDocument(2, 1, layers, arrayOf(white, intArrayOf(red, red), IntArray(0)), 1,
            arrayOf(null, intArrayOf(black, gray), white)))
        assertTrue(DocumentFiles.saveProjectWithReport(file, null).maskDefaults)
        assertTrue(Core.newDocument(2, 1))
        assertTrue(DocumentFiles.open(file))
        assertContentEquals(white, pixels(0))
        assertTrue(Core.info().layers.first().isBackground)
        assertTrue(Core.resizeCanvas(4, 1, 1, 0))
        assertContentEquals(intArrayOf(-1, black, gray, -1), pixels(1, true))
        assertContentEquals(intArrayOf(black, -1, -1, black), pixels(2, true))
    }

    @Test fun explicitDefaultsNeverAuthorizeReplacingTruncatedOrColoredMaskDevices() {
        install(intArrayOf(gray, -1), defaultBlack = false)
        DocumentFiles.save(file)
        val entries = ZipFile(file).use { zip -> zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) } }
        assertTrue(Core.newDocument(4, 4))
        val before = Core.info()
        for (mask in listOf(intArrayOf(black), intArrayOf(red, gray), intArrayOf(0, gray))) {
            val image = BufferedImage(mask.size, 1, BufferedImage.TYPE_INT_ARGB)
            image.setRGB(0, 0, mask.size, 1, mask, 0, mask.size)
            val encoded = ByteArrayOutputStream().apply { assertTrue(ImageIO.write(image, "png", this)) }
            ZipOutputStream(file.outputStream()).use { zip ->
                for ((name, data) in entries) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(if (name == "layer_002.png") encoded.toByteArray() else data)
                    zip.closeEntry()
                }
            }
            val bad = file.readBytes()
            assertFailsWith<FileFailure> { DocumentFiles.open(file) }
            assertEquals(before, Core.info())
            assertFailsWith<FileFailure> { DocumentFiles.save(file) }
            assertContentEquals(bad, file.readBytes())
        }
    }

    @Test fun unsupportedMasksPreserveBothExistingAndAbsentDestinationsAndStillSaveAsOra() {
        install(intArrayOf(black, gray), defaultBlack = true)
        DocumentFiles.save(file)
        val original = file.readBytes()
        val absent = directory.resolve("absent.revp")
        for ((mask, defaultBlack) in listOf(
            intArrayOf(black, red) to true,
            intArrayOf(black, 0x80808080.toInt()) to true, intArrayOf(0, -1) to true,
        )) {
            install(mask, defaultBlack)
            val before = Core.info()
            for (target in listOf(file, absent)) {
                assertEquals(FileError.REVP_MASK, assertFailsWith<FileFailure> { DocumentFiles.save(target) }.issue)
                assertEquals(before, Core.info())
            }
            assertFalse(absent.exists())
            assertContentEquals(original, file.readBytes())
            val ora = directory.resolve("recovery.ora")
            DocumentFiles.save(ora)
            assertTrue(Core.newDocument(2, 2))
            assertTrue(DocumentFiles.open(ora))
            assertEquals(defaultBlack, Core.info().layers.single().node.maskDefaultBlack)
            assertContentEquals(mask, pixels(0, mask = true))
        }
    }
}
