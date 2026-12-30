// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

class PassThroughArchiveTest {
    private val limits = RasterLimits(64, 4096, 8, 32768, 128)
    private val codec = ProjectArchiveCodec(limits, JdkProjectXml)
    private val file = Files.createTempFile("pass-through", ".zip").toFile()
    private val folder = RasterLayer(
        "Folder", true, 112, blendMode = "multiply",
        node = LayerNode(LayerKind.Group, depth = 1, alpha = LayerAlpha.Inherit, passThrough = true),
    )
    private val paint = RasterLayer("Paint", true, 255)
    private val doc = RasterDocument(2, 2, listOf(
        paint,
        paint.copy(node = LayerNode(depth = 2)),
        folder,
        RasterLayer("Outer", true, 255, node = LayerNode(LayerKind.Group)),
    ), 2)

    @AfterTest fun clean() { file.delete() }

    private fun ZipOutputStream.plane(index: Int) {
        putNextEntry(ZipEntry(RasterFormat.ORA.layerPath(index)))
        write(0)
        closeEntry()
    }

    @Test fun oraUsesStandardPassThroughAndRestoresInactiveGroupProperties() {
        for (alpha in listOf(LayerAlpha.Normal, LayerAlpha.Inherit)) {
            val group = folder.copy(node = folder.node.copy(alpha = alpha))
            val document = doc.copy(layers = doc.layers.toMutableList().apply { set(2, group) })
            ZipOutputStream(file.outputStream()).use {
                codec.writeManifest(it, RasterFormat.ORA, document)
                it.plane(0)
                it.plane(1)
            }
            codec.open(file).use { zip ->
                val tree = JdkProjectXml.read(zip.readEntry("stack.xml"), "image")
                val stack = tree.children("stack").single()
                val outer = stack.children("stack", 2, "layer").first()
                assertEquals("isolate", outer.getAttribute("isolation"))
                val inner = outer.children("stack").single()
                assertEquals("auto", inner.getAttribute("isolation"))
                assertEquals("1", inner.getAttribute("opacity"))
                assertEquals("svg:src-over", inner.getAttribute("composite-op"))
                val restored = codec.readManifest(zip, RasterFormat.ORA)
                assertTrue(restored.editable)
                assertEquals(document, restored.document)
            }
        }
    }

    @Test fun oraNestedGroupRestoresItsOwnMaskAndInactiveProperties() {
        for (enabled in listOf(true, false)) {
            val mask = folder.node.copy(
                maskEnabled = enabled, maskSelected = true, maskLocked = true, maskName = "Cloud & sky",
                maskDefaultBlack = true, maskOpacity = 96, maskUuid = "4feca127-be7a-424f-8828-4f1e93b8a16e",
            )
            val document = doc.copy(layers = doc.layers.toMutableList().apply { set(2, folder.copy(node = mask)) })
            ZipOutputStream(file.outputStream()).use {
                codec.writeManifest(it, RasterFormat.ORA, document)
                it.plane(0)
                it.plane(1)
                it.metadata(oraMaskPath(2), byteArrayOf(1))
            }
            codec.open(file).use { zip ->
                val restored = codec.readManifest(zip, RasterFormat.ORA)
                assertTrue(restored.editable)
                assertEquals(document, restored.document)
                assertEquals(LayerSource("", maskPath = oraMaskPath(2)), restored.sources[2])
            }
        }
    }

    @Test fun kraStreamsIsolatedGroupMaskWithoutInventingAGroupPaintDevice() {
        val mask = folder.node.copy(passThrough = false, maskEnabled = true, maskSelected = true,
            maskName = "Fog", maskLocked = true)
        fun masked(node: LayerNode) = doc.copy(layers = doc.layers.toMutableList().apply {
            set(2, folder.copy(node = node))
        })
        val document = masked(mask)
        val coverage = intArrayOf(-1, 0xff000000.toInt(), 0xff808080.toInt(), -1)
        val paintPixels = intArrayOf(0x7faabbcc, 0, -1, 1)
        ZipOutputStream(file.outputStream()).use {
            codec.writeKra(it, document, RasterMetadata(), IntArray(4)) { index, isMask, pixels ->
                if (isMask) {
                    assertEquals(2, index)
                    coverage.copyInto(pixels)
                } else {
                    assertTrue(index in 0..1)
                    paintPixels.copyInto(pixels)
                }
            }
        }
        val restored = codec.readKra(file) { assertEquals(5, it.planeCount) }
        assertEquals(document, restored.document.copy(layers = restored.document.layers.map { it.copy(uuid = null) }))
        assertContentEquals(coverage, restored.masks!![2])
        assertTrue(restored.pixels[2].isEmpty())
        assertContentEquals(paintPixels, restored.pixels[1])
        assertFalse(LayerBlend.Normal.canWritePsd(mask.copy(alpha = LayerAlpha.Normal)))
        for (bad in listOf(mask.copy(passThrough = true), mask.copy(maskDefaultBlack = true),
            mask.copy(maskOpacity = 254), mask.copy(alpha = LayerAlpha.Clip))) {
            assertFalse(masked(bad).canExportKra())
        }
    }

    @Test fun kraUsesItsOwnPassThroughAttributeAndKeepsNestedGroupState() {
        ZipOutputStream(file.outputStream()).use {
            codec.writeKra(it, doc, RasterMetadata(), IntArray(4)) { _, _, pixels -> pixels.fill(-1) }
        }
        codec.open(file).use {
            val bytes = it.readEntry("maindoc.xml")
            val restored = readKraManifest(bytes, limits, JdkProjectXml).project.document
            limits.validate(restored)
            assertEquals(doc, restored.copy(layers = restored.layers.map { layer -> layer.copy(uuid = null) }))
        }
    }

    private fun readOra(attributes: String): RasterProject {
        val xml = """<image version="0.0.3" w="2" h="2" xmlns:reverie="$EXTENSION">
            <stack><stack name="Folder" $attributes><layer src="data/layer0.png"/></stack></stack></image>"""
        ZipOutputStream(file.outputStream()).use {
            it.writeMimeType(RasterFormat.ORA.mime)
            it.metadata("stack.xml", xml.encodeToByteArray())
            it.plane(0)
        }
        return codec.open(file).use { codec.readManifest(it, RasterFormat.ORA) }
    }

    @Test fun oraReadsLegacyIsolatedGroupsAndRejectsAmbiguousOrConflictingStacks() {
        val legacy = readOra("")
        assertFalse(legacy.editable)
        assertFalse(legacy.document.layers.last().node.passThrough)
        assertTrue(readOra("isolation='auto'").document.layers.last().node.passThrough)
        val saved = "reverie:group-opacity='127' reverie:group-composite-op='svg:screen'"
        for (attr in listOf(
            "isolation='unknown'", "isolation='auto' opacity='0.5'", "isolation='auto' composite-op='svg:screen'",
            "isolation='isolate' $saved", "isolation='auto' reverie:group-opacity='123'",
            "isolation='auto' $saved opacity='0.2'", "isolation='auto' ${saved.replace("127", "256")}",
        )) assertFailsWith<ProjectFormatException>(attr) { readOra(attr) }
    }

    @Test fun onlyGroupsCanBePassThrough() {
        val invalid = doc.copy(layers = listOf(paint.copy(node = LayerNode(passThrough = true))), active = 0)
        assertFailsWith<ProjectFormatException> { limits.validate(invalid) }
    }
}
