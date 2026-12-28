// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientHandleId
import kotlin.test.Test
import kotlin.test.assertEquals

class PaintingGradientHandlesTest {
    private val stops = listOf(
        GradientColorStop(0f, Color.Red.toArgb()),
        GradientColorStop(.2f, Color.Green.toArgb()),
        GradientColorStop(.7f, Color.Blue.toArgb()),
        GradientColorStop(1f, Color.Yellow.toArgb()),
    )

    private fun render(
        handle: Int = GradientHandleId.NONE,
        reverse: Boolean = false,
        zoom: Float = 1f,
        end: Offset = Offset(440f, 40f),
    ): PixelMap {
        val bitmap = ImageBitmap(480, 80)
        CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, Canvas(bitmap), Size(480f, 80f)) {
            scale(zoom, pivot = Offset.Zero) {
                drawPaintingGradientHandles(
                    Offset(40f, 40f) / zoom, end / zoom, gradientDisplayStops(stops, reverse), handle, zoom, Color.Magenta,
                )
            }
        }
        return bitmap.toPixelMap()
    }

    @Test fun reversedStopsMirrorTheirPositionAndSelectionFollowsTheDisplayedIndex() {
        val forward = render(GradientHandleId.STOP_BASE + 1)
        assertEquals(Color.Red, forward[40, 40])
        assertEquals(Color.Green, forward[120, 40])
        assertEquals(Color.Magenta, forward[120, 47])
        assertEquals(Color.Blue, forward[320, 40])
        assertEquals(Color.White, forward[320, 47])
        assertEquals(Color.Yellow, forward[440, 40])

        val reversed = render(GradientHandleId.STOP_BASE + 1, reverse = true)
        assertEquals(Color.Yellow, reversed[40, 40])
        assertEquals(Color.Blue, reversed[160, 40])
        assertEquals(Color.Magenta, reversed[160, 47])
        assertEquals(Color.Green, reversed[360, 40])
        assertEquals(Color.White, reversed[360, 47])
        assertEquals(Color.Red, reversed[440, 40])
    }

    @Test fun endpointsAndCenterKeepTheirSizeAndSelectedRingsAtDifferentZooms() {
        for (zoom in listOf(.5f, 2f)) {
            val start = render(GradientHandleId.START, zoom = zoom)
            assertEquals(Color.Magenta, start[40, 52])
            assertEquals(Color.White, start[440, 52])
            assertEquals(Color.Transparent, start[40, 59])
            assertEquals(Color.Magenta, start[240, 40])
            assertEquals(Color.White, start[240, 47])
            assertEquals(Color.White, start[80, 40])
            assertEquals(Color.Transparent, start[80, 44])

            val center = render(GradientHandleId.MID_BODY, zoom = zoom)
            assertEquals(Color.White, center[240, 40])
            assertEquals(Color.Magenta, center[240, 47])
            val end = render(GradientHandleId.END, zoom = zoom)
            assertEquals(Color.White, end[40, 52])
            assertEquals(Color.Magenta, end[440, 52])
        }
    }

    @Test fun coincidentHandlesStayHiddenUntilTheGestureHasAnAxis() {
        val pixels = render(end = Offset(40f, 40f))
        assertEquals(Color.Transparent, pixels[40, 40])
    }
}
