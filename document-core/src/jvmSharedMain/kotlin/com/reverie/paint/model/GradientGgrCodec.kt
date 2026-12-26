/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Krita / GIMP 渐变文件 (.ggr) 读写, 字段顺序与 Krita `KoSegmentGradient` 一致:
 * 首行 `GIMP Gradient`, 可选 `Name: xxx`, 然后段数, 每段一行 13~15 个空白分隔字段:
 * `left middle right lr lg lb la rr rg rb ra 插值 颜色插值 [起点类型 终点类型]`。
 *
 * 渐变映射只有"位置 + 颜色", 没有中间点与插值类型: 导出按线性分段写出 (插值/颜色插值/
 * 端点类型都写 0, 即线性 + RGB + 颜色端点), 导入把每段左右端点拍平成色标, middle 与
 * 插值字段被忽略 —— 外部渐变的曲线插值在本应用里会退化成线性。
 */
object GradientGgrCodec {

    data class Decoded(val name: String, val stops: List<GradientColorStop>)

    private const val HEADER = "GIMP Gradient"

    fun encode(name: String, stops: List<GradientColorStop>): String {
        val sorted = stops.sortedBy { it.position }
        require(sorted.size >= 2) { "gradient needs at least 2 stops" }
        val sb = StringBuilder()
        sb.append(HEADER).append('\n')
        sb.append("Name: ").append(name.trim().ifEmpty { "Gradient" }).append('\n')
        sb.append(sorted.size - 1).append('\n')
        for (i in 0 until sorted.size - 1) {
            val left = sorted[i].position.coerceIn(0f, 1f)
            val right = sorted[i + 1].position.coerceIn(0f, 1f)
            sb.append(num(left)).append(' ')
                .append(num((left + right) / 2f)).append(' ')
                .append(num(right)).append(' ')
            appendColor(sb, sorted[i].colorArgb)
            sb.append(' ')
            appendColor(sb, sorted[i + 1].colorArgb)
            sb.append(" 0 0 0 0\n")
        }
        return sb.toString()
    }

    fun decode(text: String): Decoded? {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        if (lines.firstOrNull()?.trim() != HEADER) return null
        var cursor = 1
        var name = ""
        if (lines.getOrNull(cursor)?.startsWith("Name: ") == true) {
            name = lines[cursor].removePrefix("Name: ").trim()
            cursor++
        }
        val segmentCount = lines.getOrNull(cursor)?.trim()?.toIntOrNull() ?: return null
        if (segmentCount < 1) return null
        cursor++

        val endpoints = mutableListOf<GradientColorStop>()
        for (i in 0 until segmentCount) {
            val line = lines.getOrNull(cursor + i) ?: return null
            val fields = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (fields.size < 13) return null
            val left = fields[0].toFloatOrNull() ?: return null
            val right = fields[2].toFloatOrNull() ?: return null
            val leftColor = colorAt(fields, 3) ?: return null
            val rightColor = colorAt(fields, 7) ?: return null
            endpoints += GradientColorStop(left.coerceIn(0f, 1f), leftColor)
            endpoints += GradientColorStop(right.coerceIn(0f, 1f), rightColor)
        }

        // 相邻段共享边界偏移, 按位置去重 (保留先出现者, 即前一段的右端点)
        val stops = mutableListOf<GradientColorStop>()
        for (stop in endpoints.sortedBy { it.position }) {
            if (stops.none { abs(it.position - stop.position) < 1e-4f }) stops += stop
        }
        if (stops.size < 2) return null
        return Decoded(name, stops)
    }

    private fun num(v: Float): String = String.format(Locale.US, "%.6f", v)

    private fun appendColor(sb: StringBuilder, argb: Int) {
        sb.append(num(((argb shr 16) and 0xFF) / 255f)).append(' ')
            .append(num(((argb shr 8) and 0xFF) / 255f)).append(' ')
            .append(num((argb and 0xFF) / 255f)).append(' ')
            .append(num(((argb ushr 24) and 0xFF) / 255f))
    }

    private fun colorAt(fields: List<String>, offset: Int): Int? {
        val r = fields.getOrNull(offset)?.toFloatOrNull() ?: return null
        val g = fields.getOrNull(offset + 1)?.toFloatOrNull() ?: return null
        val b = fields.getOrNull(offset + 2)?.toFloatOrNull() ?: return null
        val a = fields.getOrNull(offset + 3)?.toFloatOrNull() ?: return null
        return (channel(a) shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }

    private fun channel(v: Float): Int = (v.coerceIn(0f, 1f) * 255f).roundToInt() and 0xFF
}
