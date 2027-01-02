// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.create

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CreateMotionTest {
    private val card = CanvasPresetItem("a", "A", width = 640, height = 480, isCustom = true)
    private val duplicate = card.copy(id = "b")
    private val presets = listOf(card, duplicate)

    @Test fun `a square keeps the chosen orientation while a rectangle follows its dimensions`() {
        assertFalse(canvasIsLandscape(2048, 2048, squareLandscape = false))
        assertTrue(canvasIsLandscape(2048, 2048, squareLandscape = true))
        assertTrue(canvasIsLandscape(2049, 2048, squareLandscape = false))
        assertFalse(canvasIsLandscape(2048, 2049, squareLandscape = true))
    }

    @Test fun `a custom size has a departure even before saving creates its first matching card`() {
        assertTrue(CreatePane.Inspector.linksPaper(wide = false, hasSelectedPaper = false))
        assertTrue(CreatePane.Presets.linksPaper(wide = false, hasSelectedPaper = true))
        assertFalse(CreatePane.Presets.linksPaper(wide = false, hasSelectedPaper = false))
    }

    @Test fun `templates and side by side panes never take over the preview`() {
        assertFalse(CreatePane.Templates.linksPaper(wide = false, hasSelectedPaper = true))
        for (pane in CreatePane.entries) {
            assertFalse(pane.linksPaper(wide = true, hasSelectedPaper = true))
        }
    }

    @Test fun `the last tapped card owns the flight even when two presets have identical dimensions`() {
        assertSame(duplicate, presets.paperForPreview("b", 640, 480, 300, false))
        assertSame(card, presets.paperForPreview("a", 640, 480, 300, false))
    }

    @Test fun `missing selection falls back only to a matching card in this section`() {
        assertSame(card, presets.paperForPreview("removed", 640, 480, 300, false))
        assertSame(card, presets.paperForPreview(null, 640, 480, 300, false))
        assertNull(emptyList<CanvasPresetItem>().paperForPreview("a", 640, 480, 300, false))
    }

    @Test fun `edited dimensions resolution and type cannot fly back to a stale preset`() {
        assertNull(presets.paperForPreview("a", 480, 640, 300, false))
        assertNull(presets.paperForPreview("a", 640, 480, 150, false))
        assertNull(presets.paperForPreview("a", 640, 480, 300, true))
        assertNull(presets.paperForPreview("a", 0, 0, 0, false))
    }

    @Test fun `a built in infinite canvas still represents a resized frame but a saved frame stays exact`() {
        val infinite = card.copy(isCustom = false, isInfinite = true)
        val saved = duplicate.copy(isInfinite = true)
        assertSame(infinite, listOf(infinite).paperForPreview(null, 1280, 960, 72, true))
        assertNull(listOf(saved).paperForPreview("b", 1280, 960, 72, true))
        assertSame(saved, listOf(saved).paperForPreview("b", 640, 480, 300, true))
    }
}
