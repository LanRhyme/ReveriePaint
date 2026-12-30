// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.CompLayer
import com.reverie.paint.model.LayerComp
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*

class DesktopPassThroughTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val black = 0xff000000.toInt()
    private val group = LayerNode(LayerKind.Group, passThrough = true)

    @AfterTest fun close() = Core.closeDocument()

    private fun scene() {
        assertTrue(Core.newDocument(12, 8, 0))
        assertTrue(Core.fill(0, 0, blue))
        assertTrue(Core.importLayer("Red", IntArray(96) { red }, 12, 8, 0, 0))
        assertTrue(Core.setLayerBlendMode(1, "multiply"))
        assertTrue(Core.editNode(1, NodeAction.Group, name = "Mix"))
        assertEquals(red, Core.pick(3, 3))
    }

    private fun toggle(value: Int, index: Int = 2) = Core.editNode(index, NodeAction.SetPassThrough, value)
    private fun pixels(count: Int = 96) = IntArray(count).also { assertTrue(Core.render(it)) }

    @Test fun switchOnlyAffectsGroupsPreservesTheirStyleAndUsesOneHistoryEntry() {
        scene()
        assertTrue(Core.setLayerOpacity(2, 0))
        assertTrue(Core.setLayerBlendMode(2, "screen"))
        assertTrue(Core.setLayerColorLabel(2, 8))
        val isolated = Core.info()
        assertEquals(blue, Core.pick(3, 3))
        assertFalse(toggle(1, 1))
        assertFalse(toggle(2))
        assertFalse(toggle(-1))
        assertEquals(isolated, Core.info())
        assertTrue(toggle(1))
        val enabled = Core.info()
        assertEquals(isolated.layers.last().copy(node = group), enabled.layers.last())
        assertContentEquals(IntArray(96) { black }, pixels())
        assertTrue(toggle(1))
        assertFalse(Core.editNode(2, NodeAction.FlattenGroup))
        assertEquals(enabled, Core.info())
        assertTrue(Core.undo())
        assertEquals(isolated.layers, Core.info().layers)
        assertEquals(blue, Core.pick(3, 3))
        assertTrue(Core.redo())
        assertEquals(black, Core.pick(3, 3))
        assertTrue(Core.setLayerVisible(2, false))
        assertEquals(blue, Core.pick(3, 3))
        assertTrue(Core.setLayerVisible(2, true))
        assertTrue(Core.setLayerLocked(2, true))
        assertFalse(toggle(0))
        assertTrue(Core.setLayerLocked(2, false))
        assertTrue(toggle(0))
        assertEquals(blue, Core.pick(3, 3))
        assertTrue(Core.editNode(2, NodeAction.FlattenGroup))
    }

    @Test fun nestedPassThroughStopsAtAnIsolatedAncestorAndSupportsLiveStrokes() {
        scene()
        assertTrue(toggle(1))
        assertTrue(Core.editNode(2, NodeAction.Group, name = "Outer"))
        assertEquals(red, Core.pick(3, 3))
        assertTrue(toggle(1, 3))
        assertEquals(black, Core.pick(3, 3))
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.clearLayer())
        assertEquals(blue, Core.pick(3, 3))
        assertTrue(Core.beginStroke(3.5f, 3.5f, 1f, red, 4f, Core.ROUND))
        val stroke = pixels()
        assertEquals(black, stroke[3 * 12 + 3])
        assertEquals(blue, stroke.last())
        assertTrue(Core.endStroke())
        assertContentEquals(stroke, pixels())
        assertTrue(Core.undo())
        assertEquals(blue, Core.pick(3, 3))
        assertTrue(Core.redo())
        assertTrue(Core.setLayerVisible(3, false))
        assertContentEquals(IntArray(96) { blue }, pixels())
        assertTrue(Core.undo())
        assertTrue(Core.editNode(3, NodeAction.StampVisibleAbove))
        assertContentEquals(stroke, IntArray(96).also { assertTrue(Core.readLayer(4, it)) })
    }

    @Test fun adjustmentInsideTheGroupSeesItsBackdropInPreviewExportAndCanvas() {
        val w = 131
        val h = 139
        val paper = IntArray(w * h) { if (it % w >= 65 && it / w >= 67) red else blue }
        val source = LayerInfo(0, "Outside", true, 255, uuid = "paper")
        val filter = LayerInfo(0, "Filter", true, 255, uuid = "blur",
            node = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Gaussian.encode()))
        val folder = LayerInfo(0, "Mix", true, 0, uuid = "group", node = group)
        assertTrue(Core.replaceDocument(w, h, listOf(source, filter), arrayOf(paper, intArrayOf()), 1))
        val expected = pixels(w * h)
        assertFalse(paper.contentEquals(expected))
        val nested = listOf(source, filter.copy(node = filter.node.copy(depth = 1)), folder)
        assertTrue(Core.replaceDocument(w, h, nested, arrayOf(paper, intArrayOf(), intArrayOf()), 2))
        assertContentEquals(expected, pixels(w * h))
        val frame = ByteArray(w * h * 4).also { assertTrue(Core.renderFrame(it)) }
        assertTrue(Core.setLayerVisible(2, false))
        val hidden = Core.info()
        val comp = LayerComp("Mix", nested.associate { checkNotNull(it.uuid) to CompLayer(true) })
        assertContentEquals(frame, Core.renderLayerCompPreview(w, h, comp))
        val exported = IntArray(w * h)
        assertTrue(Core.renderLayerComp(comp, exported))
        assertContentEquals(expected, exported)
        assertContentEquals(paper, pixels(w * h))
        assertEquals(hidden, Core.info())
        assertTrue(Core.applyLayerComp(comp))
        assertContentEquals(expected, pixels(w * h))
        assertTrue(toggle(0))
        assertContentEquals(paper, pixels(w * h))
    }

    @Test fun inheritedAlphaUsesTheVisibleParentBackdropButAnEmptyGroupDoesNothing() {
        val base = LayerInfo(0, "Base", true, 255)
        val child = LayerInfo(0, "Ink", true, 255, node = LayerNode(depth = 1, alpha = LayerAlpha.Inherit))
        val folder = LayerInfo(0, "Mix", true, 255, node = group)
        assertTrue(Core.replaceDocument(2, 1, listOf(base, child, folder, folder),
            arrayOf(intArrayOf(blue, 0), intArrayOf(red, red), intArrayOf(), intArrayOf()), 2))
        assertContentEquals(intArrayOf(red, 0), pixels(2))
        assertTrue(toggle(0))
        assertContentEquals(intArrayOf(blue, 0), pixels(2))
        val previous = Core.info()
        val bad = base.copy(node = LayerNode(passThrough = true))
        assertFalse(Core.replaceDocument(2, 1, listOf(bad), arrayOf(intArrayOf(blue, blue)), 0))
        assertEquals(previous, Core.info())
    }

    @Test fun passThroughAsTheBaseOfAClipChainRetainsTheGroupAlphaAndOpacity() {
        val paper = LayerInfo(0, "Paper", true, 255)
        val ink = LayerInfo(0, "Ink", true, 255, node = LayerNode(depth = 1))
        val folder = LayerInfo(0, "Base", true, 128, node = group)
        val clip = LayerInfo(0, "Clip", true, 255, node = LayerNode(alpha = LayerAlpha.Clip))
        val data = arrayOf(intArrayOf(blue, blue), intArrayOf(black, 0), intArrayOf(), intArrayOf(red, red))
        assertTrue(Core.replaceDocument(2, 1, listOf(paper, ink, folder, clip), data, 2))
        val clipped = pixels(2)
        assertEquals(blue, clipped.last())
        assertNotEquals(red, clipped.first())
        assertNotEquals(blue, clipped.first())
        assertTrue(toggle(0))
        assertContentEquals(clipped, pixels(2))
        assertTrue(toggle(1))
        assertTrue(Core.editNode(3, NodeAction.SetAlpha, LayerAlpha.Normal.code))
        assertTrue(Core.setLayerVisible(3, false))
        assertContentEquals(intArrayOf(black, blue), pixels(2))
    }

    @Test fun clippedPassThroughGroupBlendsDirectlyIntoTheChainBeforeItMeetsThePaper() {
        val paper = LayerInfo(0, "Paper", true, 255)
        val base = LayerInfo(0, "Base", true, 255)
        val ink = LayerInfo(0, "Ink", true, 255, blendMode = "multiply", node = LayerNode(depth = 1))
        val clip = LayerInfo(0, "Clip", true, 0, node = group.copy(alpha = LayerAlpha.Clip))
        val data = arrayOf(intArrayOf(-1), intArrayOf(blue), intArrayOf(red), intArrayOf())
        assertTrue(Core.replaceDocument(1, 1, listOf(paper, base, ink, clip), data, 3))
        assertEquals(black, Core.pick(0, 0))
        assertTrue(toggle(0, 3))
        assertEquals(blue, Core.pick(0, 0))
        assertTrue(Core.setLayerOpacity(3, 255))
        assertEquals(red, Core.pick(0, 0))
        assertTrue(toggle(1, 3))
        assertEquals(black, Core.pick(0, 0))
        assertTrue(Core.setLayerVisible(3, false))
        assertEquals(blue, Core.pick(0, 0))
    }

    @Test fun projectAndInterchangeFormatsKeepTheEditableGroupAndItsProjection() {
        val dir = Files.createTempDirectory("group-formats").toFile()
        try {
            for (extension in listOf("revp", "ora", "kra", "psd")) {
                scene()
                assertTrue(toggle(1))
                val file = dir.resolve("Mix.$extension")
                val editable = extension == "revp" || extension == "ora"
                if (editable) DocumentFiles.save(file) else DocumentFiles.export(file)
                Core.closeDocument()
                assertEquals(editable, DocumentFiles.open(file))
                assertEquals(group, Core.info().layers.last().node, extension)
                assertContentEquals(IntArray(96) { black }, pixels(), extension)
                assertTrue(toggle(0))
                assertEquals(red, Core.pick(3, 3))
            }
            assertTrue(toggle(1))
            assertTrue(Core.setLayerOpacity(2, 47))
            assertTrue(Core.setLayerBlendMode(2, "screen"))
            assertEquals(FileError.PSD_FEATURES, assertFailsWith<FileFailure> {
                DocumentFiles.export(dir.resolve("HiddenStyle.psd"))
            }.issue)
            val png = dir.resolve("Mix.png")
            DocumentFiles.export(png)
            assertEquals(black, ImageIO.read(png).getRGB(1, 1))
        } finally {
            dir.deleteRecursively()
        }
    }
}
