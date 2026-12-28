// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.ceil

data class VerticalTextGlyph(val text: String, val x: Float, val baseline: Float)

data class VerticalTextLayout(val width: Int, val height: Int, val glyphs: List<VerticalTextGlyph>)

/**
 * Lay out upright glyphs relative to the unrotated text box in document pixels.
 * Supply signed font metrics (ascent above the baseline is negative) and the same
 * text advance used for drawing. The column count determines the box width.
 */
fun layoutVerticalText(
    config: TypographyConfig,
    ascent: Float,
    descent: Float,
    measureText: (String) -> Float,
): VerticalTextLayout {
    val text = if (config.isAllCaps) config.text.uppercase() else config.text
    val size = config.fontSize.coerceAtLeast(8f)
    val step = (size + config.letterSpacingSp).coerceAtLeast(8f)
    val columnWidth = (size * config.lineHeightMultiplier.coerceIn(0.8f, 3f)).coerceAtLeast(10f)
    val fixedHeight = config.boxHeight > 0f
    val capacity = if (fixedHeight) (config.boxHeight / step).toInt().coerceAtLeast(1) else Int.MAX_VALUE
    val columns = verticalColumns(text, capacity)
    val width = maxOf(40f, columns.size * columnWidth)
    val height = if (fixedHeight) {
        maxOf(step, config.boxHeight)
    } else {
        maxOf(40f, columns.maxOf { it.size }.coerceAtLeast(1) * step)
    }

    val baselineInCell = (step - (descent - ascent)) * 0.5f - ascent
    val glyphs = buildList {
        for ((index, column) in columns.withIndex()) {
            val visualIndex = if (config.verticalRtl) columns.lastIndex - index else index
            val center = visualIndex * columnWidth + columnWidth * 0.5f
            val freeHeight = height - column.size * step
            val start = when (config.alignment) {
                1 -> freeHeight * 0.5f
                2 -> freeHeight
                else -> 0f
            }
            for ((row, glyph) in column.withIndex()) {
                val advance = measureText(glyph)
                var x = center - advance * 0.5f
                var baseline = start + row * step + baselineInCell
                if (glyph == "，" || glyph == "。" || glyph == "、") {
                    x += advance * 0.28f
                    baseline -= step * 0.22f
                }
                add(VerticalTextGlyph(glyph, x, baseline))
            }
        }
    }
    return VerticalTextLayout(ceil(width).toInt(), ceil(height).toInt(), glyphs)
}

// Keep explicit empty columns. A valid UTF-16 surrogate pair always occupies a single cell.
private fun verticalColumns(text: String, capacity: Int): List<List<String>> = buildList {
    var column = mutableListOf<String>()
    var index = 0
    while (index < text.length) {
        val start = index
        val first = text[index++]
        if (first == '\n' || column.size == capacity) {
            add(column)
            column = mutableListOf()
            if (first == '\n') continue
        }
        if (first.isHighSurrogate() && text.getOrNull(index)?.isLowSurrogate() == true) index++
        column.add(text.substring(start, index))
    }
    add(column)
}
