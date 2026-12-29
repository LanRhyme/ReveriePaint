// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Color
import com.reverie.paint.model.GradientColorStop
import kotlin.math.nextDown
import kotlin.test.*

class StudioGradientTest {
    private fun stops(vararg positions: Float) = positions.mapIndexed { i, value ->
        GradientColorStop(value, 0x773A80E0 + i)
    }

    @Test fun distributeAndMirrorOperateOnRealStopsPreservingColorsAndAlpha() {
        val original = stops(.125f, .25f, .625f)
        val track = GradientTrack(original)
        assertEquals(stops(0f, .5f, 1f), track.distributed())
        val mirrored = track.mirrored()
        assertEquals(listOf(.375f, .75f, .875f), mirrored.map { it.position })
        assertEquals(original.reversed().map { it.colorArgb }, mirrored.map { it.colorArgb })
        assertEquals(original, GradientTrack(mirrored).mirrored())
        assertEquals(stops(.125f, .25f, .625f), original)
    }

    @Test fun mirroringCloselySpacedImportsKeepsBothEndsInRange() {
        var position = 0f
        val original = List(StudioGradient.MAX_STOPS) { i ->
            GradientColorStop(position, i).also { position += StudioGradient.MIN_GAP }
        }
        val reversed = GradientTrack(original).mirrored()
        assertTrue(StudioGradient.validStops(reversed))
        assertEquals(1f, reversed.last().position)
        val restored = GradientTrack(reversed).mirrored()
        assertTrue(StudioGradient.validStops(restored))
        assertEquals(0f, restored.first().position)
        assertEquals(original.map { it.colorArgb }, restored.map { it.colorArgb })
    }

    @Test fun dynamicColorAndTransparentEndpointsFollowTheStudioWithoutBakingInOpacityOrDirection() {
        val state = StudioState().apply {
            color = Color(0xFF149AF0)
            previousColor = Color.Yellow
            secondaryColor = Color(0xFFB84BDA)
            opacity = .4f
        }
        val gradient = StudioGradient(kind = 4, repeat = 2, reverse = true)
        val start = GradientColorStop(0f, 0xFF149AF0.toInt())
        val end = GradientColorStop(1f, 0xFFB84BDA.toInt())
        assertEquals(listOf(start, end), gradient.effectiveStops(state))
        state.fadeToTransparent = true
        state.selectColor(Color(0xFFBE6F11))
        assertEquals(
            listOf(GradientColorStop(0f, 0xFFBE6F11.toInt()), GradientColorStop(1f, 0x00BE6F11)),
            gradient.effectiveStops(state),
        )
        val custom = gradient.copy(stops = stops(.13f, .26f, .99f))
        assertEquals(custom.stops, custom.effectiveStops(state))
    }

    @Test fun choosingInkDoesNotChangeTheDynamicBackgroundAndCustomStopsStayFixedOnSwap() {
        val state = StudioState()
        val gradient = StudioGradient()
        state.selectColor(Color.Green)
        state.swapColors()
        state.selectColor(Color.Red)
        state.selectColor(Color.Blue)
        val start = GradientColorStop(0f, 0xFF0000FF.toInt())
        val end = GradientColorStop(1f, 0xFF00FF00.toInt())
        assertEquals(Color.Red, state.previousColor)
        assertEquals(listOf(start, end), gradient.effectiveStops(state))
        val frozen = gradient.copy(stops = gradient.effectiveStops(state))
        state.swapColors()
        assertEquals(listOf(end.copy(position = 0f), start.copy(position = 1f)), gradient.effectiveStops(state))
        state.resetColors()
        assertEquals(0xFF000000.toInt(), gradient.effectiveStops(state).first().colorArgb)
        assertEquals(0xFFFFFFFF.toInt(), gradient.effectiveStops(state).last().colorArgb)
        assertEquals(listOf(start, end), frozen.effectiveStops(state))
    }

    @Test fun identicalPairRefreshesTheComparisonBaselineWithoutRestoringStaleInk() {
        val state = StudioState()
        state.secondaryColor = Color.Black
        state.previousColor = Color.Red
        state.swapColors()
        assertEquals(Color.Black, state.color)
        assertEquals(Color.Black, state.secondaryColor)
        assertEquals(Color.Black, state.previousColor)
    }

    @Test fun customValidationMatchesTheFileBoundaryAndAllowsInsetEndpoints() {
        val gap = .0002f
        assertTrue(StudioGradient.validStops(stops(0f, gap, .5f, .5f + gap, 1f)))
        assertTrue(StudioGradient.validStops(stops(.3f, .8f)))
        for (invalid in listOf(
            stops(), stops(.4f), stops(.1f, .1f), stops(.4f, .2f),
            stops(0f, gap.nextDown()), stops(.5f, (.5f + gap).nextDown()),
            stops(-.1f, 1f), stops(0f, 1.1f), stops(Float.NaN, .8f), stops(.2f, Float.POSITIVE_INFINITY),
        )) assertFalse(StudioGradient.validStops(invalid), invalid.toString())
        val full = stops(*FloatArray(64) { it / 63f })
        assertTrue(StudioGradient.validStops(full))
        assertNull(GradientTrack(full).insertion(20))
        assertFalse(StudioGradient.validStops(stops(*FloatArray(65) { it / 64f })))
    }

    @Test fun displayExtensionsNeverEnterAnExportOrConsumeTheStopBudget() {
        for (points in listOf(stops(0f, 1f), stops(0f, .8f), stops(.1f, 1f), stops(.1f, .9f))) {
            val track = GradientTrack(points)
            assertEquals(0f, track.handles.first().position)
            assertEquals(1f, track.handles.last().position)
            assertEquals(64, track.capacity - track.handles.size + points.size)
            assertEquals(points, track.edits(track.handles))
            assertEquals(0, track.index(track.handle(0)))
            assertEquals(1, track.index(track.handle(1)))
            val invalid = track.handles.toMutableList().apply { removeAt(track.handle(0)) }
            assertNull(track.edits(invalid))
            val updated = track.handles.toMutableList()
            updated.add(track.handle(1), updated.first().copy(position = .4f))
            assertEquals(listOf(.4f), track.edits(updated)!!.drop(1).dropLast(1).map { it.position })
        }
    }

    @Test fun positionEditsRespectTightlyPackedNeighborsAndCanMoveEitherEndpoint() {
        val start = .1f
        val points = stops(start, start + .0002f, start + .0002f + .0002f, .7895f, .95f)
        val track = GradientTrack(points)
        assertEquals(0f, track.move(0, -2f).first().position)
        assertEquals(1f, track.move(4, 3f).last().position)
        assertSame(points, track.move(-1, 0f))
        assertSame(points, track.move(2, Float.NaN))
        for (i in points.indices) {
            for (x in listOf(0f, .2f, .74f, 1f)) {
                val changed = track.move(i, x)
                assertTrue(StudioGradient.validStops(changed), changed.toString())
                assertEquals(points.map { it.colorArgb }, changed.map { it.colorArgb })
            }
        }
    }

    @Test fun explicitAddUsesTheSelectedSegmentOrFindsSpaceEvenInAnInsetCluster() {
        val track = GradientTrack(stops(0f, .5f, .75f, 1f))
        assertEquals(2 to .625f, track.insertion(1))
        assertEquals(1 to .25f, track.insertion(3))
        val inset = GradientTrack(stops(.75f, .7502f))
        assertEquals(0 to .375f, inset.insertion(0))
    }
}
