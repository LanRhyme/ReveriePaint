// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import kotlin.test.*

class StudioMeasureTest {
    @Test fun labelUsesDocumentPixelsAndSignedDegrees() {
        assertEquals("5 px  53.1°", measureLabel(Offset.Zero, Offset(3f, 4f)))
        assertEquals("100 px  -90.0°", measureLabel(Offset.Zero, Offset(0f, -100f)))
        assertEquals("71 px  135.0°", measureLabel(Offset.Zero, Offset(-50f, 50f)))
        assertEquals("0 px  0.0°", measureLabel(Offset.Zero, Offset.Zero))
    }

    @Test fun nearestEndWithinTwentyEightDpCanBeAdjustedAndCancelled() {
        val measure = StudioMeasure()
        measure.begin(100f, 50f, 2f, 4f)
        measure.move(120f, 50f)
        measure.finish(false)
        assertEquals(0, measureHandle(measure.start, measure.end, Offset(110f, 50f), 2f, 4f))
        assertEquals(1, measureHandle(measure.start, measure.end, Offset(111f, 50f), 2f, 4f))
        assertEquals(-1, measureHandle(measure.start, measure.end, Offset(135f, 50f), 2f, 4f))
        measure.begin(86f, 50f, 2f, 4f)
        measure.move(20f, 140f)
        assertEquals(Offset(20f, 140f), measure.start)
        assertEquals(Offset(120f, 50f), measure.end)
        measure.finish(true)
        assertEquals(Offset(100f, 50f), measure.start)
        measure.begin(134f, 50f, 2f, 4f)
        measure.move(100f, 150f)
        measure.finish(false)
        assertEquals(Offset(100f, 50f), measure.start)
        assertEquals(Offset(100f, 150f), measure.end)
        measure.begin(220f, 100f, 2f, 4f)
        assertEquals(measure.start, measure.end)
        measure.finish(true)
        assertEquals(Offset(100f, 150f), measure.end)
        measure.clear()
        assertFalse(measure.start.isSpecified)
        measure.begin(0f, 1f, 1f, 1f)
        measure.finish(true)
        assertFalse(measure.end.isSpecified)
    }

    @Test fun mirroredRotatedScreenCoordinatesRoundTrip() {
        val view = StudioViewport()
        view.resize(800, 540, 300, 400)
        view.zoom(true)
        view.pan(20f, -15f)
        view.rotate(clockwise = true)
        view.mirror()
        val point = Offset(57.5f, 129f)
        val screen = view.docToScreen(point)
        val out = FloatArray(2)
        view.screenToDoc(screen.x, screen.y, out)
        assertEquals(point.x, out[0], .001f)
        assertEquals(point.y, out[1], .001f)
    }
}
