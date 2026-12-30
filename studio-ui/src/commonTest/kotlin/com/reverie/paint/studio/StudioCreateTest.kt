// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.CanvasUnit
import com.reverie.paint.model.CanvasUnit.*
import com.reverie.paint.studio.create.CanvasPresetItem
import kotlin.test.*

private enum class CreatePreset(
    val width: String,
    val height: String,
    val unit: CanvasUnit = CanvasUnit.PX,
    val dpi: Int = 300,
) {
    Drawing("1600", "1100"),
    Square("2048", "2048"),
    FullHD("1920", "1080", dpi = 72),
    UHD("3840", "2160", dpi = 150),
    A4("210", "297", CanvasUnit.MM),
    Letter("8.5", "11", CanvasUnit.INCH),
}

class StudioCreateTest {
    private fun restrictedOptions() = CreateOptions { width, height ->
        if (width.toLong() * height <= 16_777_216L) 4 else 0
    }

    @Test fun desktopHostsDecideWhetherTheSameDimensionsFit() {
        val options = CreateOptions { w, h -> if (w.toLong() * h <= 36_000_000L) 6 else 0 }
        options.editWidth("6000")
        options.editHeight("6000")
        assertEquals(CanvasArea(0, 0, 6000, 6000), options.area)
        assertNull(options.problem)
        options.editHeight("6001")
        assertNull(options.area)
        assertEquals(CreateProblem.Pixels, options.problem)
        options.editWidth("8193")
        assertNull(options.area)
        assertEquals(CreateProblem.Dimensions, options.problem)
    }

    private fun CreateOptions.choose(next: CreatePreset) = choose(next.width, next.height, next.unit, next.dpi)

    private fun area(w: Int, h: Int) = CanvasArea(0, 0, w, h)

    @Test fun defaultAndCommonPresetsAreValidAndLeaveTheBackgroundAlone() {
        val options = restrictedOptions()
        assertEquals(area(1600, 1100), options.area)
        assertEquals(300, options.dpi)
        assertFalse(options.flags.transparent)
        options.flags = options.flags.copy(transparent = true, animation = true, pigmentMixing = true)
        for (preset in CreatePreset.entries) {
            options.choose(preset)
            assertNotNull(options.area)
            assertEquals(preset.dpi, options.dpi)
            assertEquals(preset.unit, options.unit)
            assertTrue(options.flags.transparent)
            assertTrue(options.flags.animation && options.flags.pigmentMixing)
        }
        options.choose(CreatePreset.Letter)
        assertEquals(area(2550, 3300), options.area)
        options.choose(CreatePreset.A4)
        assertEquals(area(2480, 3508), options.area)
        options.swap()
        assertEquals(area(3508, 2480), options.area)
        assertEquals("297", options.width)
        assertEquals("210", options.height)
    }

    @Test fun choosingSystemAndSavedPresetsKeepsPrintUnitsAndExactPixelsAtTheNewDensity() {
        for ((unit, w, h) in listOf(
            Triple(MM, "210", "297"), Triple(CM, "21", "29.70"), Triple(INCH, "8.27", "11.69"),
        )) {
            val options = restrictedOptions()
            options.editDpi("72")
            options.selectUnit(unit)
            options.choose(CanvasPresetItem(name = "A4", width = 2480, height = 3508))
            assertEquals(unit, options.unit)
            assertEquals(300, options.dpi)
            assertEquals(w, options.width)
            assertEquals(h, options.height)
            assertEquals(area(2480, 3508), options.area)
            options.editDpi("150")
            assertEquals(w, options.width)
            assertEquals(h, options.height)
            assertEquals(area(1240, 1754), options.area)
            options.editWidth("")
            options.editDpi("")
            options.choose(CanvasPresetItem(
                name = "Custom", width = 987, height = 1234, defaultPpi = 240, isCustom = true,
            ))
            assertEquals(unit, options.unit)
            assertEquals(240, options.dpi)
            assertEquals(area(987, 1234), options.area)
            options.editWidth(options.width)
            options.editHeight(options.height)
            options.selectUnit(PX)
            assertEquals("987", options.width)
            assertEquals("1234", options.height)
        }
    }

    @Test fun changingTheDisplayUnitNeverConvertsFromRoundedText() {
        val options = restrictedOptions()
        options.editDpi("1200")
        options.editWidth("8")
        options.editHeight("8191")
        repeat(100) {
            for (unit in listOf(MM, INCH, CM, PX)) {
                options.selectUnit(unit)
                assertEquals(unit, options.unit)
                assertEquals(area(8, 8191), options.area)
            }
        }
        assertEquals("8", options.width)
        assertEquals("8191", options.height)
    }

    @Test fun editingOneAxisAfterSwitchingUnitsDoesNotQuantizeTheOther() {
        val options = restrictedOptions()
        options.selectUnit(INCH)
        options.editWidth("5.123456789")
        options.selectUnit(PX)
        options.editHeight("1080")
        options.selectUnit(MM)
        options.swap()
        options.selectUnit(INCH)
        assertEquals("5.123456789", options.height)
        assertEquals(area(1080, 1537), options.area)
        options.editDpi("150")
        assertEquals(area(540, 769), options.area)
    }

    @Test fun changingDpiKeepsPixelsInPixelModeAndLengthsInPrintMode() {
        val options = restrictedOptions()
        options.editDpi("600")
        assertEquals(area(1600, 1100), options.area)
        options.selectUnit(MM)
        val mm = options.width
        options.editDpi("")
        assertNull(options.area)
        options.editDpi("300")
        assertEquals(mm, options.width)
        assertEquals(area(800, 550), options.area)
        options.choose(CreatePreset.A4)
        options.editDpi("600")
        assertEquals(area(4961, 7016), options.dimensions)
        assertEquals(CreateProblem.Pixels, options.problem)
        assertNull(options.area)
        options.selectUnit(PX)
        options.editDpi("300")
        assertEquals(area(4961, 7016), options.dimensions)
        options.selectUnit(CM)
        options.editDpi("150")
        assertEquals(area(2480, 3508), options.area)
    }

    @Test fun malformedOrOverlongEntriesNeverBecomeValidPrefixes() {
        val options = restrictedOptions()
        for (raw in listOf("", "12.5", "-10", "1234a", "1e3", "12 45", "1".repeat(1000), "10240")) {
            options.editWidth(raw)
            assertEquals(raw, options.width)
            assertEquals(CreateProblem.Dimensions, options.problem)
            assertNull(options.area)
        }
        options.editWidth("12x34")
        options.selectUnit(MM)
        assertEquals(PX, options.unit)
        assertEquals("12x34", options.width)
        options.editWidth("1024")
        options.selectUnit(MM)
        for (raw in listOf(".", "-12", "1.2.3", "12,3,", "NaN", "Infinity", "2e1", "0")) {
            options.editHeight(raw)
            assertEquals(raw, options.height)
            assertNull(options.area)
        }
        options.editHeight("25,4")
        assertEquals(area(1024, 300), options.area)
    }

    @Test fun invalidDpiBlocksCreationAndUnitChangesUntilRepaired() {
        val options = restrictedOptions()
        for (raw in listOf("", "-90", "71", "1201", "3000", "300dpi", "96.5", "300".repeat(20))) {
            options.editDpi(raw)
            assertEquals(raw, options.dpiText)
            assertNull(options.dpi)
            assertNull(options.area)
            assertEquals(CreateProblem.Density, options.problem)
            options.selectUnit(INCH)
            assertEquals(PX, options.unit)
        }
        for (raw in listOf("72", "1200")) {
            options.editDpi(raw)
            assertEquals(area(1600, 1100), options.area)
            assertEquals(raw.toInt(), options.dpi)
        }
    }

    @Test fun sizeBoundariesAndTotalPixelsAreCheckedSeparately() {
        val options = restrictedOptions()
        options.editWidth("7")
        assertEquals(CreateProblem.Dimensions, options.problem)
        options.editWidth("8")
        options.editHeight("8")
        assertEquals(area(8, 8), options.area)
        options.editHeight("8193")
        assertNull(options.area)
        options.editHeight("8192")
        options.editWidth("2048")
        assertEquals(area(2048, 8192), options.area)
        options.editWidth("2049")
        assertEquals(CreateProblem.Pixels, options.problem)
        assertNull(options.area)
        options.editWidth("8192")
        assertNull(options.area)
    }
}
