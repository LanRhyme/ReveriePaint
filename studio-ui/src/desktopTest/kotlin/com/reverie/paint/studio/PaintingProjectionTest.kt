// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GuideMode
import kotlin.test.*

class PaintingProjectionTest {
    private val space = DrawingGuideConfig(
        mode = GuideMode.PERSPECTIVE, perspective3d = true,
        perspectiveShowCube = false, perspectiveShowGround = false,
    )

    private fun render(config: DrawingGuideConfig, open: Boolean = false): PixelMap {
        val bitmap = ImageBitmap(240, 240)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(240f, 240f)) {
            drawRect(Color.Black)
            translate(120f, 120f) {
                drawPaintingProjection(config, 200f, 200f, 1f, Color.White, Color.Red, open, 400, 400)
            }
        }
        return bitmap.toPixelMap()
    }

    @Test fun spaceControlsToggleCubeGroundAndOrbitSeparatelyAndClipToTheDocument() {
        assertEquals(Color.Black, render(space)[120, 120])
        assertEquals(Color.White, render(space, open = true)[120, 120])
        for (guide in listOf(space.copy(perspectiveShowCube = true), space.copy(perspectiveShowGround = true))) {
            val pixels = render(guide)
            var painted = 0
            for (y in 0 until 240) for (x in 0 until 240) {
                if (pixels[x, y] == Color.Black) continue
                assertTrue(x in 20..219 && y in 20..219)
                painted++
            }
            assertTrue(painted > 100)
        }
    }

    @Test fun fisheyeHandlesTrackCenterAndRimInBitmapCoordinates() {
        val fish = space.copy(
            perspective3d = false, perspectiveFisheye = true,
            fisheyeCenterX = .25f, fisheyeCenterY = .75f, fisheyeRadius = .4f,
        )
        val pixels = render(fish)
        assertEquals(Color.Red, pixels[70, 170])
        assertEquals(Color.Red, pixels[150, 170])
        assertEquals(Color.Black, pixels[70, 224])
        assertEquals(Color.Black, pixels[12, 170])
        assertNotEquals(Color.Black, pixels[70, 90])
    }
}
