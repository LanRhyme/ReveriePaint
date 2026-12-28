// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import kotlin.test.*

class DesktopLayerPropertiesTest {
    private val layer = LayerInfo(0, "Ink", true, 255)

    @AfterTest fun close() = Core.closeDocument()

    private fun coverage(): List<Int> {
        if (Core.storedSelections().any { it.id == "result" }) assertTrue(Core.updateSelection("result"))
        else assertTrue(Core.saveSelection("result", "Result"))
        return assertNotNull(Core.storedSelectionMask("result")).map { it.toInt() and 255 }
    }

    private fun pixels(vararg alpha: Int) = IntArray(alpha.size) { (alpha[it] shl 24) or 0x445566 }

    @Test fun paperRejectsLayerPropertiesButTransparentBasePaintAcceptsThem() {
        assertTrue(Core.newDocument(4, 4))
        val before = Core.info()
        assertTrue(before.layers.first().isBackground)
        assertFalse(Core.renameLayer(0, "Ink"))
        assertFalse(Core.setLayerOpacity(0, 122))
        assertFalse(Core.setLayerBlendMode(0, "difference"))
        assertEquals(before, Core.info())

        assertTrue(Core.newDocument(4, 4, 0))
        assertFalse(Core.info().layers.first().isBackground)
        assertTrue(Core.renameLayer(0, "Ink"))
        assertTrue(Core.setLayerOpacity(0, 122))
        assertTrue(Core.setLayerBlendMode(0, "difference"))
        assertEquals(3, Core.info().undoCount)
    }

    @Test fun changingPaperIsOneUndoableStepEvenWithASelectionAndDoesNotUnlockOrRevealIt() {
        val color = 0xff2375b2.toInt()
        val black = 0xff000000.toInt()
        assertTrue(Core.newDocument(65, 3))
        assertTrue(Core.setSelection(1, 1, 2, 2))
        val white = Core.info()
        assertEquals(-1, white.backgroundColor)
        assertFalse(Core.editNode(-1, NodeAction.SetBackground, color))
        assertFalse(Core.editNode(1, NodeAction.SetBackground, color))
        assertFalse(Core.editNode(0, NodeAction.SetBackground, 0x7f123456))
        assertTrue(Core.editNode(0, NodeAction.SetBackground, -1))
        assertEquals(white, Core.info())
        assertTrue(Core.editNode(0, NodeAction.SetBackground, color))
        val painted = Core.info()
        assertEquals(1, white.undoCount)
        assertEquals(white.undoCount + 1, painted.undoCount)
        assertEquals(color, painted.backgroundColor)
        assertEquals(white.layers, painted.layers)
        assertEquals(white.active, painted.active)
        assertEquals(white.selection, painted.selection)
        assertEquals(color, Core.pick(64, 2))
        assertTrue(Core.undo())
        assertEquals(-1, Core.info().backgroundColor)
        assertEquals(-1, Core.pick(0, 0))
        assertTrue(Core.redo())
        assertEquals(painted, Core.info())
        assertTrue(Core.setLayerVisible(0, false))
        assertTrue(Core.editNode(0, NodeAction.SetBackground, black))
        assertFalse(Core.info().layers.first().visible)
        assertEquals(0, Core.pick(0, 0))
        assertTrue(Core.setLayerVisible(0, true))
        assertEquals(black, Core.pick(0, 0))
        assertFalse(Core.setLayerLocked(0, false))
        assertTrue(Core.selectLayer(0))
        assertFalse(Core.beginStroke(1f, 1f, 1f, -1, 2f, Core.ROUND))
    }

    @Test fun onlySolidOpaqueMarkedPaperCanBeRecoloredAndGeometryRefreshesTheCheck() {
        val action = NodeAction.SetBackground
        val color = 0xff317793.toInt()
        val paper = layer.copy(isBackground = true)
        val ordinary = layer.copy(locked = true)
        val white = IntArray(65 * 65) { -1 }
        for ((bottom, pixels) in listOf(
            ordinary to white,
            paper to white.copyOf().apply { this[lastIndex] = -2 },
            paper to IntArray(white.size) { 0x7f112233 },
        )) {
            assertTrue(Core.replaceDocument(65, 65, listOf(bottom), arrayOf(pixels), 0))
            val before = Core.info()
            assertNull(before.backgroundColor)
            assertFalse(Core.editNode(0, action, color))
            assertEquals(before, Core.info())
            assertContentEquals(pixels, IntArray(pixels.size).also { assertTrue(Core.readLayer(0, it)) })
        }
        assertTrue(Core.newDocument(2, 2, color))
        assertTrue(Core.resizeCanvas(3, 2, 0, 0))
        assertNull(Core.info().backgroundColor)
        assertFalse(Core.editNode(0, action, -1))
        assertEquals(0, Core.pick(2, 1))
        assertTrue(Core.cropCanvas(0, 0, 2, 2))
        assertEquals(color, Core.info().backgroundColor)
        assertTrue(Core.editNode(0, action, -1))
    }

    @Test fun colorLabelIsUndoableMetadataAndSurvivesMovingAndDuplicating() {
        assertTrue(Core.newDocument(3, 2))
        val original = Core.info()
        assertFalse(Core.setLayerColorLabel(0, 8))
        assertFalse(Core.setLayerColorLabel(2, 1))
        assertFalse(Core.setLayerColorLabel(1, -1))
        assertFalse(Core.setLayerColorLabel(1, 9))
        assertEquals(original, Core.info())
        assertTrue(Core.setLayerColorLabel(1, 8))
        val marked = Core.info()
        assertEquals(8, marked.layers[1].colorLabel)
        assertEquals(1, marked.undoCount)
        assertTrue(Core.setLayerColorLabel(1, 8))
        assertEquals(marked, Core.info())
        assertTrue(Core.undo())
        assertEquals(original.layers, Core.info().layers)
        assertTrue(Core.redo())
        assertEquals(marked.layers, Core.info().layers)
        assertTrue(Core.duplicateLayer(1, "Copy"))
        assertEquals(8, Core.info().layers.last().colorLabel)
        assertTrue(Core.setLayerColorLabel(2, 0))
        assertTrue(Core.moveLayer(2, 1))
        assertEquals(listOf(0, 0, 8), Core.info().layers.map { it.colorLabel })
        assertTrue(Core.setLayerLocked(2, true))
        assertTrue(Core.setLayerColorLabel(2, 2))
        assertEquals(2, Core.info().layers.last().colorLabel)
        assertTrue(Core.newDocument(2, 3, 0))
        assertTrue(Core.setLayerColorLabel(0, 5))
        assertEquals(5, Core.info().layers.single().colorLabel)
    }

    @Test fun importedLabelsDoNotOverlapOtherMetadataAndInvalidValuesAreAtomic() {
        val layers = (0..8).map { label ->
            layer.copy(
                isBackground = label == 8, isReference = label == 7, uuid = "uuid-$label",
                colorLabel = label, locked = label % 2 == 0, alphaLocked = label % 3 == 0,
                opacity = 100 + label, blendMode = "multiply",
            )
        }
        val planes = Array(layers.size) { intArrayOf(-1) }
        assertTrue(Core.replaceDocument(1, 1, layers, planes, 4))
        val saved = Core.info()
        assertEquals(layers, saved.layers.map { it.copy(id = 0) })
        assertFalse(Core.replaceDocument(1, 1, listOf(layer.copy(colorLabel = 9)), arrayOf(intArrayOf(0)), 0))
        assertEquals(saved, Core.info())
        assertFalse(Core.setLayerColorLabel(8, 1))
        assertTrue(Core.setLayerColorLabel(0, 6))
    }

    @Test fun selectionUsesRawSoftAlphaAndCombinesAsOneUndoStepWithoutChangingTheTarget() {
        val hidden = layer.copy(visible = false, opacity = 0, locked = true)
        val source = pixels(0, 1, 64, 128, 255)
        val previous = byteArrayOf(-1, -2, 80, 65, 0)
        assertTrue(Core.replaceDocument(
            5, 1, listOf(hidden, layer), arrayOf(source, IntArray(5)), 1,
            selections = listOf(StoredSelectionInfo("old", "Old")), selectionMasks = arrayOf(previous),
        ))
        for (mode in 0..3) {
            assertTrue(Core.loadSelection("old", 0))
            val before = Core.info()
            assertTrue(Core.selectFromLayer(0, mode))
            val after = Core.info()
            assertEquals(before.copy(selection = after.selection, undoCount = before.undoCount + 1), after)
            assertTrue(Core.undo())
            assertEquals(before.copy(redoCount = 1), Core.info())
            assertTrue(Core.redo())
            assertEquals(after, Core.info())
            val expected = List(5) { i ->
                val a = previous[i].toInt() and 255
                val b = source[i] ushr 24
                when (mode) {
                    1 -> maxOf(a, b)
                    2 -> (a * (255 - b) + 127) / 255
                    3 -> minOf(a, b)
                    else -> b
                }
            }
            assertEquals(expected, coverage())
        }
        assertTrue(Core.deselect())
        assertTrue(Core.selectFromLayer(0, 2))
        assertEquals(listOf(0, 1, 64, 128, 255), coverage())
        assertTrue(Core.selectFromLayer(1, 1))
        assertEquals(listOf(0, 1, 64, 128, 255), coverage())
        assertTrue(Core.selectFromLayer(1, 3))
        assertNull(Core.info().selection)
    }

    @Test fun maskUsesGrayCoverageWhileHostIgnoresItsMaskAndClearResetsTheModifierBaseline() {
        val host = layer.copy(node = LayerNode(maskEnabled = true))
        val gray = intArrayOf(0xff000000.toInt(), 0xff404040.toInt(), 0xff808080.toInt(), -1)
        assertTrue(Core.replaceDocument(
            4, 1, listOf(host, layer), arrayOf(pixels(255, 17, 0, 128), IntArray(4)), 0, arrayOf(gray, null),
        ))
        assertTrue(Core.selectFromLayer(0))
        assertEquals(listOf(255, 17, 0, 128), coverage())
        assertTrue(Core.editNode(0, NodeAction.SelectMask))
        assertTrue(Core.selectFromLayer(0))
        assertEquals(listOf(0, 64, 128, 255), coverage())
        assertTrue(Core.applySelectionModifiers(0, 0, 1))
        assertTrue(Core.selectFromLayer(1))
        assertTrue(Core.applySelectionModifiers(0, 0, 0))
        assertNull(Core.info().selection)
    }

    @Test fun groupSamplesOnlyItsChildrenAndSupportsNestedClonesAndAdjustments() {
        val nodes = listOf(
            layer,
            layer.copy(node = LayerNode(LayerKind.Clone, depth = 2, argument = 0)),
            layer.copy(node = LayerNode(LayerKind.Group, depth = 1), opacity = 128),
            layer.copy(node = LayerNode(LayerKind.Adjustment, depth = 1, argument = LayerAdjustment.Invert.encode())),
            layer.copy(node = LayerNode(depth = 1), visible = false),
            layer.copy(node = LayerNode(LayerKind.Group), opacity = 0, visible = false, locked = true),
            layer,
        )
        val planes = Array(nodes.size) { if (nodes[it].node.paint) IntArray(3) { -1 } else intArrayOf() }
        planes[0] = pixels(255, 0, 255)
        assertTrue(Core.replaceDocument(3, 1, nodes, planes, 6))
        assertTrue(Core.setLayerColorLabel(5, 6))
        assertTrue(Core.selectFromLayer(5))
        assertEquals(listOf(128, 0, 128), coverage())
        val before = Core.info()
        assertFalse(Core.selectFromLayer(3))
        assertFalse(Core.selectFromLayer(7))
        assertFalse(Core.selectFromLayer(0, 4))
        assertEquals(before, Core.info())
        assertTrue(Core.selectFromLayer(1))
        assertEquals(listOf(255, 0, 255), coverage())
    }

    @Test fun fillingAndSelectingAnEmptyGroupNeverSamplesTheBackdrop() {
        val nodes = listOf(
            layer, layer.copy(node = LayerNode(LayerKind.Fill, argument = 0x78223344)),
            layer.copy(node = LayerNode(LayerKind.Group)),
        )
        assertTrue(Core.replaceDocument(2, 1, nodes, arrayOf(intArrayOf(-1, -1), intArrayOf(), intArrayOf()), 0))
        assertTrue(Core.selectFromLayer(1))
        assertEquals(listOf(120, 120), coverage())
        assertTrue(Core.selectFromLayer(2))
        assertNull(Core.info().selection)
    }
}
