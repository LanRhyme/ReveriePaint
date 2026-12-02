/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimationCameraModelTest {

    @Test
    fun `编解码往返保持关键帧`() {
        val keys = listOf(CameraKey(0, 0f, 0f, 1f, 0f), CameraKey(12, 40f, -20f, 1.5f, 15f))
        assertEquals(keys, AnimationCameraModel.decode(AnimationCameraModel.encode(keys)))
    }

    @Test
    fun `解码跳过损坏与非法缩放`() {
        val keys = AnimationCameraModel.decode("0,0,0,1,0;bad;5,1,2,0.01,0;8,1,2,3,4;3,1,2,2,3")
        assertEquals(
            listOf(CameraKey(0), CameraKey(3, 1f, 2f, 2f, 3f), CameraKey(8, 1f, 2f, 3f, 4f)),
            keys,
        )
        assertTrue(AnimationCameraModel.decode(null).isEmpty())
    }

    @Test
    fun `同时间去重保留后者`() {
        val keys = AnimationCameraModel.normalize(
            listOf(CameraKey(4, 1f), CameraKey(0), CameraKey(4, 9f)),
        )
        assertEquals(listOf(CameraKey(0), CameraKey(4, 9f)), keys)
    }

    @Test
    fun `插值在关键帧间线性过渡`() {
        val keys = listOf(CameraKey(0, 0f, 0f, 1f, 0f), CameraKey(10, 100f, 0f, 2f, 90f))
        val mid = AnimationCameraModel.interpolate(keys, 5)
        assertEquals(50f, mid.tx, 1e-4f)
        assertEquals(1.5f, mid.scale, 1e-4f)
        assertEquals(45f, mid.rotDeg, 1e-4f)
    }

    @Test
    fun `区间外夹到端点且空列表返回单位变换`() {
        val keys = listOf(CameraKey(2, 10f), CameraKey(8, 20f))
        assertEquals(10f, AnimationCameraModel.interpolate(keys, 0).tx, 1e-4f)
        assertEquals(20f, AnimationCameraModel.interpolate(keys, 99).tx, 1e-4f)
        assertTrue(AnimationCameraModel.isIdentity(AnimationCameraModel.interpolate(emptyList(), 3)))
    }
}