// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VerticalTextLayoutTest {
    private val style = TypographyConfig(
        text = "甲乙\n丙",
        isVertical = true,
        fontSize = 20f,
        letterSpacingSp = 2f,
        lineHeightMultiplier = 1.25f,
    )

    private fun layout(config: TypographyConfig) =
        layoutVerticalText(config, ascent = -16f, descent = 4f) { if (it == "乙") 14f else 10f }

    @Test
    fun automaticHeightUsesTheLongestColumnAndCentersByGlyphAdvance() {
        val result = layout(style)
        assertEquals(50, result.width)
        assertEquals(44, result.height)
        assertEquals(
            listOf(
                VerticalTextGlyph("甲", 32.5f, 17f),
                VerticalTextGlyph("乙", 30.5f, 39f),
                VerticalTextGlyph("丙", 7.5f, 17f),
            ),
            result.glyphs,
        )
        val modern = layout(style.copy(verticalRtl = false))
        assertEquals(listOf(7.5f, 5.5f, 32.5f), modern.glyphs.map { it.x })
    }

    @Test
    fun alignmentUsesRemainingHeightInEachColumnBeforeRounding() {
        val fixed = style.copy(boxHeight = 49.5f)
        val center = layout(fixed.copy(alignment = 1))
        val bottom = layout(fixed.copy(alignment = 2))
        assertEquals(50, center.height)
        assertEquals(listOf(19.75f, 41.75f, 30.75f), center.glyphs.map { it.baseline })
        assertEquals(listOf(22.5f, 44.5f, 44.5f), bottom.glyphs.map { it.baseline })
    }

    @Test
    fun wrapsSupplementaryCharactersAsWholeCellsAndMeasuresThemOnce() {
        val seen = mutableListOf<String>()
        val mixed = style.copy(text = "a🌙b𠀀c", isAllCaps = true, boxHeight = 44f)
        val result = layoutVerticalText(mixed, -16f, 4f) {
            seen.add(it)
            10f
        }
        assertEquals(listOf("A", "🌙", "B", "𠀀", "C"), seen)
        assertEquals(seen, result.glyphs.map { it.text })
        assertEquals(75, result.width)
        assertEquals(listOf(57.5f, 57.5f, 32.5f, 32.5f, 7.5f), result.glyphs.map { it.x })
        assertEquals(listOf(17f, 39f, 17f, 39f, 17f), result.glyphs.map { it.baseline })
        assertEquals(66, layout(mixed.copy(text = "🌙𠀀甲", boxHeight = 0f)).height)
    }

    @Test
    fun preservesBlankColumnsWithoutAddingOneAfterAnExactWrap() {
        val result = layout(style.copy(text = "\n甲乙\n\n丙\n", boxHeight = 44f))
        assertEquals(125, result.width)
        assertEquals(listOf(82.5f, 80.5f, 32.5f), result.glyphs.map { it.x })
    }

    @Test
    fun cjkPunctuationMovesUpAndRightWithoutChangingTheNextCell() {
        val glyphs = layout(style.copy(text = "，。、.")).glyphs
        for (i in 0..2) {
            assertEquals(10.3f, glyphs[i].x, 0.001f)
            assertEquals(12.16f + i * 22f, glyphs[i].baseline, 0.001f)
        }
        assertEquals(VerticalTextGlyph(".", 7.5f, 83f), glyphs.last())
    }

    @Test
    fun minimumDimensionsAllowBlankDraftsAndVeryShortBoxes() {
        val empty = layout(style.copy(text = ""))
        assertTrue(empty.glyphs.isEmpty())
        assertEquals(40, empty.width)
        assertEquals(40, empty.height)
        val tiny = layout(
            style.copy(text = "12345", boxHeight = 1f, fontSize = 4f, letterSpacingSp = -4f, lineHeightMultiplier = 0f),
        )
        assertEquals(8, tiny.height)
        assertEquals(50, tiny.width)
        assertEquals(listOf(40f, 30f, 20f, 10f, 0f), tiny.glyphs.map { it.x })
    }
}
