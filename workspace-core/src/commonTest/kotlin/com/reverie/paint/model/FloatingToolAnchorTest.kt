// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class FloatingToolAnchorTest {
    private val out = WindowOrigin()

    private fun resolve(anchor: FloatingEdgeAnchor, hostW: Float, hostH: Float, w: Float = 360f, h: Float = 84f) =
        resolveEdgeAnchor(anchor, w, h, hostW, hostH, 0f, 0f, w, h, 48f, out)

    @Test fun bottomRightMarginsSurviveResizingAndExpandingTheNudgeControls() {
        val anchor = assertNotNull(captureEdgeAnchor(562.5f, 512f, 360f, 84f, 950f, 620f))
        assertEquals(FloatingEdgeAnchor(true, true, 27.5f, 24f), anchor)
        assertEquals(anchor, FloatingEdgeAnchor.decode(anchor.encode()))

        assertSame(out, resolve(anchor, 636f, 546f, h = 206f))
        assertEquals(248.5f, out.x)
        assertEquals(316f, out.y)
        // Temporary clamping when a dock gets narrower must not replace the saved anchor.
        resolve(anchor, 368f, 90f)
        assertEquals(0f, out.x)
        assertEquals(0f, out.y)
        resolve(anchor, 950f, 620f)
        assertEquals(562.5f, out.x)
        assertEquals(512f, out.y)
    }

    @Test fun tuckedToolbarsKeepTheGripReachableEvenInAnOversizedLayout() {
        for (side in listOf(-500f, 800f)) {
            val origin = clampPlacedWindowOrigin(side, 900f, 320f, 180f, 0f, 0f, 360f, 84f, 48f, out)
            val anchor = assertNotNull(captureEdgeAnchor(origin.x, origin.y, 360f, 84f, 320f, 180f))
            assertEquals(-312f, anchor.marginX)
            assertEquals(-36f, anchor.marginY)
            resolve(anchor, 640f, 480f, w = 240f, h = 72f)
            assertEquals(if (side < 0f) -192f else 592f, out.x)
            assertEquals(432f, out.y)
        }
    }

    @Test fun aCenteredPanelUsesTopLeftAndAPartlyHiddenPanelIsStillPositioned() {
        val center = assertNotNull(captureEdgeAnchor(140f, 198f, 360f, 84f, 640f, 480f))
        assertEquals(FloatingEdgeAnchor(false, false, 140f, 198f), center)
        val tucked = assertNotNull(captureEdgeAnchor(-1f, 0f, 360f, 84f, 640f, 480f))
        assertEquals(-1f, tucked.marginX)
        assertNull(captureEdgeAnchor(-1f, -1f, 360f, 84f, 640f, 480f))
        assertNull(captureEdgeAnchor(0f, 0f, 360f, 84f, 0f, 480f))
        assertNull(captureEdgeAnchor(Float.NaN, 0f, 360f, 84f, 640f, 480f))
        assertNull(FloatingEdgeAnchor.decode("L:0,B:Infinity"))
    }
}
