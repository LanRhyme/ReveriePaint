// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.LayerPose
import kotlin.test.*

class DesktopAnimationExportBridgeTest {
    @AfterTest fun close() = Core.closeDocument()

    @Test fun excludingPaperStillProjectsAMovingPinnedTrackBeforeItsFirstRasterKey() {
        val ink = LayerInfo(0, "Ink", true, 255)
        val paper = ink.copy(name = "Paper", locked = true, alphaLocked = true, isBackground = true)
        val red = 0xffff0000.toInt()
        val start = LayerPose(0, px = .5f, py = .5f)
        val timeline = RasterTimeline(
            24, 0, 2, 0, listOf(RasterTrack(1, listOf(RasterKeyframe(2)))), customRange = true,
            backgroundLayer = 1, motion = mapOf(1 to listOf(start, start.copy(frame = 2, tx = 2f))),
            // The export caller applies the camera once, after native projection.
            camera = listOf(CameraKey(2, tx = 1f)),
        )
        assertTrue(Core.replaceTimeline(
            4, 1, listOf(paper, ink), arrayOf(IntArray(4) { -1 }, IntArray(4)), 1,
            arrayOfNulls(2), emptyList(), emptyArray(), timeline, read = { intArrayOf(red, 0, 0, 0) },
        ))
        val before = Core.info()
        val pixels = IntArray(4)
        val small = IntArray(2)
        for (time in listOf(0, 1, 2, 1, 0)) {
            assertTrue(Core.renderTimelineAt(time, pixels, 4, 1, hideBackground = true))
            assertContentEquals(IntArray(4).also { it[time] = red }, pixels)
            assertTrue(Core.renderTimelineAt(time, small, 2, 1, hideBackground = true))
            assertContentEquals(IntArray(2).also { it[time / 2] = 0x80ff0000.toInt() }, small)
            assertTrue(Core.renderTimelineAt(time, pixels, 4, 1, hideBackground = false))
            assertContentEquals(IntArray(4) { -1 }.also { it[time] = red }, pixels)
            assertTrue(Core.renderTimelineAt(time, pixels, 4, 1))
            assertContentEquals(IntArray(4) { -1 }.also { it[time] = red }, pixels)
        }
        assertFalse(Core.renderTimelineAt(-1, pixels, 4, 1, hideBackground = true))
        assertFalse(Core.renderTimelineAt(0, small, 4, 1, hideBackground = true))
        assertEquals(before, Core.info())
        assertEquals(timeline, Core.timeline())
    }

    @Test fun lossyQualityIsExplicitAndRejectsInvalidValuesWithoutFallingBackToLossless() {
        val pixels = IntArray(16) { 0xff0055ff.toInt() }
        val original = pixels.copyOf()
        for (quality in listOf(Int.MIN_VALUE, -1, 101, Int.MAX_VALUE)) {
            assertNull(Core.encodeWebpFrame(pixels, 4, 4, quality))
        }
        assertNull(Core.encodeWebpFrame(pixels, 3, 4, 75))
        assertNull(Core.encodeWebpFrame(pixels, Int.MAX_VALUE, Int.MAX_VALUE, 75))
        for (quality in listOf(0, 75, 100)) {
            val encoded = assertNotNull(Core.encodeWebpFrame(pixels, 4, 4, quality))
            assertEquals("VP8 ", encoded.decodeToString(12, 16))
        }
        val lossless = assertNotNull(Core.encodeWebpFrame(pixels, 4, 4))
        assertEquals("VP8L", lossless.decodeToString(12, 16))
        assertContentEquals(original, pixels)
    }
}
