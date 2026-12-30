// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnimationCameraSamplingTest {
    private val keys = listOf(
        CameraKey(3), CameraKey(7, 20f, -10f, 2f, 720f), CameraKey(9, 16f, 8f, 0.5f, -180f),
    )

    @Test fun emptyAndIdentityKeysSkipRenderingAndEndpointsAreClamped() {
        val timeline = RasterTimeline(12, 0, 9, 0, listOf(RasterTrack(0, listOf(RasterKeyframe(0)))))
        assertNull(timeline.cameraAt(0))
        assertNull(timeline.copy(camera = keys).cameraAt(2))
        assertNull(timeline.copy(camera = keys).cameraAt(3))
        assertEquals(CameraKey(6), AnimationCameraModel.interpolate(emptyList(), 6))
        assertEquals(CameraKey(1), AnimationCameraModel.interpolate(keys, 1))
        assertEquals(keys.last().copy(time = 100), timeline.copy(camera = keys).cameraAt(100))
        val single = listOf(keys.last())
        assertEquals(single[0].copy(time = 0), AnimationCameraModel.interpolate(single, 0))
        assertEquals(single[0].copy(time = 10), AnimationCameraModel.interpolate(single, 10))
    }

    @Test fun drawingAndExportAgreeOnEveryComponentAndPreserveCompleteTurns() {
        for (time in 0..11) {
            val drawn = AnimationCameraModel.sample(keys, time) { tx, ty, scale, rotation ->
                CameraKey(time, tx, ty, scale, rotation)
            }
            assertEquals(AnimationCameraModel.interpolate(keys, time), drawn)
        }
        assertEquals(CameraKey(5, 10f, -5f, 1.5f, 360f), AnimationCameraModel.interpolate(keys, 5))
        assertEquals(keys[1], AnimationCameraModel.interpolate(keys, 7))
        assertEquals(CameraKey(8, 18f, -1f, 1.25f, 270f), AnimationCameraModel.interpolate(keys, 8))
    }

    @Test fun repeatedHeldExposuresUseSourceTimeAndKeepOneRasterProjection() {
        val timeline = RasterTimeline(
            24, 4, 7, 0, listOf(RasterTrack(0, listOf(RasterKeyframe(2)))),
            customRange = true, cycles = listOf(AnimationCycle(4, 5, 2)), camera = keys,
        )
        assertEquals(listOf(4), timeline.changeTimes())
        assertEquals(listOf(5f, 10f, 5f, 10f, 15f, 20f), timeline.playbackTimes().map { timeline.cameraAt(it)?.tx })
        assertEquals(0, timeline.current)
    }

    @Test fun validityRequiresBoundedOrderedKeysWithoutNormalizingOnBehalfOfTheEditor() {
        assertTrue(AnimationCameraModel.valid(emptyList()))
        val maximum = List(AnimationCameraModel.MAX_KEYS) { CameraKey(it) }
        assertTrue(AnimationCameraModel.valid(maximum))
        assertFalse(AnimationCameraModel.valid(maximum + CameraKey(maximum.size)))
        assertFalse(AnimationCameraModel.valid(keys.reversed()))
        assertFalse(AnimationCameraModel.valid(keys + keys.last()))
        assertTrue(AnimationCameraModel.valid(listOf(CameraKey(1_000_000, 1e6f, -1e6f, 20f, 1e6f))))
        for (key in listOf(
            CameraKey(-1), CameraKey(1_000_001), CameraKey(1, scale = 0.05f), CameraKey(1, scale = 20.1f),
            CameraKey(1, tx = Float.NEGATIVE_INFINITY), CameraKey(1, ty = Float.NaN),
            CameraKey(1, scale = Float.NaN), CameraKey(1, rotDeg = Float.POSITIVE_INFINITY),
            CameraKey(1, tx = 1_000_001f), CameraKey(1, ty = -1_000_001f), CameraKey(1, rotDeg = 1_000_001f),
        )) assertFalse(AnimationCameraModel.valid(listOf(key)), key.toString())
    }

    @Test fun legacyDecodeMayRepairListsButNewKeysRemainRoundTrippable() {
        val text = "bad;7,0,0,1,0;3,0,0,1,0;7,20,-10,2,720;7,0,0,NaN,0"
        assertEquals(keys.take(2), AnimationCameraModel.decode(text))
        assertEquals(keys, AnimationCameraModel.decode(AnimationCameraModel.encode(keys)))
        assertEquals(keys, AnimationCameraModel.normalize(listOf(CameraKey(7)) + keys.reversed()))
    }
}
