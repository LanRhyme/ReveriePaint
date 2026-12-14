/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class PluginPanelBoundsTest {

    @Test
    fun `cursor anchor places panel near pointer and clamps within host`() {
        val below = resolvePluginPanelAnchorOrigin(
            anchor = "cursor",
            x = null,
            y = null,
            unit = "dp",
            offsetXDp = 0f,
            offsetYDp = 0f,
            cursorPx = 500f to 200f,
            panelWidthPx = 200f,
            panelHeightPx = 180f,
            hostWidthPx = 1280f,
            hostHeightPx = 800f,
            density = 1f,
        )
        assertEquals(400f, below.first, 0.5f)
        assertEquals(218f, below.second, 0.5f)

        // 光标贴近底边时自动翻转至光标上方
        val flippedAbove = resolvePluginPanelAnchorOrigin(
            anchor = "cursor",
            x = null,
            y = null,
            unit = "dp",
            offsetXDp = 0f,
            offsetYDp = 0f,
            cursorPx = 1250f to 760f,
            panelWidthPx = 200f,
            panelHeightPx = 180f,
            hostWidthPx = 1280f,
            hostHeightPx = 800f,
            density = 1f,
        )
        assertEquals(1080f, flippedAbove.first, 0.5f)
        assertEquals(562f, flippedAbove.second, 0.5f)
    }

    @Test
    fun `ratio unit and corner anchors compute expected coordinates`() {
        val ratioPos = resolvePluginPanelAnchorOrigin(
            anchor = null,
            x = 0.5f,
            y = 0.25f,
            unit = "ratio",
            offsetXDp = 0f,
            offsetYDp = 0f,
            cursorPx = null,
            panelWidthPx = 200f,
            panelHeightPx = 100f,
            hostWidthPx = 1000f,
            hostHeightPx = 800f,
            density = 1f,
        )
        assertEquals(500f, ratioPos.first, 0.5f)
        assertEquals(200f, ratioPos.second, 0.5f)

        val topRight = resolvePluginPanelAnchorOrigin(
            anchor = "top_right",
            x = null,
            y = null,
            unit = "dp",
            offsetXDp = -10f,
            offsetYDp = 8f,
            cursorPx = null,
            panelWidthPx = 200f,
            panelHeightPx = 100f,
            hostWidthPx = 1000f,
            hostHeightPx = 800f,
            density = 1f,
            marginDp = 12f,
        )
        assertEquals(778f, topRight.first, 0.5f)
        assertEquals(20f, topRight.second, 0.5f)
    }
}
