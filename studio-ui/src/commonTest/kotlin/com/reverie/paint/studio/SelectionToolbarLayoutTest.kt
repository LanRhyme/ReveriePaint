/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.studio

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals

class SelectionToolbarLayoutTest {
    @Test
    fun `phone keeps clipboard accessible and folds one more button below minimum width`() {
        val full = 398f
        // A 360dp phone leaves 296dp after floating-panel margins and padding.
        assertEquals(SelectionToolbarLayout.COMPACT, SelectionToolbarLayout.choose(296f, full, true))
        assertEquals(SelectionToolbarLayout.COMPACT, SelectionToolbarLayout.choose(284f, full, true))
        assertEquals(SelectionToolbarLayout.MINIMAL, SelectionToolbarLayout.choose(283f, full, true))
        assertEquals(SelectionToolbarLayout.MINIMAL, SelectionToolbarLayout.choose(256f, full, true))
        assertEquals(SelectionToolbarLayout.COMPACT, SelectionToolbarLayout.choose(256f, full, false))
    }

    @Test
    fun `wide layout requires all localized labels to fit including font scaling`() {
        assertEquals(SelectionToolbarLayout.FULL, SelectionToolbarLayout.choose(534f, 534f, true))
        assertEquals(SelectionToolbarLayout.COMPACT, SelectionToolbarLayout.choose(534f, 535f, true))
        assertEquals(SelectionToolbarLayout.FULL, SelectionToolbarLayout.choose(901f, 780f, true))
    }

    @Test
    fun omitUnsupportedCommandsFromTheWidthBudget() {
        assertEquals(SelectionToolbarLayout.COMPACT, SelectionToolbarLayout.choose(188f, 320f, false, false))
        assertEquals(SelectionToolbarLayout.MINIMAL, SelectionToolbarLayout.choose(187f, 320f, false, false))
        assertEquals(4, SelectionToolbarLayout.MINIMAL.slots(hasToolOption = false, hasClipboard = false))
        assertEquals(5, SelectionToolbarLayout.MINIMAL.slots(hasToolOption = true, hasClipboard = true))
        assertEquals(6, SelectionToolbarLayout.COMPACT.slots(hasToolOption = true, hasClipboard = true))
    }

    @Test
    fun bubbleMenuClampsToShortWindowsAndKeepsItsArrowOnTheAnchorSide() {
        var arrow: ArrowDirection? = null
        val provider = BubblePopupPositionProvider { _, direction, _, _ -> arrow = direction }
        fun position(anchor: IntRect, window: IntSize, size: IntSize) =
            provider.calculatePosition(anchor, window, LayoutDirection.Ltr, size)
        assertEquals(
            IntOffset(16, 132),
            position(IntRect(0, 240, 44, 284), IntSize(320, 300), IntSize(150, 100)),
        )
        assertEquals(ArrowDirection.DOWN, arrow)
        assertEquals(
            IntOffset(154, 66),
            position(IntRect(276, 14, 320, 58), IntSize(320, 300), IntSize(150, 100)),
        )
        assertEquals(ArrowDirection.UP, arrow)
        assertEquals(IntOffset.Zero, position(IntRect.Zero, IntSize(40, 38), IntSize(150, 100)))
        assertEquals(
            IntOffset(5, 3),
            position(IntRect(20, 90, 64, 106), IntSize(160, 106), IntSize(150, 100)),
        )
        assertEquals(ArrowDirection.DOWN, arrow)
    }
}
