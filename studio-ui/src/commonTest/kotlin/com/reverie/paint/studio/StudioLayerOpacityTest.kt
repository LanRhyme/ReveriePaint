// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import kotlin.test.*

class StudioLayerOpacityTest {
    private val ink = StudioLayer(5L, "Ink", true, false, 127)
    private val filter = ink.copy(id = 6L, node = LayerNode(LayerKind.Adjustment))
    private val paper = ink.copy(id = 7L, isBackground = true)
    private val previews = mutableListOf<Int?>()
    private val edits = mutableListOf<LayerEdit.Opacity>()
    private val state = StudioState().also {
        it.document = it.document.copy(width = 128, height = 128, layers = listOf(ink, filter, paper), active = 1)
        it.layerOpacity.onPreview = { previews.add(it?.value) }
    }
    private val opacity = state.layerOpacity

    @Test fun inlineScrubThrottlesOnlyThePreviewAndPublishesTheEditBeforeClearing() {
        val drag = opacity.begin(0, ink.id, inline = true)
        drag.change(110, 0)
        drag.change(100, 39)
        assertEquals(100, drag.value)
        drag.change(90, 40)
        drag.change(79, 42)
        drag.finish {
            assertEquals(listOf<Int?>(110, 90), previews)
            edits.add(it)
        }
        drag.finish { fail("duplicate commit") }
        assertEquals(LayerEdit.Opacity(0, 79), edits.single())
        assertEquals(listOf(110, 90, null), previews)
        assertFalse(opacity.cancel())
        assertSame(filter, state.document.current)
    }

    @Test fun inlineRoundTripKeepsTheOriginalByteEvenWhenItsPercentageIsAmbiguous() {
        val drag = opacity.begin(0, ink.id, inline = true)
        drag.changePercent(80)
        assertEquals(204, drag.value)
        drag.changePercent(50)
        assertEquals(127, drag.value)
        drag.finish { fail("back at initial opacity") }
        assertNull(previews.last())
    }

    @Test fun filterScrubUpdatesOnlyItsNumberButItsSliderPreviewsEveryFiftyMilliseconds() {
        val row = opacity.begin(1, filter.id, inline = true)
        row.change(92)
        assertEquals(92, row.value)
        row.finish(edits::add)
        assertEquals(LayerEdit.Opacity(1, 92), edits.single())
        assertTrue(previews.isEmpty())
        val slider = opacity.begin(1, filter.id)
        slider.change(26, 0)
        slider.change(93, 49)
        slider.change(107, 50)
        assertTrue(opacity.cancel())
        slider.change(113, 100)
        slider.finish { fail("cancelled slider resumed") }
        assertEquals(127, slider.value)
        assertEquals(listOf(26, 107, null), previews)
    }

    @Test fun staleReleasesCannotClearANewerPreviewOrEditAnotherRow() {
        val first = opacity.begin(0, ink.id)
        first.change(86)
        val next = opacity.begin(1, filter.id)
        next.change(203)
        first.cancel()
        first.finish { fail("superseded") }
        assertEquals(listOf(86, null, 203), previews)
        state.document = state.document.copy(layers = listOf(filter, ink, paper))
        next.finish { fail("row moved") }
        assertNull(previews.last())
        assertFalse(opacity.cancel())
    }

    @Test fun backgroundWrongIdAndBusyStateCannotStartAPreviewOrCommit() {
        fun blocked(index: Int, id: Long) {
            val drag = opacity.begin(index, id)
            drag.change(44)
            drag.finish { fail("unexpected edit") }
            assertFalse(opacity.cancel())
        }
        blocked(2, paper.id)
        blocked(1, ink.id)
        state.busy = true
        blocked(0, ink.id)
        assertTrue(previews.isEmpty())
    }
}
