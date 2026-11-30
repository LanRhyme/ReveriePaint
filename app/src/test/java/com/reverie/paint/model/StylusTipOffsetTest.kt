/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StylusTipOffsetTest {

    @Test
    fun `missed tap produces correction that moves ink onto the aimed target`() {
        // 笔尖瞄准 (100, 200), 系统却上报落在 (110, 190) ⇒ 修正量 = target - raw = (-10, +10)
        val offset = StylusTipOffset.fromMissTap(100f, 200f, 110f, 190f)
        assertEquals(-10, offset.x)
        assertEquals(10, offset.y)

        // 把修正量加回原始上报点, 应正好回到用户瞄准的目标点
        assertEquals(100f, 110f + offset.x, 0.0001f)
        assertEquals(200f, 190f + offset.y, 0.0001f)
    }

    @Test
    fun `zero miss tap yields zero offset`() {
        assertTrue(StylusTipOffset.fromMissTap(50f, 50f, 50f, 50f).isZero)
        assertTrue(StylusTipOffset.ZERO.isZero)
        assertFalse(StylusTipOffset(0, 3).isZero)
    }

    @Test
    fun `non finite tap coordinates are ignored instead of poisoning the offset`() {
        assertTrue(StylusTipOffset.fromMissTap(Float.NaN, 10f, 20f, 30f).isZero)
        assertTrue(StylusTipOffset.fromMissTap(10f, 10f, Float.POSITIVE_INFINITY, 30f).isZero)
    }

    @Test
    fun `offset is clamped to the documented range`() {
        val huge = StylusTipOffset.fromMissTap(0f, 0f, 5000f, -5000f)
        assertEquals(-StylusTipOffset.MAX_PX, huge.x)
        assertEquals(StylusTipOffset.MAX_PX, huge.y)

        val nearCap = StylusTipOffset.MAX_PX - 2
        val nudged = StylusTipOffset(nearCap, -nearCap).nudged(10, -10)
        assertEquals(StylusTipOffset.MAX_PX, nudged.x)
        assertEquals(-StylusTipOffset.MAX_PX, nudged.y)

        assertEquals(
            StylusTipOffset(StylusTipOffset.MAX_PX, -StylusTipOffset.MAX_PX),
            StylusTipOffset(9999, -9999).clamped(),
        )
    }

    @Test
    fun `nudge is additive and clamped`() {
        assertEquals(StylusTipOffset(3, -3), StylusTipOffset(1, -1).nudged(2, -2))
        assertEquals(StylusTipOffset(0, 0), StylusTipOffset(0, 0).nudged(0, 0))
    }

    @Test
    fun `rotation follows the display frame convention`() {
        // rotation 1 (90°): display = (natural.y, -natural.x)
        assertEquals(StylusTipOffset(10, 0), StylusTipOffset(0, 10).rotatedBy(1))
        assertEquals(StylusTipOffset(0, -10), StylusTipOffset(10, 0).rotatedBy(1))
        // rotation 2 (180°): 取反
        assertEquals(StylusTipOffset(-10, -7), StylusTipOffset(10, 7).rotatedBy(2))
        // rotation 3 (270°): display = (-natural.y, natural.x)
        assertEquals(StylusTipOffset(-10, 0), StylusTipOffset(0, 10).rotatedBy(3))
        // 0 圈与整圈等价, 负数圈数也归一化
        assertEquals(StylusTipOffset(4, 5), StylusTipOffset(4, 5).rotatedBy(0))
        assertEquals(StylusTipOffset(4, 5), StylusTipOffset(4, 5).rotatedBy(4))
        assertEquals(StylusTipOffset(4, 5), StylusTipOffset(4, 5).rotatedBy(-4))
        // 反向 1 圈 = 正向 3 圈: (-y, x)
        assertEquals(StylusTipOffset(-5, 4), StylusTipOffset(4, 5).rotatedBy(-1))
    }

    @Test
    fun `natural and display conversions are inverse for every rotation`() {
        val sample = StylusTipOffset(23, -17)
        for (rotation in 0..3) {
            assertEquals(
                "toNatural/toDisplay must round-trip at rotation $rotation",
                sample,
                sample.toNatural(rotation).toDisplay(rotation),
            )
            assertEquals(
                "toDisplay/toNatural must round-trip at rotation $rotation",
                sample,
                sample.toDisplay(rotation).toNatural(rotation),
            )
        }
    }

    @Test
    fun `calibration captured in one orientation stays physical after rotating`() {
        // 竖屏 (rotation 0) 校准得到修正 (+30, 0)
        val natural = StylusTipOffset(30, 0).toNatural(0)
        assertEquals(StylusTipOffset(30, 0), natural)
        // 转到横屏 (rotation 1) 后同一物理偏差在 display 坐标里变成"向上"
        assertEquals(StylusTipOffset(0, -30), natural.toDisplay(1))
        // 再转回去, 分量复原, 不会越转越偏
        assertEquals(StylusTipOffset(30, 0), natural.toDisplay(0))
    }

    @Test
    fun `format pair shows signs`() {
        assertEquals("(+12, -4)", StylusTipOffset(12, -4).formatPair())
        assertEquals("(0, 0)", StylusTipOffset(0, 0).formatPair())
        assertEquals("(-120, +120)", StylusTipOffset(-120, 120).formatPair())
    }
}
