// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.workspace.PaletteAnchor
import kotlin.test.Test
import kotlin.test.assertEquals

class QuickColorPlacementTest {
    private val host = IntSize(900, 701)
    private val panel = IntSize(212, 287)
    private val ball = IntSize(46, 46)

    @Test fun beforeDraggingTheGripFollowsTheExpandedWindowEvenAtTheEdges() {
        val placement = QuickColorPlacement()
        assertEquals(IntOffset(344, 207), placement.position(host, IntSize.Zero, 1f, null))
        assertEquals(IntOffset(344, 207), placement.position(host, panel, 1f, PaletteAnchor()))
        val corner = PaletteAnchor(898f, 700f)
        assertEquals(IntOffset(688, 414), placement.position(host, panel, 1f, corner))
        placement.collapsed = true
        assertEquals(IntOffset(771, 414), placement.position(host, ball, 1f, corner))
        placement.settle(host, ball, 1f, corner)
        assertEquals(IntOffset(427, 207), placement.position(host, ball, 1f, null))
        assertEquals(IntOffset(83, 0), placement.position(host, ball, 1f, PaletteAnchor(5f, 2f)))
    }

    @Test fun pointerOffsetsArePixelsAndPanelSizeIncludesTheGripAtHighDensity() {
        val placement = QuickColorPlacement()
        val pointer = PaletteAnchor(372f, 322f)
        val large = IntSize(1800, 1402)
        assertEquals(IntOffset(262, 202), placement.position(large, IntSize(424, 574), 2f, pointer))
        placement.collapsed = true
        assertEquals(IntOffset(428, 202), placement.position(large, IntSize(92, 92), 2f, pointer))
    }

    @Test fun nearestEdgeMarginsSurviveHostAndDensityChangesWithoutLosingSubpixelMotion() {
        val placement = QuickColorPlacement()
        repeat(3) { placement.move(Offset(.3f, .3f), host, panel, 1f, null) }
        assertEquals(IntOffset(345, 208), placement.position(host, panel, 1f, null))
        placement.move(Offset(329f, 201f), host, panel, 1f, null)
        val changedPointer = PaletteAnchor(10f, 10f)
        assertEquals(IntOffset(674, 409), placement.position(host, panel, 1f, changedPointer))
        val large = IntSize(1100, 900)
        assertEquals(IntOffset(874, 608), placement.position(large, panel, 1f, null))
        assertEquals(IntOffset(662, 321), placement.position(large, IntSize(424, 574), 2f, null))
        val tiny = IntSize(120, 90)
        assertEquals(IntOffset.Zero, placement.position(tiny, tiny, 1f, null))
        placement.settle(tiny, tiny, 1f, null)
        assertEquals(IntOffset(674, 409), placement.position(host, panel, 1f, null))
    }

    @Test fun draggingAndReversingTheTransitionKeepsTheWholePanelReachable() {
        val placement = QuickColorPlacement()
        placement.move(Offset(-2000f, -2000f), host, panel, 1f, null)
        assertEquals(IntOffset.Zero, placement.position(host, panel, 1f, null))
        placement.move(Offset(2000f, 2000f), host, panel, 1f, null)
        assertEquals(IntOffset(688, 414), placement.position(host, panel, 1f, null))
        val middle = IntSize(128, 172)
        val resized = IntSize(1100, 901)
        placement.collapsed = true
        assertEquals(IntOffset(730, 414), placement.position(host, middle, 1f, null))
        assertEquals(IntOffset(930, 614), placement.position(resized, middle, 1f, null))
        placement.collapsed = false
        assertEquals(IntOffset(930, 614), placement.position(resized, middle, 1f, null))
        assertEquals(IntOffset(730, 414), placement.position(host, middle, 1f, null))
        assertEquals(IntOffset(688, 414), placement.position(host, panel, 1f, null))
    }

    @Test fun expandingAfterDraggingTheBallRebasesTheNextCollapseOnTheVisibleGrip() {
        val placement = QuickColorPlacement()
        placement.collapsed = true
        placement.move(Offset(2000f, 2000f), host, ball, 1f, null)
        assertEquals(IntOffset(854, 655), placement.position(host, ball, 1f, null))
        placement.collapsed = false
        assertEquals(IntOffset(770, 548), placement.position(host, IntSize(130, 153), 1f, null))
        assertEquals(IntOffset(688, 414), placement.position(host, panel, 1f, null))
        placement.settle(host, panel, 1f, null)
        placement.collapsed = true
        assertEquals(IntOffset(771, 414), placement.position(host, ball, 1f, null))
        placement.settle(host, ball, 1f, null)
        assertEquals(IntOffset(971, 414), placement.position(IntSize(1100, 701), ball, 1f, null))
    }
}
