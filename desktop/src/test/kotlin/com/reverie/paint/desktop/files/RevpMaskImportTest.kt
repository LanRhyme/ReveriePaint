// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.NodeAction
import java.awt.Transparency
import java.awt.color.ColorSpace
import java.awt.image.BufferedImage
import java.awt.image.ComponentColorModel
import java.awt.image.DataBuffer
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class RevpMaskImportTest {
    private val directory = createTempDirectory("revp-mask-").toFile()
    private val file = directory.resolve("android.revp")
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val black = 0xff000000.toInt()
    private val gray = 0xff808080.toInt()

    @AfterTest fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun png(vararg colors: Int, type: Int = BufferedImage.TYPE_INT_ARGB): ByteArray {
        val image = BufferedImage(colors.size, 1, type)
        if (type == BufferedImage.TYPE_BYTE_GRAY) {
            // Gray8 stores coverage directly. setRGB and getRGB would apply a transfer curve.
            colors.forEachIndexed { x, sample -> image.raster.setSample(x, 0, 0, sample and 255) }
        } else {
            image.setRGB(0, 0, colors.size, 1, colors, 0, colors.size)
        }
        return ByteArrayOutputStream().apply { assertTrue(ImageIO.write(image, "png", this)) }.toByteArray()
    }

    // Native XML nests the mask. Its flat JSON row and PNG still consume physical index 2.
    private fun archive(mask: ByteArray?, fill: Boolean = false, selected: Int = 2, visible: Boolean = true) {
        val meta = """
            {"appName":"ReveriePaint","version":1,"width":3,"height":1,"colorDepth":8,"colorMode":"RGB",
             "layerCount":4,"selectedLayerIndex":$selected,"activeLayerIndex":$selected,"layers":[
              {"index":0,"name":"Paper","nodeType":0,"depth":0,"background":true,
               "locked":true,"alphaLocked":true,"visible":false},
              {"index":1,"name":"Ink","nodeType":${if (fill) 2 else 0},"depth":0},
              {"index":2,"name":"Edge & 光","nodeType":10,"depth":1,"visible":$visible,
               "locked":true,"opacity":${73 / 255.0},"blendMode":"normal","colorLabel":0,"background":false,
               "alphaLocked":false,"clipped":false,"alphaInherited":false,"isGroup":false,"isStrokeLayer":false},
              {"index":3,"name":"Top","nodeType":0,"depth":0,"visible":false}]}
        """.trimIndent()
        val attributes = if (fill) "is_fill='1' fill_color='${red.toUInt()}'" else ""
        val xml = """
            <layers>
              <paintlayer name="Paper" filename="layer_000.png" background="1" locked="1" alpha_locked="1" visible="0"/>
              <paintlayer name="Ink" filename="layer_001.png" $attributes>
                <transparencymask name="Edge &amp; 光" filename="layer_002.png" opacity="73" locked="1"
                    visible="${if (visible) 1 else 0}" color_label="0" x="0" y="0"
                    alpha_locked="0" clipped="0" inherit_alpha="0" background="0"/>
              </paintlayer>
              <paintlayer name="Top" filename="layer_003.png" visible="0"/>
            </layers>
        """.trimIndent()
        ZipOutputStream(file.outputStream()).use { zip ->
            fun entry(path: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("meta.json", meta.encodeToByteArray())
            entry("layers.xml", xml.encodeToByteArray())
            entry("layer_000.png", png(-1, -1, -1))
            entry("layer_001.png", png(blue, red, red))
            if (mask != null) entry("layer_002.png", mask)
            entry("layer_003.png", png(red, blue, 0))
        }
    }

    private fun pixels(index: Int, mask: Boolean = false) =
        IntArray(3).also { assertTrue(Core.readLayer(index, it, mask)) }

    @Test fun nestedMaskKeepsItsOwnTargetAttributesAndRawCoverageAcrossPngFormats() {
        for (type in listOf(BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_BYTE_GRAY)) {
            archive(png(black, gray, -1, type = type))
            assertFalse(DocumentFiles.open(file))
            val doc = Core.info()
            assertEquals(listOf("Paper", "Ink", "Top"), doc.layers.map { it.name })
            assertEquals(1, doc.active)
            val host = doc.layers[1]
            assertEquals(LayerKind.Paint, host.node.kind)
            assertTrue(host.node.maskSelected)
            assertTrue(host.node.maskLocked)
            assertEquals(true, host.node.maskEnabled)
            assertEquals("Edge & 光", host.node.maskName)
            assertEquals(73, host.node.maskOpacity)
            assertTrue(host.node.maskDefaultBlack)
            assertFalse(host.locked)
            assertEquals(255, host.opacity)
            assertContentEquals(intArrayOf(blue, red, red), pixels(1))
            assertContentEquals(intArrayOf(black, gray, -1), pixels(1, mask = true))
            assertContentEquals(intArrayOf(red, blue, 0), pixels(2))
            assertEquals(0, Core.pick(0, 0))
            assertEquals(0x80ff0000.toInt(), Core.pick(1, 0))
            assertEquals(red, Core.pick(2, 0))
        }
    }

    @Test fun disabledMaskOnPaintedFillDoesNotShiftTheSelectedLayerOrAllowSourceOverwrite() {
        archive(png(black, gray, -1), fill = true, selected = 3, visible = false)
        val original = file.readBytes()
        assertFalse(DocumentFiles.open(file))
        val doc = Core.info()
        assertEquals(2, doc.active)
        assertEquals("Top", doc.layers[doc.active].name)
        val host = doc.layers[1]
        assertEquals(LayerKind.PaintedFill, host.node.kind)
        assertEquals(red, host.node.argument)
        assertEquals(blue, host.paintedFillColor)
        assertEquals(false, host.node.maskEnabled)
        assertFalse(host.node.maskSelected)
        assertContentEquals(intArrayOf(blue, red, red), pixels(1))
        assertContentEquals(intArrayOf(black, gray, -1), pixels(1, mask = true))
        assertEquals(blue, Core.pick(0, 0))
        val copy = directory.resolve("copy.revp")
        DocumentFiles.save(copy)
        assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { DocumentFiles.save(file) }.issue)
        assertContentEquals(original, file.readBytes())
        assertTrue(Core.newDocument(1, 1))
        assertTrue(DocumentFiles.open(copy))
        val reopened = Core.info()
        assertEquals(doc.active, reopened.active)
        assertEquals(doc.layers.map { it.name }, reopened.layers.map { it.name })
        assertTrue(reopened.layers.first().isBackground)
        assertFalse(reopened.layers.first().visible)
        assertEquals(host.node, reopened.layers[1].node)
        assertContentEquals(intArrayOf(blue, red, red), pixels(1))
        assertContentEquals(intArrayOf(black, gray, -1), pixels(1, mask = true))
        assertContentEquals(intArrayOf(red, blue, 0), pixels(2))
        DocumentFiles.save(copy)
        // Even an otherwise exportable document must not overwrite the Android source.
        assertTrue(Core.editNode(1, NodeAction.LockMask, 0))
        assertTrue(Core.editNode(1, NodeAction.RemoveMask))
        assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { DocumentFiles.save(file) }.issue)
        assertContentEquals(original, file.readBytes())
    }

    @Test fun fullWhiteAndSinglePixelSentinelsRestoreTheNativePaddingDefault() {
        for ((data, value) in listOf(
            png(-1, -1, -1) to -1, png(0) to -1, png(black) to black,
            png(0, -1, 0) to -1, png(0, 0, 0) to black, png(0x01000000) to black,
        )) {
            archive(data, selected = 1)
            assertFalse(DocumentFiles.open(file))
            val node = Core.info().layers[1].node
            assertFalse(node.maskSelected)
            assertEquals(value == black, node.maskDefaultBlack)
            assertContentEquals(IntArray(3) { value }, pixels(1, mask = true))
            assertTrue(Core.resizeCanvas(5, 1, 1, 0))
            val expanded = IntArray(5)
            assertTrue(Core.readLayer(1, expanded, mask = true))
            assertContentEquals(IntArray(5) { value }, expanded)
        }
    }

    @Test fun coloredAndTranslucentSamplesBecomeCoverageInEditableCopiesOnly() {
        archive(png(black, red, 0x80808080.toInt()))
        val original = file.readBytes()
        val expected = intArrayOf(black, 0xff4d4d4d.toInt(), 0xff404040.toInt())
        assertFalse(DocumentFiles.open(file))
        assertContentEquals(expected, pixels(1, mask = true))
        assertEquals(0x4dff0000, Core.pick(1, 0))
        assertEquals(0x40ff0000, Core.pick(2, 0))
        for (extension in listOf("revp", "ora")) {
            val copy = directory.resolve("copy.$extension")
            DocumentFiles.save(copy)
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(copy))
            assertTrue(Core.info().layers[1].node.maskSelected)
            assertContentEquals(expected, pixels(1, mask = true))
            assertContentEquals(intArrayOf(blue, red, red), pixels(1))
            assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { DocumentFiles.save(file) }.issue)
            assertContentEquals(original, file.readBytes())
        }
    }

    @Test fun grayAlphaUsesRawCoverageAndTransparentHolesKeepBlackPadding() {
        val model = ComponentColorModel(
            ColorSpace.getInstance(ColorSpace.CS_GRAY), true, false, Transparency.TRANSLUCENT, DataBuffer.TYPE_BYTE,
        )
        val raster = model.createCompatibleWritableRaster(3, 1)
        raster.setPixels(0, 0, 3, 1, intArrayOf(128, 128, 128, 255, 255, 0))
        val image = BufferedImage(model, raster, false, null)
        archive(ByteArrayOutputStream().apply { assertTrue(ImageIO.write(image, "png", this)) }.toByteArray())
        assertFalse(DocumentFiles.open(file))
        assertContentEquals(intArrayOf(0xff404040.toInt(), gray, black), pixels(1, mask = true))

        archive(png(-1, 0, -1))
        assertFalse(DocumentFiles.open(file))
        assertTrue(Core.info().layers[1].node.maskDefaultBlack)
        assertTrue(Core.resizeCanvas(5, 1, 1, 0))
        val expanded = IntArray(5)
        assertTrue(Core.readLayer(1, expanded, mask = true))
        assertContentEquals(intArrayOf(black, -1, black, -1, black), expanded)
    }

    @Test fun malformedAndUnsupportedMaskImagesLeaveTheLiveDocumentAndFileUntouched() {
        assertTrue(Core.newDocument(2, 2, 0))
        assertTrue(Core.fill(0, 0, red))
        val before = Core.info()
        val image = png(black, gray, -1)
        for (bad in listOf(
            null, image.copyOf(image.size - 8), png(black, -1), png(-1, -1, -1, -1),
            png(gray), png(0x80ffffff.toInt()), png(black, red, -1, type = BufferedImage.TYPE_BYTE_INDEXED),
        )) {
            archive(bad)
            val original = file.readBytes()
            assertFailsWith<IOException> { DocumentFiles.open(file) }
            assertEquals(before, Core.info())
            assertEquals(red, Core.pick(0, 0))
            assertFailsWith<IOException> { DocumentFiles.save(file) }
            assertContentEquals(original, file.readBytes())
        }
    }
}
