// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import com.reverie.paint.model.CanvasFit
import kotlin.test.*

class DisplayTileTest {
    // The canvas occupies (48,69)–(534,539) in an 800×540 studio window at density 1.
    private val width = 1440
    private val height = 960
    private val fit = CanvasFit.scale(486, 470, width, height, false)!!
    private val bounds = Rect(0f, 0f, width.toFloat(), height.toFloat())

    private fun tile(x: Int, y: Int, w: Int, h: Int, color: Color, stripes: Boolean): DisplayTile {
        val left = maxOf(0, x - 1)
        val top = maxOf(0, y - 1)
        val right = minOf(width, x + w)
        val bottom = minOf(height, y + h)
        val image = ImageBitmap(minOf(width, right + 1) - left, minOf(height, bottom + 1) - top)
        val page = Canvas(image)
        val ink = Paint().apply { this.color = color }
        page.translate(-left.toFloat(), -top.toFloat())
        page.drawRect(bounds, ink)
        if (stripes) {
            ink.color = Color.Red
            page.drawRect(511f, 0f, 512f, height.toFloat(), ink)
            ink.color = Color.Blue
            page.drawRect(0f, 512f, width.toFloat(), 513f, ink)
        }
        return DisplayTile(
            image, IntOffset(left, top), Rect(x.toFloat(), y.toFloat(), right.toFloat(), bottom.toFloat()),
        )
    }

    private fun tiles(color: Color, stripes: Boolean = false): List<DisplayTile> = buildList {
        for (y in 0 until height step 512) for (x in 0 until width step 512) {
            add(tile(x, y, 512, 512, color, stripes))
        }
    }

    private fun render(
        frame: List<DisplayTile>,
        scale: Float = fit,
        angle: Float = 0f,
        pan: Offset = Offset.Zero,
        checker: Boolean = false,
        quality: FilterQuality = FilterQuality.Low,
    ): IntArray {
        val bitmap = ImageBitmap(486, 470)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(486f, 470f)) {
            drawRect(Color(0xff242428))
            if (checker) {
                for (x in 0 until 486 step 10) for (y in 0 until 470 step 10) {
                    val color = if ((x + y) % 20 == 0) Color.White else Color(0xffd7d9dc)
                    drawRect(color, Offset(x.toFloat(), y.toFloat()), Size(10f, 10f))
                }
            }
            withTransform({
                translate(center.x + pan.x, center.y + pan.y)
                rotate(angle, Offset.Zero)
                scale(scale, kotlin.math.abs(scale), Offset.Zero)
                translate(-720f, -480f)
            }) {
                drawDisplayTiles(frame, quality)
            }
        }
        return IntArray(486 * 470).also { bitmap.readPixels(it) }
    }

    @Test fun whitePageMatchesAnUntiledImageAcrossTheEntireViewAtSmallWindowFit() {
        val one = listOf(tile(0, 0, width, height, Color.White, false))
        val frame = tiles(Color.White)
        val actual = render(frame)
        // Document y=512 maps to window y=313.504. The old tile edge leaked #d4d4d5 on this row.
        for (x in 78..503) assertEquals(Color.White.toArgb(), actual[(313 - 69) * 486 + x - 48], "window x=$x")
        assertContentEquals(render(one), actual)
        assertContentEquals(render(one, -fit, 90f), render(frame, -fit, 90f))
        frame.forEach { it.releaseSamplingPaint() }
    }

    @Test fun transparentAndTranslucentSeamsCompositeOnceAfterRotationAndMirroring() {
        for (color in listOf(Color.Transparent, Color(0x8070d366))) {
            val one = listOf(tile(0, 0, width, height, color, false))
            val frame = tiles(color)
            val pan = Offset(.37f, .52f)
            for (angle in listOf(0f, 15f, 45f, 90f)) {
                val expected = render(one, -fit, angle, pan, checker = true)
                val actual = render(frame, -fit, angle, pan, checker = true)
                // All four angles cover this square, including the two internal tile intersections.
                for (y in 140..330) for (x in 148..338) {
                    val i = y * 486 + x
                    if (expected[i] != actual[i]) fail("Seam at $x,$y for $angle degrees and $color")
                }
            }
            frame.forEach { it.releaseSamplingPaint() }
        }
    }

    @Test fun onePixelLinesAtTileBordersKeepTheirSamplesAndPaintIsReusedUntilRetirement() {
        val one = listOf(tile(0, 0, width, height, Color.White, true))
        val frame = tiles(Color.White, stripes = true)
        assertContentEquals(render(one), render(frame))
        val first = assertNotNull(frame.first().linearPaint).skiaPaint
        assertContentEquals(render(one, .15f), render(frame, .15f))
        val pan = Offset(520f, -80f)
        assertContentEquals(
            render(one, 2.5f, pan = pan, quality = FilterQuality.None),
            render(frame, 2.5f, pan = pan, quality = FilterQuality.None),
        )
        assertSame(first, frame.first().linearPaint?.skiaPaint)
        frame.forEach { it.releaseSamplingPaint() }
        assertTrue(first.isClosed)
        assertNull(frame.first().linearPaint)
        assertContentEquals(render(one), render(frame))
        frame.forEach { it.releaseSamplingPaint() }
    }
}
