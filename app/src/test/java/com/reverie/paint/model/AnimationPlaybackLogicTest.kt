/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimationPlaybackLogicTest {

    @Test
    fun `自动播放范围在无关键帧时回退到fallbackLength`() {
        assertEquals(0..0, AnimationPlaybackModel.computeAutoPlaybackRange(emptyMap(), emptyMap(), 0))
        assertEquals(0..0, AnimationPlaybackModel.computeAutoPlaybackRange(emptyMap(), emptyMap(), 1))
        assertEquals(0..9, AnimationPlaybackModel.computeAutoPlaybackRange(emptyMap(), emptyMap(), 10))
        assertEquals(
            0..4,
            AnimationPlaybackModel.computeAutoPlaybackRange(mapOf(0 to emptyList(), 1 to emptyList()), emptyMap(), 5),
        )
    }

    @Test
    fun `自动播放范围跨多轨聚合最小起点与最大末帧保持终点`() {
        val range = AnimationPlaybackModel.computeAutoPlaybackRange(
            keyframeCache = mapOf(
                0 to listOf(2, 5),
                1 to listOf(4, 8),
                2 to emptyList(),
            ),
            lastFrameHold = mapOf(0 to 2, 1 to 3),
            fallbackLength = 20,
        )
        // min = 2, max = max(5 + 2 - 1, 8 + 3 - 1) = 10
        assertEquals(2..10, range)
    }

    @Test
    fun `自动播放范围容忍乱序关键帧与非法保持时长`() {
        val range = AnimationPlaybackModel.computeAutoPlaybackRange(
            keyframeCache = mapOf(0 to listOf(6, 1, 3)),
            lastFrameHold = mapOf(0 to 0),
            fallbackLength = 1,
        )
        assertEquals(1..6, range)
    }

    @Test
    fun `删除末尾空白帧后自动播放范围立即收缩`() {
        val before = AnimationPlaybackModel.computeAutoPlaybackRange(
            keyframeCache = mapOf(0 to listOf(0, 1)),
            lastFrameHold = mapOf(0 to 1),
            fallbackLength = 2,
        )
        val after = AnimationPlaybackModel.computeAutoPlaybackRange(
            keyframeCache = mapOf(0 to listOf(0)),
            lastFrameHold = mapOf(0 to 1),
            fallbackLength = 2,
        )
        assertEquals(0..1, before)
        assertEquals(0..0, after)
    }

    @Test
    fun `单帧区间在所有播放模式下立即停止`() {
        for (mode in AnimationPlaybackMode.entries) {
            val equalRes = AnimationPlaybackModel.stepPlaybackFrame(3, 3, 3, mode, 1)
            assertEquals(PlaybackStepResult(3, 1, shouldStop = true, wrapped = false), equalRes)

            val invertedRes = AnimationPlaybackModel.stepPlaybackFrame(4, 5, 2, mode, -1)
            assertEquals(PlaybackStepResult(5, 1, shouldStop = true, wrapped = false), invertedRes)
        }
    }

    @Test
    fun `LOOP模式正常递增并在末尾回绕且标记wrapped`() {
        assertEquals(
            PlaybackStepResult(2, 1, shouldStop = false, wrapped = false),
            AnimationPlaybackModel.stepPlaybackFrame(1, 1, 4, AnimationPlaybackMode.LOOP, 1),
        )
        assertEquals(
            PlaybackStepResult(1, 1, shouldStop = false, wrapped = true),
            AnimationPlaybackModel.stepPlaybackFrame(4, 1, 4, AnimationPlaybackMode.LOOP, 1),
        )
        // 当前帧在起始帧之前时回到起始帧, 不算完整回绕
        assertEquals(
            PlaybackStepResult(2, 1, shouldStop = false, wrapped = false),
            AnimationPlaybackModel.stepPlaybackFrame(0, 2, 5, AnimationPlaybackMode.LOOP, 1),
        )
        // 当前帧超出末尾时回绕到起始帧
        assertEquals(
            PlaybackStepResult(2, 1, shouldStop = false, wrapped = true),
            AnimationPlaybackModel.stepPlaybackFrame(7, 2, 5, AnimationPlaybackMode.LOOP, 1),
        )
    }

    @Test
    fun `ONCE模式推进至末帧并在末帧后停止`() {
        // 小于起始帧时跳到起始帧
        assertEquals(
            PlaybackStepResult(2, 1, shouldStop = false, wrapped = false),
            AnimationPlaybackModel.stepPlaybackFrame(0, 2, 4, AnimationPlaybackMode.ONCE, 1),
        )
        assertEquals(
            PlaybackStepResult(3, 1, shouldStop = false, wrapped = false),
            AnimationPlaybackModel.stepPlaybackFrame(2, 2, 4, AnimationPlaybackMode.ONCE, 1),
        )
        assertEquals(
            PlaybackStepResult(4, 1, shouldStop = false, wrapped = false),
            AnimationPlaybackModel.stepPlaybackFrame(3, 2, 4, AnimationPlaybackMode.ONCE, 1),
        )
        assertEquals(
            PlaybackStepResult(4, 1, shouldStop = true, wrapped = false),
            AnimationPlaybackModel.stepPlaybackFrame(4, 2, 4, AnimationPlaybackMode.ONCE, 1),
        )
        assertEquals(
            PlaybackStepResult(4, 1, shouldStop = true, wrapped = false),
            AnimationPlaybackModel.stepPlaybackFrame(9, 2, 4, AnimationPlaybackMode.ONCE, 1),
        )
    }

    @Test
    fun `PING_PONG模式完整往返并在起点反转时标记wrapped`() {
        val frames = mutableListOf<Int>()
        val wrappedFlags = mutableListOf<Boolean>()
        var cur = 0
        var dir = 1

        // 区间 0..2: 0 -> 1 -> 2 -> 1 -> 0 -> 1 (wrapped)
        repeat(5) {
            val res = AnimationPlaybackModel.stepPlaybackFrame(cur, 0, 2, AnimationPlaybackMode.PING_PONG, dir)
            assertFalse(res.shouldStop)
            frames += res.nextFrame
            wrappedFlags += res.wrapped
            cur = res.nextFrame
            dir = res.nextDirection
        }

        assertEquals(listOf(1, 2, 1, 0, 1), frames)
        assertEquals(listOf(false, false, false, false, true), wrappedFlags)
        assertEquals(1, dir)
    }

    @Test
    fun `PING_PONG模式支持两帧往返与越界恢复`() {
        val s1 = AnimationPlaybackModel.stepPlaybackFrame(0, 0, 1, AnimationPlaybackMode.PING_PONG, 1)
        assertEquals(PlaybackStepResult(1, 1, shouldStop = false, wrapped = false), s1)

        val s2 = AnimationPlaybackModel.stepPlaybackFrame(1, 0, 1, AnimationPlaybackMode.PING_PONG, 1)
        assertEquals(PlaybackStepResult(0, -1, shouldStop = false, wrapped = false), s2)

        val s3 = AnimationPlaybackModel.stepPlaybackFrame(0, 0, 1, AnimationPlaybackMode.PING_PONG, -1)
        assertEquals(PlaybackStepResult(1, 1, shouldStop = false, wrapped = true), s3)

        // 越界恢复
        assertEquals(
            PlaybackStepResult(2, 1, shouldStop = false, wrapped = false),
            AnimationPlaybackModel.stepPlaybackFrame(0, 2, 5, AnimationPlaybackMode.PING_PONG, -1),
        )
        assertEquals(
            PlaybackStepResult(5, -1, shouldStop = false, wrapped = false),
            AnimationPlaybackModel.stepPlaybackFrame(9, 2, 5, AnimationPlaybackMode.PING_PONG, 1),
        )
        // direction == 0 按正向处理
        assertEquals(
            PlaybackStepResult(3, 1, shouldStop = false, wrapped = false),
            AnimationPlaybackModel.stepPlaybackFrame(2, 2, 5, AnimationPlaybackMode.PING_PONG, 0),
        )
    }

    @Test
    fun `视图模式与播放模式枚举覆盖所有预期值`() {
        assertEquals(
            listOf(AnimationPlaybackMode.LOOP, AnimationPlaybackMode.PING_PONG, AnimationPlaybackMode.ONCE),
            AnimationPlaybackMode.entries,
        )
        assertEquals(
            listOf(
                TimelineViewMode.BAR,
                TimelineViewMode.FLIPBOOK,
                TimelineViewMode.TIMELINE,
                TimelineViewMode.XSHEET,
            ),
            TimelineViewMode.entries,
        )
        assertTrue(TimelineViewMode.entries.size == 4)
    }

    @Test
    fun `代理尺寸在小文档下保持原样不放大`() {
        assertEquals(1920 to 1080, AnimationPlaybackModel.proxySize(1920, 1080, 2048))
        assertEquals(640 to 480, AnimationPlaybackModel.proxySize(640, 480))
    }

    @Test
    fun `代理尺寸按长边上限等比缩小`() {
        assertEquals(1280 to 720, AnimationPlaybackModel.proxySize(3840, 2160))
        assertEquals(1280 to 1280, AnimationPlaybackModel.proxySize(4096, 4096))
        assertEquals(720 to 1280, AnimationPlaybackModel.proxySize(2160, 3840))
    }

    @Test
    fun `代理尺寸对非法输入返回可分配尺寸`() {
        assertEquals(1 to 1, AnimationPlaybackModel.proxySize(0, 0))
        assertEquals(1 to 100, AnimationPlaybackModel.proxySize(-5, 100))
        val (w, h) = AnimationPlaybackModel.proxySize(10000, 3, 1280)
        assertTrue(w == 1280 && h >= 1)
    }
}
