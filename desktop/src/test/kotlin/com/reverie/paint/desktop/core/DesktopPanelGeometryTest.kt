// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.DesktopProjectStats
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.PanelMetadata
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.model.PanelMeta
import com.reverie.paint.model.PanelQuad
import com.reverie.paint.model.PanelStyle
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.parsePanelMetas
import com.reverie.paint.model.toJson
import java.nio.file.Files
import kotlin.test.*

class DesktopPanelGeometryTest {
    private val page = PanelMetadata.defaults.copy(hGap = 7f, vGap = 12f)
    private val panel = PanelMeta(
        PanelQuad.of(Point2D(2f, 1f), Point2D(10f, 1f), Point2D(10f, 7f), Point2D(2f, 7f)),
        PanelStyle(borderWidth = 2f, cornerRadius = 0.5f), cropEnabled = true, panelId = 17,
    )
    private val raw = "  " + panel.toJson().replace(",", ", ") + " "
    private val base = LayerInfo(0, "Page", true, 255)
    private val nested = LayerNode(LayerKind.Group, 1, maskEnabled = true, maskDefaultBlack = true, panelJson = raw)
    private val root = LayerNode(LayerKind.Group, panelJson = PanelMetadata.encodeDefaults(page))
    private val layers = listOf(
        base,
        base.copy(name = "Ink", node = LayerNode(depth = 2)),
        base.copy(name = "Frame", node = nested),
        base.copy(name = "Panels", node = root),
    )
    private val red = 0xffef0040.toInt()

    @AfterTest fun close() = Core.closeDocument()

    private fun replace(rows: List<LayerInfo> = layers) =
        Core.replaceDocument(
            12, 8, rows, arrayOf(IntArray(96), IntArray(96) { red }, intArrayOf(), intArrayOf()), 1,
            arrayOf(null, null, IntArray(96) { if (it % 12 in 2..9 && it / 12 in 1..6) -1 else 0xff000000.toInt() }, null),
        )

    private fun pixels(): IntArray {
        val doc = Core.info()
        return IntArray(doc.width * doc.height).also { assertTrue(Core.render(it)) }
    }

    private fun current() = parsePanelMetas(checkNotNull(Core.info().layers[2].node.panelJson)).single()
    private fun defaults() = PanelMetadata.parseDefaults(Core.info().layers.last().node.panelJson)

    @Test fun appearanceAndRawMetadataSurviveLayerChangesHistoryAndProjectRoundTrips() {
        assertTrue(replace())
        val initial = pixels()
        assertEquals(48, initial.count { it == red })
        val id = Core.info().layers[2].id
        assertTrue(Core.renameLayer(2, "Revised"))
        assertTrue(Core.addLayer("New"))
        assertEquals(raw, Core.info().layers.single { it.id == id }.node.panelJson)
        assertTrue(Core.undo())
        assertEquals(raw, Core.info().layers[2].node.panelJson)
        assertEquals("Revised", Core.info().layers[2].name)
        val dir = Files.createTempDirectory("panel-test").toFile()
        try {
            for ((step, format) in listOf("revp", "ora", "revp").withIndex()) {
                val target = dir.resolve("frame-$step.$format")
                DocumentFiles.save(target)
                Core.closeDocument()
                assertTrue(DocumentFiles.open(target))
                assertEquals(raw, Core.info().layers[2].node.panelJson)
                assertEquals(page, defaults())
                assertContentEquals(initial, pixels())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun badOrMisdirectedImportsAndLossyBranchOperationsNeverChangeTheLiveDocument() {
        assertTrue(replace())
        val before = Core.info()
        val original = pixels()
        fun replaceAt(index: Int, node: LayerNode) {
            val invalid = layers.toMutableList()
            invalid[index] = layers[index].copy(node = node)
            assertFalse(replace(invalid))
        }
        replaceAt(1, LayerNode(depth = 2, panelJson = raw))
        replaceAt(2, nested.copy(panelJson = "{"))
        replaceAt(2, nested.copy(panelJson = " ".repeat(PanelMetadata.MAX_LENGTH + 1)))
        replaceAt(3, root.copy(panelJson = raw))
        assertFalse(Core.editNode(3, NodeAction.Ungroup))
        assertFalse(Core.editNode(3, NodeAction.FlattenGroup))
        assertFalse(Core.duplicateLayer(3, "Copy"))
        assertEquals(before, Core.info())
        assertContentEquals(original, pixels())
    }

    @Test fun cropExpansionFlipRotateAndScaleMapCornersWithTheSameUndoAsPixels() {
        assertTrue(replace())
        val initial = pixels()
        assertTrue(Core.cropCanvas(3, 0, 9, 8))
        assertEquals(Point2D(-1f, 1f), current().quad.corners.first())
        assertEquals(42, pixels().count { it == red })
        assertTrue(Core.resizeCanvas(12, 10, 3, 2))
        assertEquals(Point2D(2f, 3f), current().quad.corners.first())
        assertEquals(42, pixels().count { it == red })
        assertTrue(Core.flipCanvas(true))
        assertTrue(current().quad.isConvex())
        assertEquals(Point2D(10f, 3f), current().quad.corners.first())
        assertTrue(Core.flipCanvas(false))
        assertEquals(Point2D(10f, 7f), current().quad.corners.first())
        assertTrue(Core.rotateCanvas(true))
        assertEquals(Point2D(3f, 10f), current().quad.corners.first())
        assertEquals(page.copy(hGap = 12f, vGap = 7f), defaults())
        assertTrue(Core.rotateCanvas(false))
        assertEquals(Point2D(10f, 7f), current().quad.corners.first())
        assertTrue(Core.resizeImage(24, 20, nearest = true))
        assertEquals(Point2D(20f, 14f), current().quad.corners.first())
        assertEquals(4f, current().style.borderWidth)
        assertEquals(1f, current().style.cornerRadius)
        assertEquals(14f, defaults()?.hGap)
        assertEquals(24f, defaults()?.vGap)
        assertEquals(168, pixels().count { it == red })
        val scaled = pixels()
        repeat(7) { assertTrue(Core.undo()) }
        assertEquals(raw, Core.info().layers[2].node.panelJson)
        assertEquals(page, defaults())
        assertContentEquals(initial, pixels())
        repeat(7) { assertTrue(Core.redo()) }
        assertContentEquals(scaled, pixels())
        assertEquals(Point2D(20f, 14f), current().quad.corners.first())
    }

    @Test fun androidPageFallbackAndCollapsedIdsDoNotLeakToTheNextWork() {
        val stats = DesktopProjectStats()
        val ids = mutableListOf(17L)
        stats.load(RasterMetadata(panelDefaults = page, collapsedPanels = ids), 1)
        ids.clear()
        assertEquals(listOf(17L), stats.snapshot().collapsedPanels)
        assertEquals(page, stats.snapshot().panelDefaults)
        stats.load(RasterMetadata(), 2)
        assertNull(stats.snapshot().collapsedPanels)
        assertNull(stats.snapshot().panelDefaults)
    }
}
