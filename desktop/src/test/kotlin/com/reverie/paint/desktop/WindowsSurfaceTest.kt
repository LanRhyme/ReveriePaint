// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.awt.Container
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowsSurfaceTest {
    private class Layer(val handles: Pair<Long, Long>? = null) : Container() {
        init {
            setBounds(0, 0, 800, 600)
        }

        override fun isShowing() = isVisible
    }

    private fun Layer.resolve() = windowsSurface(12L) { (it as Layer).handles }

    @Test fun selectsOnlyVisibleFullContentCanvasOnTheSameParent() {
        val pane = Layer()
        val nested = Layer()
        pane.add(nested)
        nested.add(Layer(12L to 34L))
        pane.add(Layer(22L to 33L))
        pane.add(Layer(12L to 0L))
        pane.add(Layer(12L to 55L).apply { isVisible = false })
        pane.add(Layer(12L to 66L).apply { setSize(320, 200) })
        pane.add(Layer(12L to 77L).apply { setLocation(10, 0) })
        assertEquals(34L, pane.resolve())

        nested.setLocation(0, 40)
        assertEquals(12L, pane.resolve())
    }

    @Test fun fallsBackOnMissingAmbiguousOrDetachedPeersAndResolvesAgainAfterReplacement() {
        val pane = Layer()
        assertEquals(12L, pane.resolve())
        val old = Layer(12L to 34L)
        pane.add(old)
        pane.add(Layer(12L to 56L))
        assertEquals(12L, pane.resolve())
        pane.remove(old)
        assertEquals(56L, pane.resolve())
        assertEquals(12L, pane.windowsSurface(12L) { error("Detached peer") })
        pane.setSize(0, 0)
        assertEquals(12L, pane.windowsSurface(12L) { throw AssertionError("No visible surface") })
    }
}
