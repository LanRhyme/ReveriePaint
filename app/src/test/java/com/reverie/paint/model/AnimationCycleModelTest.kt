/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimationCycleModelTest {

    @Test
    fun `编解码往返保持循环段`() {
        val cycles = listOf(AnimationCycle(0, 3, 2), AnimationCycle(8, 11, 5))
        assertEquals(cycles, AnimationCycleModel.decode(AnimationCycleModel.encode(cycles)))
    }

    @Test
    fun `解码跳过损坏字段并夹住非法值`() {
        val decoded = AnimationCycleModel.decode("0,3,2;bad;5,4,3;-1,2,4;8,11,500;1,2,1")
        assertEquals(listOf(AnimationCycle(0, 3, 2), AnimationCycle(8, 11, 99)), decoded)
        assertTrue(AnimationCycleModel.decode(null).isEmpty())
        assertTrue(AnimationCycleModel.decode("").isEmpty())
    }

    @Test
    fun `规整按起点排序并消除重叠`() {
        val normalized = AnimationCycleModel.normalize(
            listOf(AnimationCycle(6, 9, 3), AnimationCycle(0, 7, 2)),
            length = 12,
        )
        assertEquals(listOf(AnimationCycle(0, 7, 2), AnimationCycle(8, 9, 3)), normalized)
    }

    @Test
    fun `规整夹到文档长度`() {
        val normalized = AnimationCycleModel.normalize(listOf(AnimationCycle(2, 99, 4)), length = 6)
        assertEquals(listOf(AnimationCycle(2, 5, 4)), normalized)
        assertTrue(AnimationCycleModel.normalize(listOf(AnimationCycle(0, 3, 2)), length = 0).isEmpty())
    }

    @Test
    fun `无循环段展开等价逐帧区间`() {
        assertArrayEquals(intArrayOf(2, 3, 4), AnimationCycleModel.expand(2, 4, emptyList()))
        assertArrayEquals(IntArray(0), AnimationCycleModel.expand(5, 2, emptyList()))
    }

    @Test
    fun `循环段按次数重复曝光且段外帧保留`() {
        val cycles = listOf(AnimationCycle(1, 2, 3))
        assertArrayEquals(
            intArrayOf(0, 1, 2, 1, 2, 1, 2, 3),
            AnimationCycleModel.expand(0, 3, cycles),
        )
    }

    @Test
    fun `多循环段与播放区间求交展开`() {
        val cycles = listOf(AnimationCycle(0, 1, 2), AnimationCycle(4, 6, 2))
        assertArrayEquals(
            intArrayOf(1, 1, 2, 3, 4, 5, 6, 4, 5, 6),
            AnimationCycleModel.expand(1, 6, cycles),
        )
    }

    @Test
    fun `cycleAt定位覆盖帧的段`() {
        val cycles = listOf(AnimationCycle(0, 3, 2), AnimationCycle(8, 11, 5))
        assertEquals(0, AnimationCycleModel.cycleAt(cycles, 2))
        assertEquals(1, AnimationCycleModel.cycleAt(cycles, 8))
        assertEquals(-1, AnimationCycleModel.cycleAt(cycles, 5))
    }
}