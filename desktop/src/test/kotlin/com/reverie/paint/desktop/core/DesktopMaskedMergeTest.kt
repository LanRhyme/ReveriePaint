// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import kotlin.test.*

class DesktopMaskedMergeTest {
    private val black = 0xff000000.toInt()
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val upperMask = intArrayOf(-1, black, 0xff808080.toInt(), black)
    private val lowerMask = intArrayOf(black, -1, 0xff404040.toInt(), black)

    @AfterTest fun close() = Core.closeDocument()

    private fun pixels() = IntArray(4).also { assertTrue(Core.render(it)) }
    private fun mask(index: Int) = IntArray(4).also { assertTrue(Core.readLayer(index, it, mask = true)) }

    private fun scene(bottom: Boolean?, top: Boolean?, opacity: Int = 255) {
        fun node(enabled: Boolean?, name: String) = if (enabled == null) LayerNode(depth = 1) else LayerNode(
            depth = 1, maskEnabled = enabled, maskName = name, maskOpacity = 184, maskDefaultBlack = true,
        )
        val layers = listOf(
            LayerInfo(0, "Base", true, opacity, node = node(bottom, "Base mask"), colorLabel = 5),
            LayerInfo(0, "Ink", true, opacity, node = node(top, "Ink mask")),
            LayerInfo(0, "Outer", true, 255, node = LayerNode(LayerKind.Group)),
        )
        val masks = arrayOf(lowerMask.takeIf { bottom != null }, upperMask.takeIf { top != null }, null)
        assertTrue(Core.replaceDocument(
            4, 1, layers, arrayOf(IntArray(4) { blue }, IntArray(4) { red }, intArrayOf()), 1, masks,
        ))
        Core.ensureLayerUuids()
    }

    @Test fun eachEnabledMaskAffectsOnlyItsOwnLayerAndOneUndoRestoresBothDevices() {
        for (bottom in listOf(true, false, null)) for (top in listOf(true, false, null)) {
            for (opacity in listOf(255, 143)) {
                scene(bottom, top, opacity)
                val before = Core.info()
                val visible = pixels()
                if (opacity == 255 && bottom == true && top == true) {
                    assertEquals(red, visible[0])
                    assertEquals(blue, visible[1])
                    assertEquals(0, visible[3])
                }
                assertTrue(Core.mergeDown(1))
                val merged = Core.info()
                assertEquals(0, merged.active)
                assertEquals(2, merged.layers.size)
                assertEquals(before.layers.first().copy(opacity = 255, node = LayerNode(depth = 1)), merged.layers.first())
                assertContentEquals(visible, pixels(), "bottom=$bottom top=$top opacity=$opacity")
                assertTrue(Core.undo())
                assertEquals(before.layers, Core.info().layers)
                if (bottom != null) assertContentEquals(lowerMask, mask(0))
                if (top != null) assertContentEquals(upperMask, mask(1))
                assertTrue(Core.redo())
                assertContentEquals(visible, pixels())
            }
        }
    }

    @Test fun selectingOrLockingEitherMaskBlocksTheMergeWithoutCreatingHistory() {
        for (i in 0..1) {
            scene(true, true)
            assertTrue(Core.editNode(i, NodeAction.SelectMask))
            val focused = Core.info()
            assertFalse(Core.mergeDown(1))
            assertEquals(focused, Core.info())
            assertTrue(Core.selectLayer(1))
            assertTrue(Core.editNode(i, NodeAction.LockMask, 1))
            val locked = Core.info()
            assertFalse(Core.mergeDown(1))
            assertEquals(locked, Core.info())
            assertTrue(Core.undo())
            assertTrue(Core.mergeDown(1))
        }
    }
}
