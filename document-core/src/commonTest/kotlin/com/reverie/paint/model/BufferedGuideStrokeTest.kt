// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class BufferedGuideStrokeTest {
    private data class Sample(
        val x: Float, val y: Float, val pressure: Float, val time: Long, val tilt: PenTilt = PenTilt.Upright,
    )

    private val output = mutableListOf<Sample>()
    private val grid = DrawingGuideConfig(mode = GuideMode.GRID_2D, assistedDrawing = true)

    private fun begin(config: DrawingGuideConfig = grid) = LinearGuideStroke.Buffered(
        LinearGuideStroke(config, Point2D(100f, 100f), 200, 200, 1f),
    ) { x, y, p, t, tilt -> output.add(Sample(x, y, p, t, tilt)) }

    @Test fun samplesKeepTheirOriginalTiltWhenLockReplaysOnlyForwardMoves() {
        val stroke = begin()
        stroke.sample(101f, 100f, .1f, 1, PenTilt.of(12f, -5f, 120f))
        stroke.sample(100f, 100f, .2f, 2, PenTilt.of(10f, 18f))
        stroke.sample(103f, 101f, .4f, 3, PenTilt.of(9f, 20f))
        assertTrue(output.isEmpty())
        stroke.sample(109f, 100f, .7f, 4, PenTilt.of(-2f, 3f))
        stroke.finish()
        assertEquals(listOf(1L, 3L, 4L), output.map { it.time })
        assertEquals(
            listOf(PenTilt.of(12f, -5f, 120f), PenTilt.of(9f, 20f), PenTilt.of(-2f, 3f)),
            output.map { it.tilt },
        )
    }

    @Test fun earlyReversalAndJitterDoNotRetraceButLockedInputCanReverse() {
        val stroke = begin()
        stroke.sample(101f, 100f, .1f, 1)
        stroke.sample(98f, 101f, .2f, 2)
        stroke.sample(99f, 100f, .3f, 3)
        stroke.sample(97.99f, 100f, .4f, 4)
        assertTrue(output.isEmpty())
        stroke.sample(92f, 101f, .5f, 5)
        stroke.sample(99f, 98f, .6f, 6)
        stroke.finish()
        assertEquals(
            listOf(Sample(98f, 100f, .2f, 2), Sample(92f, 100f, .5f, 5), Sample(99f, 100f, .6f, 6)),
            output,
        )
    }

    @Test fun shortDragUsesFarthestSampleEvenIfReleasedAtTheOrigin() {
        val stroke = begin()
        stroke.sample(100f, 101f, .1f, 1)
        stroke.sample(100f, 105f, .4f, 2)
        stroke.sample(100f, 100f, .9f, 3)
        stroke.finish()
        stroke.finish()
        assertEquals(listOf(1L, 2L), output.map { it.time })
        assertEquals(listOf(.1f, .4f), output.map { it.pressure })
        val tap = begin()
        tap.sample(100f, 101f, .9f, 4)
        tap.finish()
        assertEquals(2, output.size)
    }

    @Test fun fisheyePreservesRadialReversalAndLimitsOnlyThePreLockBuffer() {
        val stroke = begin(
            grid.copy(
                mode = GuideMode.PERSPECTIVE, perspectiveFisheye = true, fisheyeSnapTarget = FISHEYE_SNAP_CENTER_RAY,
            ),
        )
        repeat(300) { i -> stroke.sample(100f, if (i % 2 == 0) 105f else 102f, i / 300f, i.toLong()) }
        stroke.sample(110f, 100f, .7f, 300)
        stroke.finish()
        assertEquals(257, output.size)
        assertEquals(105f, output.first().x, .001f)
        assertEquals(102f, output[1].x, .001f)
        assertEquals(100f, output[1].y, .001f)
        assertEquals(255L, output[255].time)
        assertEquals(300L, output.last().time)
        assertEquals(110f, output.last().x, .001f)
        assertEquals(.7f, output.last().pressure)
    }
}
