// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment.*
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction.Rasterize
import com.reverie.paint.document.NodeAction.SetAdjustment
import com.reverie.paint.model.GradientColorStop
import kotlin.test.*

class DesktopRasterizeAdjustmentTest {
    private val red = 0xffff0000.toInt()
    private val cyan = 0xff00ffff.toInt()
    private val black = 0xff000000.toInt()
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val filter = ink.copy(name = "Invert", node = LayerNode(LayerKind.Adjustment, argument = Invert.encode()))
    private val group = ink.copy(name = "Group", node = LayerNode(LayerKind.Group))
    private val child = ink.copy(name = "Child", node = LayerNode(depth = 1))

    @AfterTest fun close() = Core.closeDocument()

    private fun stack(vararg rows: LayerInfo, active: Int = rows.lastIndex) {
        val data = Array(rows.size) { if (rows[it].node.paint) intArrayOf(red) else intArrayOf() }
        assertTrue(Core.replaceDocument(1, 1, rows.toList(), data, active))
    }

    private fun pixels(index: Int, mask: Boolean = false): IntArray {
        val doc = Core.info()
        return IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(index, it, mask)) }
    }

    @Test fun rasterizesEachVisiblePaintLayerAndRestoresTheWholeTreeWithOneUndo() {
        // Bottom first. Each group's descendants precede that group in the flat array.
        stack(
            ink.copy(isBackground = true), ink.copy(locked = true), ink.copy(visible = false),
            child, group.copy(locked = true), child, group.copy(visible = false),
            child.copy(node = LayerNode(depth = 2)), group.copy(node = LayerNode(LayerKind.Group, depth = 1)),
            child.copy(locked = true), group,
            ink.copy(node = LayerNode(LayerKind.Fill, argument = black)),
            filter.copy(name = "Keep"), ink, filter, ink.copy(name = "Above"),
            ink.copy(node = LayerNode(LayerKind.Clone, argument = 13)), active = 14,
        )
        val before = Core.info()
        assertTrue(Core.editNode(14, Rasterize))
        val after = Core.info()
        val expected = before.layers.filterIndexed { i, _ -> i != 14 }.toMutableList()
        expected[11] = expected[11].copy(
            node = expected[11].node.copy(kind = LayerKind.PaintedFill), paintedFillColor = -1,
        )
        assertEquals(expected, after.layers)
        assertEquals(13, after.active)
        assertEquals(before.undoCount + 1, after.undoCount)
        assertNotEquals(before.revision, after.revision)
        fun checkEdited() {
            for (index in listOf(0, 1, 2, 3, 5, 9, 14)) assertEquals(red, pixels(index).single(), "row $index")
            assertEquals(-1, pixels(11).single())
            // Nested child and lower sibling are edited independently. The upper clone follows its source.
            for (index in listOf(7, 13, 15)) assertEquals(cyan, pixels(index).single(), "row $index")
        }
        checkEdited()
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        for (index in listOf(7, 13, 16)) assertEquals(red, pixels(index).single())
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
        checkEdited()
    }

    @Test fun filterBakesPatternPixelsOnceAndUndoRestoresTheLiveTile() {
        val blue = 0xff0000ff.toInt()
        val tile = intArrayOf(red, blue, 0)
        val node = LayerNode(LayerKind.Pattern, argument = (3 shl 16) or 1)
        val pattern = ink.copy(node = node)
        assertTrue(Core.replaceDocument(
            5, 1, listOf(pattern.copy(locked = true), pattern, filter),
            arrayOf(tile, tile, intArrayOf()), 2,
        ))
        val before = pixels(1)
        val projected = IntArray(5).also { assertTrue(Core.render(it)) }
        assertTrue(Core.editNode(2, Rasterize))
        assertEquals(LayerKind.PaintedFill, Core.info().layers[1].node.kind)
        assertContentEquals(tile, Core.fillLayerPattern(0))
        assertContentEquals(before, pixels(0))
        assertNull(Core.fillLayerPattern(1))
        assertContentEquals(intArrayOf(cyan, 0xffffff00.toInt(), 0, cyan, 0xffffff00.toInt()), pixels(1))
        assertContentEquals(projected, IntArray(5).also { assertTrue(Core.render(it)) })
        assertTrue(Core.undo())
        assertContentEquals(tile, Core.fillLayerPattern(1))
        assertContentEquals(before, pixels(1))
        assertTrue(Core.redo())
        assertTrue(Core.flipCanvas(true))
        assertContentEquals(projected.reversedArray(), pixels(1))
        assertTrue(Core.setFillLayerPattern(1, 3, 1, tile))
        assertContentEquals(before, pixels(1))
    }

    @Test fun innerFilterDoesNotCrossTheParentOrTouchSiblingsAboveIt() {
        val inner = filter.copy(node = filter.node.copy(depth = 1))
        stack(ink, child, inner, child, group, ink, active = 2)
        assertTrue(Core.editNode(2, Rasterize))
        assertEquals(listOf(0, 1, 1, 0, 0), Core.info().layers.map { it.node.depth })
        assertEquals(1, Core.info().active)
        assertEquals(listOf(red, cyan, red, red), listOf(0, 1, 2, 4).map { pixels(it).single() })
    }

    @Test fun clippingIncludesTheBaseGroupAndOnlyTheChainImmediatelyBelow() {
        val clipped = ink.copy(node = LayerNode(alpha = LayerAlpha.Clip))
        val adjustment = filter.copy(node = filter.node.copy(alpha = LayerAlpha.Clip))
        stack(ink, child, group, clipped, adjustment, clipped, active = 4)
        assertTrue(Core.editNode(4, Rasterize))
        assertEquals(listOf(red, cyan, cyan, red), listOf(0, 1, 3, 4).map { pixels(it).single() })
        assertEquals(listOf(LayerAlpha.Clip, LayerAlpha.Clip), Core.info().layers.takeLast(2).map { it.node.alpha })
    }

    @Test fun deletingAFilterBaseDetachesItsClipsInsteadOfRetargetingThem() {
        val clipped = ink.copy(node = LayerNode(alpha = LayerAlpha.Clip))
        stack(ink, filter, clipped, clipped)
        val before = Core.info()
        assertTrue(Core.editNode(1, Rasterize))
        assertTrue(Core.info().layers.all { it.node.alpha == LayerAlpha.Normal })
        assertEquals(0, Core.info().active)
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
    }

    @Test fun filterBlendMetadataDoesNotChangePreviewProjectionOrBakedColor() {
        stack(ink, filter)
        assertTrue(Core.setLayerBlendMode(1, "multiply"))
        assertEquals(cyan, Core.pick(0, 0))
        assertTrue(Core.setLayerOpacity(1, 128))
        val before = Core.info()
        assertEquals("multiply", before.layers[1].blendMode)
        fun preview(original: Boolean) =
            Core.renderAdjustmentPreview(1, 1, 1, SetAdjustment.code, Invert.encode(), original)
        assertContentEquals(byteArrayOf(-128, -128, 127, -1), preview(false))
        assertContentEquals(byteArrayOf(0, 0, -1, -1), preview(true))
        assertEquals(before, Core.info())
        val expected = 0xff7f8080.toInt()
        assertEquals(expected, Core.pick(0, 0))
        assertTrue(Core.editNode(1, Rasterize))
        assertEquals(expected, pixels(0).single())
        assertEquals(expected, Core.pick(0, 0))
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertEquals(red, pixels(0).single())
        assertEquals(expected, Core.pick(0, 0))
        assertTrue(Core.redo())
        assertEquals(expected, Core.pick(0, 0))
    }

    @Test fun groupAndClipChainUseTheGroupBlendOnlyAfterFiltering() {
        val effect = filter.copy(blendMode = "multiply")
        stack(ink, child, effect.copy(node = effect.node.copy(depth = 1)), group)
        assertEquals(cyan, Core.pick(0, 0))
        assertTrue(Core.setLayerBlendMode(3, "multiply"))
        assertEquals(black, Core.pick(0, 0))
        stack(ink, child, group, effect.copy(node = effect.node.copy(alpha = LayerAlpha.Clip)))
        assertEquals(cyan, Core.pick(0, 0))
        assertTrue(Core.setLayerBlendMode(2, "multiply"))
        assertEquals(black, Core.pick(0, 0))
    }

    @Test fun spatialFilterKeepsItsColorWhenBlurExtendsOverTransparency() {
        val blur = filter.copy(node = filter.node.copy(argument = Gaussian.encode(listOf(3))))
        val dot = intArrayOf(0, 0, red, 0, 0)
        assertTrue(Core.replaceDocument(5, 1, listOf(ink, blur), arrayOf(dot, intArrayOf()), 1))
        fun projection() = IntArray(5) { Core.pick(it, 0) }
        val expected = projection()
        assertTrue((expected[1] ushr 24) in 1..254)
        assertEquals(0xff0000, expected[1] and 0xffffff)
        assertTrue(Core.setLayerBlendMode(1, "multiply"))
        assertContentEquals(expected, projection())
        assertTrue(Core.editNode(1, Rasterize))
        assertContentEquals(expected, pixels(0))
    }

    @Test fun partialOpacityUsesPremultipliedWeightsAndIgnoresSelectionAndTargetAlphaLock() {
        val source = intArrayOf(black, -1, 0x80808080.toInt())
        val mask = intArrayOf(-1, black, 0xff808080.toInt())
        val target = ink.copy(alphaLocked = true, node = LayerNode(maskEnabled = true), opacity = 99)
        val effect = filter.copy(
            opacity = 128, blendMode = "multiply",
            node = filter.node.copy(argument = Lineart.encode(listOf(255, 1))),
        )
        assertTrue(Core.replaceDocument(
            3, 1, listOf(target, effect), arrayOf(source, intArrayOf()), 1, masks = arrayOf(mask, null),
        ))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        val before = Core.info()
        assertTrue(Core.editNode(1, Rasterize))
        val after = Core.info()
        assertEquals(before.layers.take(1), after.layers)
        assertEquals(before.selection, after.selection)
        assertEquals(before.undoCount + 1, after.undoCount)
        // Android's reverieApplyFilterWithOpacity rounds output alpha before unpremultiplication.
        // The half-transparent gray becomes 0x3fffffff before fading back to the source.
        val expected = intArrayOf(0xff808080.toInt(), 0x7fffffff, 0x5fababab)
        assertContentEquals(expected, pixels(0))
        assertContentEquals(mask, pixels(0, mask = true))
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertContentEquals(source, pixels(0))
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
        assertContentEquals(expected, pixels(0))
        assertContentEquals(mask, pixels(0, mask = true))
    }

    @Test fun reversedGradientUsesTheLayerMappingAndUndoRestoresItsControls() {
        val ramp = LayerMapping.Gradient(listOf(GradientColorStop(0f, red), GradientColorStop(1f, cyan)), reverse = true)
        val effect = filter.copy(node = filter.node.copy(argument = GradientMap.encode(), mapping = ramp))
        val source = intArrayOf(black, -1)
        assertTrue(Core.replaceDocument(2, 1, listOf(ink, effect), arrayOf(source, intArrayOf()), 1))
        assertTrue(Core.editNode(1, Rasterize))
        assertContentEquals(intArrayOf(cyan, red), pixels(0))
        assertTrue(Core.undo())
        assertEquals(ramp, Core.info().layers[1].node.mapping)
        assertContentEquals(source, pixels(0))
    }

    @Test fun edgeDetectionMayFillTransparentAreasButSkipsCompletelyEmptyPaintLayers() {
        val edge = filter.copy(node = filter.node.copy(argument = Edges.encode(listOf(20, 0))))
        val source = IntArray(257).apply { this[128] = -1 }
        val blank = IntArray(source.size)
        assertTrue(Core.replaceDocument(
            source.size, 1, listOf(ink, ink, edge), arrayOf(source, blank, intArrayOf()), 2,
        ))
        assertTrue(Core.editNode(2, Rasterize))
        val output = pixels(0)
        // Mode 0 draws black contours on an opaque white field.
        assertEquals(-1, output.first())
        assertEquals(-1, output.last())
        assertContentEquals(blank, pixels(1))
        assertTrue(Core.undo())
        assertContentEquals(source, pixels(0))
    }

    @Test fun zeroOpacityAndAbsentTargetsStillRemoveTheFilterButHiddenFiltersBake() {
        for ((target, effect, result) in listOf(
            Triple(ink, filter.copy(opacity = 0), red),
            Triple(ink.copy(locked = true), filter, red),
            Triple(ink, filter.copy(visible = false), cyan),
        )) {
            stack(target, effect)
            val before = Core.info()
            assertTrue(Core.editNode(1, Rasterize))
            assertEquals(before.layers.take(1), Core.info().layers)
            assertEquals(result, pixels(0).single())
            assertTrue(Core.undo())
            assertEquals(before.copy(redoCount = 1), Core.info())
        }
    }

    @Test fun cannotRasterizeTheLastLayerOrAMemberOfALockedBranch() {
        for (layers in listOf(
            listOf(filter),
            listOf(ink, filter.copy(locked = true)),
            listOf(child, filter.copy(node = filter.node.copy(depth = 1)), group.copy(locked = true)),
        )) {
            val index = layers.indexOfFirst { it.node.adjustment }
            stack(*layers.toTypedArray(), active = index)
            val original = Core.info()
            assertFalse(Core.editNode(index, Rasterize))
            assertEquals(original, Core.info())
        }
    }
}
