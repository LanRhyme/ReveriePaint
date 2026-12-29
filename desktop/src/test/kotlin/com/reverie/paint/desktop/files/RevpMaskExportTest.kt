// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.JdkProjectXml
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.readEntry
import java.util.zip.ZipFile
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

    @Test fun onePixelCanvasRoundTripsOnlyRepresentableDefaultsAndExpandsWithTheSameCoverage() {
        for (value in listOf(-1, black)) {
            install(intArrayOf(value), defaultBlack = value == black)
            DocumentFiles.save(file)
            assertTrue(Core.newDocument(2, 2))
            assertTrue(DocumentFiles.open(file))
            assertEquals(value == black, Core.info().layers.single().node.maskDefaultBlack)
            assertTrue(Core.resizeCanvas(3, 1, 1, 0))
            assertContentEquals(IntArray(3) { value }, pixels(0, mask = true))
        }
    }

    @Test fun unsupportedMasksPreserveBothExistingAndAbsentDestinationsAndStillSaveAsOra() {
        install(intArrayOf(black, gray), defaultBlack = true)
        DocumentFiles.save(file)
        val original = file.readBytes()
        val absent = directory.resolve("absent.revp")
        for ((mask, defaultBlack) in listOf(
            intArrayOf(black, -1) to false, intArrayOf(-1, -1) to true,
            intArrayOf(gray) to true, intArrayOf(black, red) to true,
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
