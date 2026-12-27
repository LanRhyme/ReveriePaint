// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopLayerAlphaTest {
    private val blue = 0xff0000ff.toInt()
    private val red = 0xffff0000.toInt()
    private val green = 0xff00ff00.toInt()

    @AfterTest
    fun close() = Core.closeDocument()

    private fun mode(index: Int, alpha: LayerAlpha) = Core.editNode(index, NodeAction.SetAlpha, alpha.code)

    private fun baseStack() {
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, green))
        assertTrue(Core.importLayer("Shape", intArrayOf(red, 0), 2, 1, 0, 0))
        assertTrue(Core.importLayer("Ink", intArrayOf(blue, blue), 2, 1, 0, 0))
    }

    @Test
    fun clipUsesNearestBaseButInheritanceUsesAllLowerSiblings() {
        baseStack()
        assertTrue(mode(2, LayerAlpha.Clip))
        assertEquals(blue, Core.pick(0, 0))
        assertEquals(green, Core.pick(1, 0))
        assertFalse(Core.mergeDown(2))
        assertTrue(mode(2, LayerAlpha.Inherit))
        assertEquals(LayerAlpha.Inherit, Core.info().layers[2].node.alpha)
        assertEquals(blue, Core.pick(1, 0))
        assertTrue(Core.undo())
        assertEquals(LayerAlpha.Clip, Core.info().layers[2].node.alpha)
        assertEquals(green, Core.pick(1, 0))
        assertTrue(Core.redo())
        assertEquals(blue, Core.pick(1, 0))
        assertTrue(Core.setLayerVisible(0, false))
        assertEquals(0, Core.pick(1, 0))
        assertFalse(Core.renderAnimationFrame(2, -1, IntArray(2), 2, 1))
    }

    @Test
    fun chainedClipsKeepBaseOpacityAndLivePreviewsInSyncWithCommittedProjection() {
        baseStack()
        assertTrue(Core.setLayerVisible(0, false))
        assertTrue(Core.setLayerOpacity(1, 128))
        assertTrue(mode(2, LayerAlpha.Clip))
        assertEquals(0x800000ff.toInt(), Core.pick(0, 0))
        assertTrue(Core.addLayer("Top"))
        assertTrue(mode(3, LayerAlpha.Clip))
        assertTrue(Core.beginStroke(.5f, .5f, 1f, green, 8f, Core.ROUND))
        assertEquals(0x8000ff00.toInt(), Core.pick(0, 0))
        assertEquals(0, Core.pick(1, 0))
        assertTrue(Core.endStroke())
        assertEquals(0x8000ff00.toInt(), Core.pick(0, 0))
        val preview = Core.renderTransformPreview(2, 1, 0f, 0f, 1f, 1f, 0f, true)
        assertContentEquals(byteArrayOf(0, -128, 0, -128, 0, 0, 0, 0), preview)
        assertTrue(Core.setLayerVisible(1, false))
        assertEquals(0, Core.pick(0, 0))
        assertTrue(Core.removeLayer(1))
        assertTrue(Core.info().layers.all { it.node.alpha == LayerAlpha.Normal })
        assertEquals(green, Core.pick(1, 0))
        assertTrue(Core.undo())
        assertEquals(2, Core.info().layers.count { it.node.alpha == LayerAlpha.Clip })
    }

    @Test
    fun clippedGroupsAreIsolatedAndCanContainAnotherChain() {
        baseStack()
        assertTrue(Core.editNode(2, NodeAction.Group, name = "Nested"))
        assertTrue(mode(3, LayerAlpha.Clip))
        assertFalse(mode(2, LayerAlpha.Clip)) // The first child has no base in this group.
        assertTrue(Core.editNode(3, NodeAction.AddFill, red, "Override"))
        assertTrue(mode(3, LayerAlpha.Clip))
        assertEquals(red, Core.pick(0, 0))
        assertEquals(green, Core.pick(1, 0))
        assertTrue(Core.setLayerVisible(3, false))
        assertEquals(blue, Core.pick(0, 0))
        assertTrue(Core.setLayerLocked(4, true))
        assertFalse(mode(3, LayerAlpha.Inherit))
        assertTrue(Core.setLayerLocked(4, false))
        assertTrue(Core.editNode(3, NodeAction.MoveBelow, 2))
        assertEquals(LayerAlpha.Normal, Core.info().layers[2].node.alpha)
    }

    @Test
    fun invalidAlphaAndOrphanClipsRejectWithoutChangingTheDocument() {
        baseStack()
        val original = Core.info()
        assertFalse(Core.editNode(2, NodeAction.SetAlpha, 3))
        assertFalse(mode(0, LayerAlpha.Clip))
        assertFalse(mode(0, LayerAlpha.Inherit))
        val orphan = LayerInfo(0, "Clip", true, 255, node = LayerNode(LayerKind.Paint, alpha = LayerAlpha.Clip))
        assertFalse(Core.replaceDocument(1, 1, listOf(orphan), arrayOf(intArrayOf(green)), 0))
        assertEquals(original, Core.info())
    }
}
