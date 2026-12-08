/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * .ggr 读写守门测试: 字段顺序必须与 Krita `KoSegmentGradient` 写出的文件一致,
 * 否则导出的渐变在 Krita 桌面 / GIMP 里会解析失败或颜色错位。
 */
class GradientGgrCodecTest {

    private val threeStops = listOf(
        GradientColorStop(0f, 0xFF2C0B38.toInt()),
        GradientColorStop(0.5f, 0xFFE88A35.toInt()),
        GradientColorStop(1f, 0xFFFFF6A5.toInt()),
    )

    @Test
    fun `encode 写出 GIMP 头与段数`() {
        val text = GradientGgrCodec.encode("Sunset", threeStops)
        val lines = text.trim().split('\n')
        assertEquals("GIMP Gradient", lines[0])
        assertEquals("Name: Sunset", lines[1])
        assertEquals("2", lines[2])
        assertEquals(5, lines.size)
        // 每段 15 个字段: left middle right + 左右 RGBA + 插值/颜色插值/端点类型
        assertEquals(15, lines[3].trim().split(Regex("\\s+")).size)
        assertEquals(15, lines[4].trim().split(Regex("\\s+")).size)
    }

    @Test
    fun `encode 再 decode 还原色标位置与颜色`() {
        val decoded = GradientGgrCodec.decode(GradientGgrCodec.encode("Sunset", threeStops))
        assertNotNull(decoded)
        assertEquals("Sunset", decoded!!.name)
        assertEquals(3, decoded.stops.size)
        decoded.stops.forEachIndexed { i, stop ->
            assertTrue(abs(stop.position - threeStops[i].position) < 1e-3f)
            assertEquals(threeStops[i].colorArgb, stop.colorArgb)
        }
    }

    @Test
    fun `decode 读 Krita 自带渐变文件`() {
        val sample = """
            GIMP Gradient
            Name: BG-Krita2. Gradient background for brush preset icons.
            1
            0.000000 0.266667 1.000000 1.000000 1.000000 1.000000 1.000000 0.418039 0.414625 0.480392 1.000000 0 0 0 0
        """.trimIndent()
        val decoded = GradientGgrCodec.decode(sample)
        assertNotNull(decoded)
        assertEquals("BG-Krita2. Gradient background for brush preset icons.", decoded!!.name)
        assertEquals(2, decoded.stops.size)
        assertEquals(0f, decoded.stops[0].position, 1e-4f)
        assertEquals(1f, decoded.stops[1].position, 1e-4f)
        assertEquals(0xFFFFFFFF.toInt(), decoded.stops[0].colorArgb)
        assertEquals(0xFF6B6A7A.toInt(), decoded.stops[1].colorArgb)
    }

    @Test
    fun `decode 兼容无端点类型的老格式`() {
        val legacy = """
            GIMP Gradient
            Name: Legacy
            1
            0.000000 0.500000 1.000000 0.000000 0.000000 0.000000 1.000000 1.000000 1.000000 1.000000 1.000000 0 0
        """.trimIndent()
        val decoded = GradientGgrCodec.decode(legacy)
        assertNotNull(decoded)
        assertEquals(2, decoded!!.stops.size)
        assertEquals(0xFF000000.toInt(), decoded.stops[0].colorArgb)
        assertEquals(0xFFFFFFFF.toInt(), decoded.stops[1].colorArgb)
    }

    @Test
    fun `decode 拒绝非渐变文件与残缺段`() {
        assertNull(GradientGgrCodec.decode("not a gradient"))
        assertNull(GradientGgrCodec.decode("GIMP Gradient\nName: x\n1\n0.0 0.5 1.0 1.0"))
        assertNull(GradientGgrCodec.decode("GIMP Gradient\nName: x\n0\n"))
    }

    @Test
    fun `decode 相邻段共享边界只保留一个色标`() {
        val twoSegments = """
            GIMP Gradient
            Name: Shared
            2
            0.000000 0.250000 0.500000 1.000000 0.000000 0.000000 1.000000 0.000000 1.000000 0.000000 1.000000 0 0 0 0
            0.500000 0.750000 1.000000 0.000000 1.000000 0.000000 1.000000 0.000000 0.000000 1.000000 1.000000 0 0 0 0
        """.trimIndent()
        val decoded = GradientGgrCodec.decode(twoSegments)
        assertNotNull(decoded)
        assertEquals(3, decoded!!.stops.size)
        assertEquals(0f, decoded.stops[0].position, 1e-4f)
        assertEquals(0.5f, decoded.stops[1].position, 1e-4f)
        assertEquals(1f, decoded.stops[2].position, 1e-4f)
        assertEquals(0xFF00FF00.toInt(), decoded.stops[1].colorArgb)
    }

    @Test
    fun `encode 至少需要两个色标`() {
        val error = runCatching { GradientGgrCodec.encode("x", listOf(GradientColorStop(0f, 0xFF000000.toInt()))) }
        assertTrue(error.isFailure)
    }
}
