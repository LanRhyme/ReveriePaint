/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 动画导出增强纯逻辑单测: 帧范围解析 / MP4 时长倍增 / GIF 循环次数 / 背景方案 / 底色合成。
 */
class AnimationExportModelTest {

    @Test
    fun `playback range expands every integer frame with hold semantics`() {
        val range = AnimationExportModel.resolveFrameRange(
            mode = "playback",
            totalFrames = 30,
            playbackStart = 4,
            playbackEnd = 9,
            customStart = 0,
            customEnd = 0,
        )
        assertEquals(4..9, range)
        // hold 语义: 范围内每个整数帧都出一帧, 与全片导出遍历方式一致
        assertEquals(listOf(4, 5, 6, 7, 8, 9), range.toList())
    }

    @Test
    fun `all mode covers whole animation and tolerates zero length`() {
        val range = AnimationExportModel.resolveFrameRange("all", 20, 3, 8, 0, 0)
        assertEquals(0..19, range)
        val zero = AnimationExportModel.resolveFrameRange("all", 0, 0, 0, 0, 0)
        assertEquals(0..0, zero)
    }

    @Test
    fun `custom mode allows frames beyond drawn length`() {
        val range = AnimationExportModel.resolveFrameRange("custom", 10, 0, 9, 2, 49)
        assertEquals(2..49, range)
    }

    @Test
    fun `inverted and negative ranges clamp safely`() {
        val invertedCustom = AnimationExportModel.resolveFrameRange("custom", 10, 0, 9, 10, 2)
        assertEquals(10..10, invertedCustom)
        val negativeCustom = AnimationExportModel.resolveFrameRange("custom", 10, 0, 9, -3, -1)
        assertEquals(0..0, negativeCustom)
        val invertedPlayback = AnimationExportModel.resolveFrameRange("playback", 10, 5, 3, 0, 0)
        assertEquals(5..5, invertedPlayback)
        val negativePlayback = AnimationExportModel.resolveFrameRange("playback", 10, -2, -5, 0, 0)
        assertEquals(0..0, negativePlayback)
    }

    @Test
    fun `short animation frame sequences are looped to meet minimum duration for MP4`() {
        // 4 帧 @12fps = 0.33s → 整段重复 3 次至 12 帧 (1.0s)
        val shortAnim = listOf(0, 1, 2, 3)
        val expanded = AnimationExportModel.expandFramesForMp4MinDuration(shortAnim, 12)
        assertEquals(listOf(0, 1, 2, 3, 0, 1, 2, 3, 0, 1, 2, 3), expanded)

        // 24 帧 @12fps = 2.0s → 不倍增
        val longAnim = (0 until 24).toList()
        assertEquals(longAnim, AnimationExportModel.expandFramesForMp4MinDuration(longAnim, 12))

        // 边界: 0 帧率 / 空列表原样返回
        assertEquals(shortAnim, AnimationExportModel.expandFramesForMp4MinDuration(shortAnim, 0))
        assertEquals(emptyList<Int>(), AnimationExportModel.expandFramesForMp4MinDuration(emptyList(), 12))

        // 单帧 @24fps → 重复 24 次
        assertEquals(24, AnimationExportModel.expandFramesForMp4MinDuration(listOf(7), 24).size)
    }

    @Test
    fun `gif repeat null follows playback loop switch`() {
        assertEquals(0, AnimationExportModel.normalizeGifRepeatCount(null, loopPlayback = true))
        assertEquals(-1, AnimationExportModel.normalizeGifRepeatCount(null, loopPlayback = false))
    }

    @Test
    fun `gif repeat explicit values are normalized`() {
        assertEquals(0, AnimationExportModel.normalizeGifRepeatCount(0, loopPlayback = false))
        assertEquals(1, AnimationExportModel.normalizeGifRepeatCount(1, loopPlayback = true))
        assertEquals(5, AnimationExportModel.normalizeGifRepeatCount(5, loopPlayback = false))
        assertEquals(-1, AnimationExportModel.normalizeGifRepeatCount(-3, loopPlayback = true))
        // GIF Netscape 扩展 16 位无符号上限
        assertEquals(65535, AnimationExportModel.normalizeGifRepeatCount(70000, loopPlayback = false))
    }

    @Test
    fun `mp4 ignores transparent request`() {
        val plan = AnimationExportModel.resolveBackgroundPlan("mp4", transparentBg = true, backgroundColor = null)
        assertFalse(plan.hideBackgroundLayer)
        assertFalse(plan.gifTransparent)
        assertNull(plan.fillColor)
    }

    @Test
    fun `transparent mode hides background layer and enables gif transparency only`() {
        val gif = AnimationExportModel.resolveBackgroundPlan("gif", transparentBg = true, backgroundColor = null)
        assertTrue(gif.hideBackgroundLayer)
        assertTrue(gif.gifTransparent)
        assertNull(gif.fillColor)

        val zip = AnimationExportModel.resolveBackgroundPlan("zip", transparentBg = true, backgroundColor = null)
        assertTrue(zip.hideBackgroundLayer)
        assertFalse(zip.gifTransparent)
    }

    @Test
    fun `background color forces opaque fill and wins over transparent mode`() {
        val semiTransparentRed = 0x80FF0000.toInt()
        val gif = AnimationExportModel.resolveBackgroundPlan(
            format = "gif",
            transparentBg = true,
            backgroundColor = semiTransparentRed,
        )
        assertEquals(0xFFFF0000.toInt(), gif.fillColor)
        assertTrue(gif.hideBackgroundLayer)
        assertFalse(gif.gifTransparent)

        val mp4 = AnimationExportModel.resolveBackgroundPlan(
            format = "mp4",
            transparentBg = false,
            backgroundColor = semiTransparentRed,
        )
        assertEquals(0xFFFF0000.toInt(), mp4.fillColor)
        assertTrue(mp4.hideBackgroundLayer)
    }

    @Test
    fun `default background keeps existing behavior`() {
        val plan = AnimationExportModel.resolveBackgroundPlan("gif", transparentBg = false, backgroundColor = null)
        assertFalse(plan.hideBackgroundLayer)
        assertFalse(plan.gifTransparent)
        assertNull(plan.fillColor)
    }

    @Test
    fun `composite keeps opaque source pixel unchanged`() {
        val src = 0xFF123456.toInt()
        assertEquals(src, AnimationExportModel.compositeOverBackground(src, 0xFFFFFFFF.toInt()))
    }

    @Test
    fun `composite fully transparent pixel yields background`() {
        assertEquals(
            0xFF102030.toInt(),
            AnimationExportModel.compositeOverBackground(0x00ABCDEF, 0xFF102030.toInt()),
        )
        // 底色自身带 Alpha 时也强制不透明输出
        assertEquals(
            0xFF102030.toInt(),
            AnimationExportModel.compositeOverBackground(0x00000000, 0x80102030.toInt()),
        )
    }

    @Test
    fun `composite half alpha blends midpoint`() {
        // 50% 白叠纯黑 → 中灰 (128*255 + 127*0 + 127) / 255 = 128
        assertEquals(
            0xFF808080.toInt(),
            AnimationExportModel.compositeOverBackground(0x80FFFFFF.toInt(), 0xFF000000.toInt()),
        )
        // 50% 黑叠纯白 → 中灰 (0*128 + 255*127 + 127) / 255 = 127
        assertEquals(
            0xFF7F7F7F.toInt(),
            AnimationExportModel.compositeOverBackground(0x80000000.toInt(), 0xFFFFFFFF.toInt()),
        )
    }

    @Test
    fun `composite result is always opaque`() {
        val bg = 0xFF336699.toInt()
        for (alpha in 0..255) {
            val src = (alpha shl 24) or 0x112233
            val out = AnimationExportModel.compositeOverBackground(src, bg)
            assertEquals(255, out ushr 24)
        }
    }
}