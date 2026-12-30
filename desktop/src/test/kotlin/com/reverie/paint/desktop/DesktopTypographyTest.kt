// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.reverie.paint.desktop.core.desktopRasterLimits
import com.reverie.paint.document.MAX_LAYER_TEXT_ITEMS
import com.reverie.paint.document.MAX_TEXT_ITEM_LENGTH
import com.reverie.paint.model.TypographyConfig
import java.awt.Rectangle
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopTypographyTest {
    private val width = 360
    private val height = 300
    private val sample = TypographyConfig(
        text = "Rain", textColor = "#ff0000", posX = 40f, posY = 32f, boxWidth = 240f, fontSize = 32f,
    )

    private fun render(config: TypographyConfig, opacity: Double = 1.0) =
        DesktopTypography.render(listOf(config), width, height, opacity)

    private fun bounds(pixels: IntArray): Rectangle {
        val result = Rectangle(-1, -1, -1, -1)
        for (i in pixels.indices) if (pixels[i] ushr 24 > 0) result.add(i % width, i / width)
        assertTrue(result.width > 0 && result.height > 0)
        return result
    }

    @Test
    fun promptMatchesTheTextPlaneBeforeCanvasRotationInBothDirections() {
        val root = Files.createTempDirectory("reverie-prompt-").toFile()
        try {
            val fonts = DesktopFontStore(root)
            for (vertical in listOf(false, true)) {
                val config = sample.copy(
                    text = "Prompt", posX = 16f, posY = 16f, isVertical = vertical,
                    fontSize = 24f, boxHeight = 192f, isItalic = true,
                )
                val rotated = config.copy(rotationDeg = 45f, posX = 37f, posY = 99f)
                val label = checkNotNull(desktopTextPlaceholder(rotated, .5f, fonts))
                assertEquals(DesktopTypography.measure(config), label.size)
                val bitmap = ImageBitmap(width, height)
                CanvasDrawScope().draw(
                    Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(width.toFloat(), height.toFloat()),
                ) { label.draw(this, Offset(16f, 16f)) }
                val actual = bitmap.toPixelMap()
                val expected = render(config, .5 * .45)
                assertTrue(expected.any { it ushr 24 > 0 })
                for (i in expected.indices) {
                    val alpha = actual[i % width, i / width].alpha * 255f
                    assertTrue(abs(alpha - (expected[i] ushr 24)) < 1f)
                }
            }
            assertEquals(null, desktopTextPlaceholder(sample.copy(boxWidth = 8192f), 1f, fonts))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun horizontalLayoutHonorsExplicitLinesWrappingAndTrailingBlankLines() {
        fun measure(text: String, spacing: Float = 1f, width: Float = 240f) = DesktopTypography.measure(
            sample.copy(text = text, lineHeightMultiplier = spacing, boxWidth = width),
        )

        assertEquals(240, measure("").width)
        assertEquals(32, measure("A", width = 24f).width)
        val single = measure("Rain").height
        assertTrue(single > 0)
        val two = measure("Rain\nFall").height
        assertTrue(two > single)
        assertEquals(two, measure("Rain\n").height)
        assertTrue(measure("Rain\n\nFall").height > two)
        assertTrue(measure("Rain\nFall", 1.6f).height > two)
        assertTrue(measure("Rain Rain Rain Rain", width = 60f).height > two)
        assertTrue(measure("甲乙丙丁戊己", width = 40f).height > two)
        assertTrue(measure("😀😀", width = 32f).height > 0)
    }

    @Test
    fun horizontalRunsUseTheSameFontStylesAndAdvancesForPreviewAndStamp() {
        val source = render(sample)
        val left = bounds(source)
        val center = bounds(render(sample.copy(alignment = 1)))
        val right = bounds(render(sample.copy(alignment = 2)))
        assertTrue(left.x < center.x && center.x < right.x)
        assertTrue(abs(2 * center.x - left.x - right.x) <= 2)
        assertTrue(bounds(render(sample.copy(letterSpacingSp = 6f))).width > left.width)
        assertTrue(bounds(render(sample.copy(fontSize = 52f))).height > left.height)
        for (variant in listOf(
            sample.copy(isBold = true), sample.copy(isItalic = true), sample.copy(isUnderline = true),
        )) assertFalse(render(variant).contentEquals(source))
        assertContentEquals(render(sample.copy(text = "RAIN")), render(sample.copy(isAllCaps = true)))
        assertContentEquals(source, render(sample))
    }

    @Test
    fun verticalCjkUsesSharedColumnBoundsDirectionAndAlignment() {
        val config = sample.copy(text = "甲乙丙", isVertical = true, boxHeight = 64f, lineHeightMultiplier = 1.25f)
        assertEquals(IntSize(80, 64), DesktopTypography.measure(config))
        fun lowerGlyphCenter(rtl: Boolean): Double {
            val pixels = render(config.copy(verticalRtl = rtl))
            return pixels.indices.filter { it / width >= 70 && pixels[it] ushr 24 > 0 }.map { it % width }.average()
        }
        assertTrue(lowerGlyphCenter(true) > lowerGlyphCenter(false) + 32)
        val one = config.copy(text = "甲", boxHeight = 128f)
        assertEquals(IntSize(40, 128), DesktopTypography.measure(one))
        assertTrue(bounds(render(one.copy(alignment = 2))).y >= bounds(render(one)).y + 94)
    }

    @Test
    fun rotationUsesTheUnrotatedCenterAndNeverAllocatesAStampOutsideTheCanvas() {
        val config = sample.copy(text = "Paint", alignment = 1, posY = 100f)
        val plain = bounds(render(config))
        val rotated = bounds(render(config.copy(rotationDeg = 90f)))
        assertTrue(plain.width > plain.height)
        assertTrue(abs(plain.width - rotated.height) <= 3)
        assertTrue(abs(plain.height - rotated.width) <= 3)
        val pivotX = config.posX + config.boxWidth / 2
        val pivotY = config.posY + DesktopTypography.measure(config).height / 2f
        assertTrue(abs(rotated.centerX - (pivotX - (plain.centerY - pivotY))) <= 3)
        assertTrue(abs(rotated.centerY - (pivotY + (plain.centerX - pivotX))) <= 3)
        val clipped = render(config.copy(posX = -118f))
        assertTrue(clipped.count { it != 0 } in 1 until render(config).count { it != 0 })
        assertTrue(render(config.copy(posY = -500f)).all { it == 0 })
    }

    @Test
    fun straightArgbUsesBrushOpacityAndLaterItemsCoverEarlierItems() {
        val red = sample.copy(text = "画", textColor = "#00ff0000", fontSize = 70f)
        val blue = red.copy(id = "other", textColor = "blue")
        val half = render(red, 0.5)
        assertEquals(width * height, half.size)
        assertEquals(127, half.maxOf { it ushr 24 })
        assertTrue(half.any { it == 0x7fff0000 })
        val both = DesktopTypography.render(listOf(red, blue), width, height, 1.0)
        assertTrue(both.any { it == 0xff0000ff.toInt() })
        assertFalse(both.any { it == 0xffff0000.toInt() })
        assertTrue(render(red, 0.0).all { it == 0 })
        assertTrue(render(sample.copy(text = " ")).all { it == 0 })
        assertTrue(DesktopTypography.render(emptyList(), width, height, 1.0).all { it == 0 })
    }

    @Test
    fun monospaceResolvesToUsableLatinGlyphsEvenWhenTheRuntimeAliasIsMissing() {
        assertEquals(-1, DesktopTypography.monospace.canDisplayUpTo("kmp 0123456789"))
    }

    @Test
    fun importedFontsAreLookedUpOnlyByIdAndSystemFamiliesRemainAvailable() {
        for (name in listOf("default", "serif", "monospace", "sans", "cursive")) {
            val preset = sample.copy(fontFamilyName = "system:$name", text = "Abc 汉字")
            assertTrue(render(preset).any { it != 0 })
        }
        val extra = sample.copy(fontFamilyName = "custom_14", fontPath = "/untrusted/external.ttf")
        val known = sample.copy(fontFamilyName = "system:monospace")
        val resolver = { id: String ->
            assertEquals("custom_14", id)
            DesktopTypography.monospace
        }
        assertEquals(DesktopTypography.measure(known), DesktopTypography.measure(extra, resolver))
        assertContentEquals(render(known), DesktopTypography.render(listOf(extra), width, height, 1.0, resolver))
        assertContentEquals(render(extra), render(extra.copy(fontPath = null)))
    }

    @Test
    fun textItemBudgetDoesNotLimitTheDocumentToSixteenMegapixels() {
        val w = 4097
        val h = 4096
        if (desktopRasterLimits.fits(w, h, 1)) {
            val pixels = DesktopTypography.render(listOf(sample), w, h, 1.0)
            assertEquals(w * h, pixels.size)
            assertTrue(pixels.any { it != 0 })
        } else {
            assertFailsWith<IllegalArgumentException> { DesktopTypography.render(listOf(sample), w, h, 1.0) }
        }
    }

    @Test
    fun rejectsInvalidDimensionsAndExcessiveMeasuredBoxesBeforePublishingAnImage() {
        for (bad in listOf(
            sample.copy(fontSize = Float.NaN), sample.copy(boxWidth = Float.POSITIVE_INFINITY),
            sample.copy(rotationDeg = 900f), sample.copy(text = "x".repeat(MAX_TEXT_ITEM_LENGTH + 1)),
            sample.copy(text = "\n".repeat(500)), sample.copy(text = "甲".repeat(300), isVertical = true),
        )) assertFailsWith<IllegalArgumentException> { DesktopTypography.measure(bad) }
        for (size in listOf(IntSize(0, 100), IntSize(8193, 8192), IntSize(Int.MAX_VALUE, 2))) {
            assertFailsWith<IllegalArgumentException> {
                DesktopTypography.render(emptyList(), size.width, size.height, 1.0)
            }
        }
        assertFailsWith<IllegalArgumentException> { render(sample, Double.NaN) }
        assertFailsWith<IllegalArgumentException> {
            DesktopTypography.render(List(MAX_LAYER_TEXT_ITEMS + 1) { sample }, width, height, 1.0)
        }
    }
}
