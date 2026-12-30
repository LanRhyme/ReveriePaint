// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.PanelNames
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.desktopRasterLimits
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.PanelMetadata
import com.reverie.paint.model.PanelDefaults
import com.reverie.paint.model.PanelMeta
import com.reverie.paint.model.PanelQuad
import com.reverie.paint.model.PanelStyle
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.parsePanelMetas
import com.reverie.paint.model.serializePanelMetas
import com.reverie.paint.studio.StudioPanelEdit
import java.nio.file.Files
import kotlin.test.*

class DesktopPanelsTest {
    private val names = PanelNames("Comic panels", "Panel fill", "Content", "Panel border", "Panel group")
    private val paper = -1
    private val red = 0xffee1020.toInt()
    private val black = 0xff000000.toInt()
    private val draft = PanelMetadata.defaults.copy(borderWidth = 2f, hGap = 3f, vGap = 4f)
    private val blank = StudioPanelEdit.Create(listOf(rect(4, 3, 60, 29)), draft)

    @AfterTest fun close() = Core.closeDocument()

    private fun rect(x: Int, y: Int, right: Int, bottom: Int) = PanelQuad.of(
        Point2D(x.toFloat(), y.toFloat()), Point2D(right.toFloat(), y.toFloat()),
        Point2D(right.toFloat(), bottom.toFloat()), Point2D(x.toFloat(), bottom.toFloat()),
    )

    private fun scene(max: Int = 128, fallback: PanelDefaults? = null) =
        DesktopPanels(Core.info(), null, fallback, desktopRasterLimits.copy(maxLayers = max))

    private fun render() = IntArray(64 * 32).also { assertTrue(Core.render(it)) }
    private fun read(index: Int, mask: Boolean = false) =
        IntArray(64 * 32).also { assertTrue(Core.readLayer(index, it, mask)) }

    private fun create(edit: StudioPanelEdit.Create = blank) {
        assertTrue(Core.newDocument(64, 32))
        assertTrue(Core.applyPanels(assertNotNull(scene().plan(edit, names))))
    }

    @Test fun gridCreatesIndependentGroupsWithTheFirstContentActiveInOneUndo() {
        assertTrue(Core.newDocument(64, 32))
        val input = StudioPanelEdit.Create(listOf(rect(3, 4, 29, 28), rect(35, 4, 61, 28)), draft)
        val before = Core.info()
        val plan = assertNotNull(scene().plan(input, names))
        assertTrue(Core.applyPanels(plan))
        val doc = Core.info()
        assertEquals(before.planeCount + 11, doc.planeCount)
        assertEquals(before.undoCount + 1, doc.undoCount)
        assertEquals(names.content, doc.layers[doc.active].name)
        assertEquals(2, doc.layers[doc.active].node.depth)
        assertEquals(names.root, doc.layers.last().name)
        assertEquals(0, doc.layers.last().node.depth)
        val page = scene().page
        assertEquals(draft, page.defaults)
        assertEquals(2, page.groups.size)
        assertEquals(page.groups.first().id, page.activeGroupId)
        assertTrue(page.groups.all { it.editable })
        assertEquals(listOf(1L, 2L), page.groups.map { it.panels.single().panelId })
        val lines = render()
        assertEquals(black, lines[4 * 64 + 3])
        assertEquals(black, lines[27 * 64 + 60])
        assertEquals(paper, lines[8 * 64 + 8])
        assertEquals(paper, lines[12 * 64 + 32])
        assertTrue(Core.undo())
        assertEquals(before.layers, Core.info().layers)
        assertTrue(scene().page.groups.isEmpty())
        assertTrue(Core.redo())
        assertContentEquals(lines, render())
        assertTrue(Core.fill(12, 8, red))
        val first = render()
        assertEquals(red, first[8 * 64 + 8])
        assertEquals(paper, first[8 * 64 + 40])
        assertEquals(paper, first[8 * 64 + 32])
        assertEquals(black, first[4 * 64 + 3])
        assertTrue(read(doc.active).all { it == red })
    }

    @Test fun splittingPreservesContentAndUsesTheUnionOfBothOutlinesAfterReopen() {
        create()
        assertTrue(Core.fill(20, 10, red))
        val inkIndex = Core.info().active
        val all = read(inkIndex)
        val previous = render()
        val open = scene()
        val group = open.page.groups.single()
        val original = group.panels.single()
        val split = listOf(
            original.copy(quad = rect(4, 3, 29, 29)),
            original.copy(panelId = 0, quad = rect(35, 3, 60, 29), style = PanelStyle(borderWidth = 0f)),
        )
        val update = StudioPanelEdit.Update(group.id, split)
        assertTrue(Core.applyPanels(assertNotNull(open.plan(update, names))))
        val output = render()
        assertEquals(paper, output[13 * 64 + 32])
        assertEquals(black, output[13 * 64 + 28])
        assertEquals(red, output[13 * 64 + 35])
        assertEquals(red, output[13 * 64 + 46])
        assertContentEquals(all, read(inkIndex))
        val prepared = scene().page.groups.single().panels
        assertEquals(listOf(1L, 2L), prepared.map { it.panelId })
        assertEquals(listOf(1L, 1L), prepared.map { it.drawId })
        assertTrue(Core.undo())
        assertContentEquals(previous, render())
        assertEquals(group, scene().page.groups.single())
        assertTrue(Core.redo())
        val dir = Files.createTempDirectory("panel-split").toFile()
        try {
            for (format in listOf("revp", "ora")) {
                val file = dir.resolve("split.$format")
                DocumentFiles.save(file)
                Core.closeDocument()
                assertTrue(DocumentFiles.open(file))
                val restored = scene().page.groups.single()
                assertTrue(restored.editable)
                assertEquals(prepared, restored.panels)
                assertContentEquals(output, render())
                assertContentEquals(all, read(Core.info().active))
            }
            val second = scene()
            val target = second.page.groups.single()
            val uncrop = StudioPanelEdit.Update(target.id, target.panels.map { it.copy(cropEnabled = false) })
            assertTrue(Core.applyPanels(assertNotNull(second.plan(uncrop, names))))
            assertEquals(red, render()[13 * 64 + 32])
            assertTrue(Core.undo())
            assertContentEquals(output, render())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun secondCreationDoesNotChangeThePageDefaultsOrOlderArtwork() {
        create(StudioPanelEdit.Create(listOf(rect(3, 4, 30, 28)), draft))
        val original = scene().page.groups.single()
        val nextDefaults = draft.copy(borderWidth = 0f, fillEnabled = true, fillColor = red, cornerRadius = 5f)
        val extra = StudioPanelEdit.Create(listOf(rect(34, 4, 61, 28)), nextDefaults)
        assertTrue(Core.applyPanels(assertNotNull(scene().plan(extra, names))))
        val page = scene().page
        assertEquals(draft, page.defaults)
        assertEquals(original, page.groups.single { it.id == original.id })
        assertEquals(1, Core.info().layers.count { it.name == names.root })
        val pixels = render()
        assertEquals(black, pixels[10 * 64 + 3])
        assertEquals(paper, pixels[4 * 64 + 34])
        assertEquals(red, pixels[16 * 64 + 44])
        assertEquals(red, pixels[16 * 64 + 34])
    }

    @Test fun generatedMasksCoverFractionalEdgesAndLargeBordersCannotMakeInvertedHoles() {
        val tilted = PanelQuad.of(
            Point2D(5.5f, 2f), Point2D(17.5f, 2f), Point2D(17.5f, 14f), Point2D(5.5f, 14f),
        )
        create(StudioPanelEdit.Create(listOf(tilted), draft.copy(borderWidth = 9f)))
        val owner = Core.info().layers.indexOfFirst { it.node.hasMask }
        val mask = read(owner, true)
        assertTrue(mask.all { it == (0xff000000.toInt() or ((it and 255) * 0x010101)) })
        assertEquals(0, mask[3 * 64 + 4] and 255)
        assertTrue((mask[3 * 64 + 5] and 255) in 127..128)
        assertEquals(255, mask[3 * 64 + 6] and 255)
        assertEquals(black, render()[8 * 64 + 12])
    }

    @Test fun limitsCountRootAllChildrenAndMasksBeforeSubmittingTheWholeGrid() {
        assertTrue(Core.newDocument(64, 32))
        val start = Core.info()
        assertEquals(0, scene(start.planeCount + 5).page.capacity)
        assertNull(scene(start.planeCount + 5).plan(blank, names))
        assertEquals(1, scene(start.planeCount + 6).page.capacity)
        val tooMany = blank.copy(quads = List(2) { blank.quads.single() })
        assertNull(scene(start.planeCount + 10).plan(tooMany, names))
        assertNull(scene().plan(blank.copy(quads = listOf(rect(1, 1, 2, 2))), names))
        assertEquals(start, Core.info())
        assertTrue(Core.applyPanels(assertNotNull(scene().plan(blank, names))))
        assertEquals(1, scene(Core.info().planeCount + 5).page.capacity)
        assertTrue(Core.setLayerLocked(Core.info().layers.lastIndex, true))
        assertEquals(0, scene().page.capacity)
        assertFalse(scene().page.groups.single().editable)
    }

    @Test fun staleDraftWrongTargetsAndARejectedTailNeverPartiallyChangeHistory() {
        create()
        val editor = scene()
        val group = editor.page.groups.single()
        val style = group.panels.single().copy(style = PanelStyle(borderWidth = 0f))
        fun change(meta: PanelMeta) = editor.plan(StudioPanelEdit.Update(group.id, listOf(meta)), names)
        assertNull(change(style.copy(panelId = 41)))
        assertNull(change(style.copy(drawId = 2)))
        val plan = assertNotNull(change(style))
        val before = Core.info()
        val pixels = render()
        assertFalse(Core.applyPanels(plan.copy(fillId = before.layers.first().id)))
        val added = assertNotNull(editor.plan(blank, names))
        val invalid = added.groups.single().let { it.copy(name = "", panels = listOf(it.panels.single().copy(panelId = 43))) }
        assertFalse(Core.applyPanels(added.copy(groups = listOf(invalid) + added.groups)))
        assertEquals(before, Core.info())
        assertContentEquals(pixels, render())
        assertTrue(Core.renameLayer(before.active - 1, "My artwork"))
        val changed = Core.info()
        assertFalse(Core.applyPanels(plan))
        assertEquals(changed, Core.info())
        assertFalse(scene().page.groups.single().editable)
    }

    @Test fun linkedGroupsKeepOpaqueSignedDrawingIdsAndCannotOverwriteOneAnothersMasks() {
        val shared = -7246819933L
        val items = listOf(
            PanelMeta(rect(1, 1, 26, 25), PanelStyle(), true, Long.MAX_VALUE, shared),
            PanelMeta(rect(36, 1, 60, 25), PanelStyle(), true, 1L, shared),
        )
        val rows = items.flatMap { panel ->
            val child = LayerInfo(0, names.content, true, 255, node = LayerNode(depth = 1))
            listOf(
                child.copy(name = names.fill), child, child.copy(name = names.border),
                child.copy(name = names.group, node = LayerNode(
                    LayerKind.Group, maskEnabled = true, panelJson = serializePanelMetas(listOf(panel)),
                )),
            )
        }
        assertTrue(Core.replaceDocument(
            64, 32, rows, Array(rows.size) { if (rows[it].node.group) intArrayOf() else IntArray(2048) },
            1, Array(rows.size) { if (rows[it].node.group) IntArray(2048) { -1 } else null },
        ))
        val editor = scene()
        assertTrue(editor.page.groups.none { it.editable })
        assertTrue(editor.page.groups.all { it.panels.single().drawId == shared })
        val plan = assertNotNull(editor.plan(blank, names))
        assertEquals(2L, plan.groups.single().panels.single().panelId)
        assertTrue(Core.applyPanels(plan))
        assertEquals(3, scene().page.groups.size)
    }

    @Test fun splitRetainsEveryOriginalDrawingIdIncludingNegativeOnes() {
        val original = PanelMeta(rect(4, 3, 60, 29), PanelStyle(), true, 1L, -44L)
        assertTrue(Core.newDocument(64, 32))
        val single = assertNotNull(scene().plan(blank, names))
        assertTrue(Core.applyPanels(single.copy(groups = single.groups.map { it.copy(panels = listOf(original)) })))
        val editor = scene()
        val id = editor.page.groups.single().id
        val update = StudioPanelEdit.Update(id, listOf(
            original.copy(quad = rect(4, 3, 29, 29)),
            original.copy(panelId = 0, quad = rect(35, 3, 60, 29)),
        ))
        val plan = assertNotNull(editor.plan(update, names))
        assertTrue(Core.applyPanels(plan))
        val current = Core.info().layers.single { it.id == id }
        assertEquals(listOf(-44L, -44L), parsePanelMetas(assertNotNull(current.node.panelJson)).map { it.drawId })
    }
}
