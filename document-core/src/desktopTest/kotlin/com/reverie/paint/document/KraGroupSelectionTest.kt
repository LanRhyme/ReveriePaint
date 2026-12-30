// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.nio.file.Files
import java.util.zip.ZipOutputStream
import kotlin.test.*

class KraGroupSelectionTest {
    private val codec = ProjectArchiveCodec(RasterLimits(32, 1024, 5, 5120, 128), JdkProjectXml)
    private val paint = RasterLayer("Ink", true, 255)
    private val group = RasterLayer("Folder", true, 255, node = LayerNode(LayerKind.Group))

    @Test fun groupSelectionsShareTheKritaStackWithChildrenWithoutChangingTheSelectedDevice() {
        val layers = listOf(
            paint.copy(node = LayerNode(depth = 2)),
            group.copy(node = group.node.copy(depth = 1, maskEnabled = true, maskSelected = true)),
            group.copy(node = group.node.copy(depth = 1)),
            group.copy(node = group.node.copy(passThrough = true)),
        )
        // Use an order unrelated to the layer tree so matching devices by position would fail.
        val selections = listOf(3, 1, 0, 1, 2, 3, 3).mapIndexed { slot, host ->
            RasterSelection("slot$slot", "Selection $slot", host)
        }
        val coverage = selections.mapIndexed { slot, selection ->
            selection.id to byteArrayOf(0, (slot + 1).toByte(), -1, 64)
        }.toMap()
        val transparency = intArrayOf(-1, 0xff000000.toInt(), 0xff808080.toInt(), -1)
        val doc = RasterDocument(2, 2, layers, 1, selections)
        assertTrue(doc.canExportKra())
        val file = Files.createTempFile("group-selections", ".kra").toFile()
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                codec.writeKra(zip, doc, RasterMetadata(), IntArray(4), coverage::getValue) { index, mask, pixels ->
                    assertEquals(if (mask) 1 else 0, index)
                    if (mask) transparency.copyInto(pixels) else pixels.fill(-1)
                }
            }
            codec.openKra(file).use { zip ->
                val xml = zip.readEntry("maindoc.xml").decodeToString()
                // Only the paint layer uses a <masks> wrapper. Krita ignores one on a group.
                assertEquals(1, Regex("<masks>").findAll(xml).count())
            }
            val restored = codec.readKra(file) { assertEquals(5, it.planeCount) }
            assertEquals(doc.active, restored.document.active)
            assertEquals(layers, restored.document.layers.map { it.copy(uuid = null) })
            assertContentEquals(transparency, restored.masks!![1])
            val expected = selections.sortedBy { it.hostIndex }
            assertEquals(expected.size, restored.document.selections.size)
            restored.document.selections.forEachIndexed { index, actual ->
                val original = expected[index]
                assertEquals(original, actual.copy(id = original.id))
                assertContentEquals(coverage.getValue(original.id), restored.selectionMasks[index])
            }
        } finally {
            file.delete()
        }
    }

    @Test fun onlyPaintAndGroupHostsCanCarryLocalSelectionsInACopy() {
        val layers = listOf(
            paint.copy(isBackground = true), paint, group,
            paint.copy(node = LayerNode(LayerKind.Clone, argument = 1)),
        )
        fun supported(host: Int?) = RasterDocument(
            2, 2, layers, 1, listOf(RasterSelection("id", "Saved", host)),
        ).canExportKra()
        assertTrue(supported(1))
        assertTrue(supported(2))
        for (invalid in listOf(null, -1, 0, 3, 4)) assertFalse(supported(invalid))
    }
}
