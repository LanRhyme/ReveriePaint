// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.RasterLimits
import kotlin.test.*

class StudioResizeTest {
    private val limits = RasterLimits(8192, 16_777_216, 128, 67_108_864, 1024)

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
}
