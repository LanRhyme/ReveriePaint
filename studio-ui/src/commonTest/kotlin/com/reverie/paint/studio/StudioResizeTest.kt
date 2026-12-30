// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterLimits
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.TypographyConfig
import kotlin.test.*

class StudioResizeTest {
    private val limits = RasterLimits(8192, 16_777_216, 128, 67_108_864, 1024)

    @Test fun editableTextAllowsCanvasTranslationsButStillProtectsAgainstResampling() {
        val text = LayerNode(textItems = listOf(TypographyConfig(text = "Caption")))
        val layer = StudioLayer(1L, "Hidden", false, true, 255, node = text)
        val state = StudioState().apply {
            document = StudioDocument(64, 32, listOf(layer), 0, false, false, false)
        }
        assertTrue(state.available(Command.Crop))
        assertTrue(state.available(Command.ResizeCanvas))
        assertFalse(state.available(Command.ResizeImage))
        assertFalse(state.available(Command.CanvasCW))
        assertFalse(state.available(Command.CanvasCCW))
        state.busy = true
        assertFalse(state.available(Command.Crop))
        assertFalse(state.available(Command.ResizeCanvas))
    }

    @Test fun proportionUsesOriginalAspectFromEitherAxisWithoutRoundingDrift() {
        val options = ResizeOptions(1920, 1080, false)
        assertFalse(options.changed)
        options.changeWidth("101")
        assertEquals(Resize.Image(101, 57, false), options.plan(limits, 1))
        options.changeHeight("1080")
        assertFalse(options.changed)
        options.changeWidth("1")
        assertEquals(Resize.Image(1, 1, false), options.plan(limits, 1))
        options.changeHeight("")
        assertNull(options.plan(limits, 1))
        options.constrain(false)
        options.changeWidth("960")
        options.changeHeight("123")
        options.nearest = true
        assertEquals(Resize.Image(960, 123, true), options.plan(limits, 1))
        options.constrain(true)
        assertEquals(Resize.Image(960, 540, true), options.plan(limits, 1))
    }

    @Test fun canvasAnchorWorksForMixedCroppingAndExpansion() {
        val options = ResizeOptions(100, 200, true)
        assertFalse(options.proportional)
        options.changeWidth("111")
        options.changeHeight("47")
        assertTrue(options.clips)
        for (x in 0..2) for (y in 0..2) {
            options.horizontal = x
            options.vertical = y
            assertEquals(
                Resize.Canvas(111, 47, listOf(0, 5, 11)[x], listOf(0, -76, -153)[y]),
                options.plan(limits, 2),
            )
        }
        options.changeHeight("203")
        assertFalse(options.clips)
    }

    @Test fun dimensionsMustFitEveryLayerAndInvalidPastesDoNotTruncate() {
        val options = ResizeOptions(1200, 600, true)
        options.changeWidth("8192")
        options.changeHeight("2048")
        assertNotNull(options.plan(limits, 4))
        assertNull(options.plan(limits, 5))
        for (value in listOf("0", "", "8193", "10000", "999999999")) {
            options.changeWidth(value)
            assertNull(options.plan(limits, 1))
        }
        options.changeWidth("12x")
        assertEquals("999999999", options.width)
        options.changeWidth("8192")
        options.changeHeight("2049")
        assertNull(options.plan(limits, 1))
    }

    @Test fun bothResizeModesAccountForHiddenMasksSavedSelectionsAndUnexposedKeys() {
        val ink = StudioLayer(1L, "Ink", true, false, 255)
        val hidden = StudioLayer(2L, "Hidden", false, true, 255, node = LayerNode(maskEnabled = false))
        val document = StudioDocument(1024, 1024, listOf(ink, hidden), 0, false, false, false)
        val masked = document.copy(layers = document.layers + hidden.copy(id = 3L, node = LayerNode(maskEnabled = true)))
        fun animation(count: Int) = RasterTimeline(
            24, 0, 30, 0, listOf(RasterTrack(0, List(count) { RasterKeyframe(it + 1) })),
        )
        for (canvas in listOf(false, true)) {
            val options = ResizeOptions(document.width, document.height, canvas)
            options.changeWidth("4096")
            options.changeHeight("4096")
            // Four planes fit: two hosts, one disabled mask, one additional drawing.
            assertNotNull(options.plan(limits, document, 4, animation(2)))
            assertNull(options.plan(limits, document, 5, null))
            assertNull(options.plan(limits, document, 0, animation(3)))
            assertNull(options.plan(limits, masked, 0, null))
            options.changeWidth("2048")
            assertNotNull(options.plan(limits, masked, 5, animation(3)))
        }
    }
}
