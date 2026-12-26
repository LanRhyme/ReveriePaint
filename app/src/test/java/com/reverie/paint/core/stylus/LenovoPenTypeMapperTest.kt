/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

import org.junit.Assert.assertEquals
import org.junit.Test

class LenovoPenTypeMapperTest {

    private fun map(
        isEraser: Boolean = false,
        toolId: String = "brush",
        paintOpId: String = "paintbrush",
        brushGroup: String = "",
        brushName: String = "",
        eraserMode: Boolean = false,
    ): LenovoPenHapticType = mapLenovoPenHapticType(
        isEraser = isEraser,
        toolId = toolId,
        paintOpId = paintOpId,
        brushGroup = brushGroup,
        brushName = brushName,
        eraserMode = eraserMode,
    )

    @Test
    fun `pen type ids match Lenovo ZUI haptic contract`() {
        val expected = mapOf(
            LenovoPenHapticType.BALL_POINT_PEN to 32,
            LenovoPenHapticType.PENCIL to 33,
            LenovoPenHapticType.CHISEL_MARKER to 34,
            LenovoPenHapticType.ERASER to 35,
            LenovoPenHapticType.LENOVO_PEN to 36,
            LenovoPenHapticType.ART_PEN to 42,
            LenovoPenHapticType.FINE_TIP_MARKER to 43,
            LenovoPenHapticType.CALLIGRAPHY_PEN to 44,
            LenovoPenHapticType.PAINT_PEN to 45,
        )
        assertEquals(expected, LenovoPenHapticType.entries.associateWith { it.id })
    }

    @Test
    fun `isEraser overrides pencil brush`() {
        assertEquals(
            LenovoPenHapticType.ERASER,
            map(isEraser = true, brushGroup = "pencil", brushName = "2B Pencil"),
        )
    }

    @Test
    fun `eraserMode overrides pencil brush`() {
        assertEquals(
            LenovoPenHapticType.ERASER,
            map(brushGroup = "pencil", brushName = "Pencil", eraserMode = true),
        )
    }

    @Test
    fun `eraser tool overrides ink group`() {
        assertEquals(
            LenovoPenHapticType.ERASER,
            map(toolId = "eraser", brushGroup = "ink", brushName = "Fountain Pen"),
        )
    }

    @Test
    fun `eraser group maps to eraser`() {
        assertEquals(
            LenovoPenHapticType.ERASER,
            map(brushGroup = "eraser", brushName = "Soft"),
        )
    }

    @Test
    fun `eraser brush name maps to eraser when group is unknown`() {
        assertEquals(LenovoPenHapticType.ERASER, map(brushName = "Soft Eraser"))
        assertEquals(LenovoPenHapticType.ERASER, map(brushName = "橡皮擦"))
    }

    @Test
    fun `eraser has highest precedence over calligraphy`() {
        assertEquals(
            LenovoPenHapticType.ERASER,
            map(isEraser = true, brushName = "Calligraphy 毛笔", eraserMode = true),
        )
    }

    @Test
    fun `legacy localized eraser group maps to eraser`() {
        assertEquals(
            LenovoPenHapticType.ERASER,
            map(brushGroup = "橡皮擦", brushName = "Soft"),
        )
    }

    @Test
    fun `marker group maps to chisel marker`() {
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(brushGroup = "marker", brushName = "Chisel"),
        )
    }

    @Test
    fun `highlighter names map to chisel marker`() {
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(brushGroup = "basic", brushName = "Highlighter"),
        )
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(brushGroup = "basic", brushName = "荧光笔"),
        )
    }

    @Test
    fun `marker name overrides ink group`() {
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(brushGroup = "ink", brushName = "Ink Marker"),
        )
    }

    @Test
    fun `pencil and sketch groups map to pencil`() {
        assertEquals(LenovoPenHapticType.PENCIL, map(brushGroup = "pencil"))
        assertEquals(LenovoPenHapticType.PENCIL, map(brushGroup = "sketch"))
    }

    @Test
    fun `pencil names map to pencil`() {
        assertEquals(LenovoPenHapticType.PENCIL, map(brushGroup = "basic", brushName = "2B Pencil"))
        assertEquals(LenovoPenHapticType.PENCIL, map(brushGroup = "basic", brushName = "铅笔"))
        assertEquals(LenovoPenHapticType.PENCIL, map(brushGroup = "basic", brushName = "炭笔"))
    }

    @Test
    fun `sketch paint op maps to pencil`() {
        assertEquals(
            LenovoPenHapticType.PENCIL,
            map(paintOpId = "sketchbrush", brushGroup = "basic", brushName = "Dry"),
        )
    }

    @Test
    fun `fountain pen names map to Lenovo pen`() {
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(brushGroup = "basic", brushName = "Fountain Pen"),
        )
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(brushGroup = "basic", brushName = "钢笔"),
        )
    }

    @Test
    fun `raw builtin fountain brush names map to Lenovo pen`() {
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(brushGroup = "ink", brushName = "d)_Ink-4_Pen_Rough"),
        )
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(brushGroup = "ink", brushName = "Ink_gpen_10"),
        )
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(brushGroup = "ink", brushName = "d)_Ink-3_Gpen"),
        )
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(brushGroup = "basic", brushName = "Layout_pen"),
        )
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(brushGroup = "ink", brushName = "d)_Ink_pen_(mypaint)"),
        )
    }

    @Test
    fun `pencil and ballpoint names do not match fountain pen`() {
        assertEquals(
            LenovoPenHapticType.PENCIL,
            map(brushGroup = "pencil", brushName = "Pencil_2B"),
        )
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(brushGroup = "ink", brushName = "Ink_ballpen"),
        )
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(brushGroup = "basic", brushName = "Ballpoint Pen"),
        )
    }

    @Test
    fun `ink pen tool maps to Lenovo pen`() {
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(toolId = "ink_pen", brushGroup = "ink", brushName = "Ink"),
        )
    }

    @Test
    fun `fountain pen overrides ink group`() {
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(brushGroup = "ink", brushName = "Fountain Pen"),
        )
    }

    @Test
    fun `calligraphy keywords map to calligraphy pen`() {
        assertEquals(
            LenovoPenHapticType.CALLIGRAPHY_PEN,
            map(brushGroup = "basic", brushName = "Calligraphy Brush"),
        )
        assertEquals(
            LenovoPenHapticType.CALLIGRAPHY_PEN,
            map(brushGroup = "basic", brushName = "毛笔书法"),
        )
        assertEquals(
            LenovoPenHapticType.CALLIGRAPHY_PEN,
            map(paintOpId = "calligraphy", brushGroup = "basic", brushName = "Brush"),
        )
    }

    @Test
    fun `calligraphy takes precedence over marker`() {
        assertEquals(
            LenovoPenHapticType.CALLIGRAPHY_PEN,
            map(brushGroup = "marker", brushName = "Calligraphy Marker"),
        )
    }

    @Test
    fun `watercolor group and names map to chisel marker`() {
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(brushGroup = "watercolor", brushName = "Wet"),
        )
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(brushGroup = "basic", brushName = "Watercolor"),
        )
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(brushGroup = "basic", brushName = "水彩"),
        )
    }

    @Test
    fun `ink group and ballpoint names map to ball point pen`() {
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(brushGroup = "ink", brushName = "Ink Brush"),
        )
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(brushGroup = "basic", brushName = "Gel Pen"),
        )
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(brushGroup = "basic", brushName = "中性笔"),
        )
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(brushGroup = "basic", brushName = "圆珠笔"),
        )
    }

    @Test
    fun `paint texture stamp and blend groups map to chisel marker`() {
        listOf("paint", "texture", "stamp", "blend").forEach { group ->
            assertEquals(
                group,
                LenovoPenHapticType.CHISEL_MARKER,
                map(brushGroup = group, brushName = "Preset"),
            )
        }
    }

    @Test
    fun `paint-like names map to chisel marker`() {
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(brushGroup = "basic", brushName = "Impasto Oil"),
        )
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(brushGroup = "basic", brushName = "厚涂"),
        )
    }

    @Test
    fun `fx pixel and shape groups map to Lenovo pen`() {
        listOf("fx", "pixel", "shape").forEach { group ->
            assertEquals(
                group,
                LenovoPenHapticType.LENOVO_PEN,
                map(brushGroup = group, brushName = "Preset"),
            )
        }
    }

    @Test
    fun `art and fx names map to Lenovo pen with word boundaries`() {
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(brushGroup = "basic", brushName = "Pixel Art Pen"),
        )
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(brushGroup = "basic", brushName = "FX Brush"),
        )
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(brushGroup = "basic", brushName = "Heart Brush"),
        )
    }

    @Test
    fun `paint and effect engine fallbacks map to supported pen types`() {
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(paintOpId = "colorsmudge", brushGroup = "basic"),
        )
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(paintOpId = "spraybrush", brushGroup = "basic"),
        )
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(paintOpId = "deformbrush", brushGroup = "basic"),
        )
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(paintOpId = "filter", brushGroup = "basic"),
        )
    }

    @Test
    fun `unsupported art and paint pen types are never emitted`() {
        val inputs = listOf(
            map(brushGroup = "watercolor"),
            map(brushGroup = "paint"),
            map(brushGroup = "texture"),
            map(brushGroup = "stamp"),
            map(brushGroup = "blend"),
            map(brushGroup = "fx"),
            map(brushGroup = "pixel"),
            map(brushGroup = "shape"),
            map(paintOpId = "colorsmudge"),
            map(paintOpId = "deformbrush"),
        )
        inputs.forEach { type ->
            assert(type != LenovoPenHapticType.ART_PEN)
            assert(type != LenovoPenHapticType.PAINT_PEN)
        }
    }

    @Test
    fun `default paintbrush engine stays ball point pen`() {
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(paintOpId = "paintbrush", brushGroup = "basic", brushName = "Basic-5"),
        )
    }

    @Test
    fun `matching is case insensitive`() {
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(brushGroup = "MARKER", brushName = "PRESET"),
        )
        assertEquals(
            LenovoPenHapticType.PENCIL,
            map(brushGroup = "SKETCH", brushName = "PRESET"),
        )
        assertEquals(
            LenovoPenHapticType.LENOVO_PEN,
            map(brushGroup = "INK", brushName = "FOUNTAIN PEN"),
        )
        assertEquals(
            LenovoPenHapticType.ERASER,
            map(toolId = "ERASER", brushGroup = "INK"),
        )
        assertEquals(
            LenovoPenHapticType.CHISEL_MARKER,
            map(brushGroup = "WATERCOLOR", brushName = "WET"),
        )
    }

    @Test
    fun `legacy localized groups are normalized`() {
        assertEquals(LenovoPenHapticType.PENCIL, map(brushGroup = "铅笔", brushName = "Gpen"))
        assertEquals(LenovoPenHapticType.CHISEL_MARKER, map(brushGroup = "马克笔"))
        assertEquals(LenovoPenHapticType.CHISEL_MARKER, map(brushGroup = "水彩"))
        assertEquals(LenovoPenHapticType.BALL_POINT_PEN, map(brushGroup = "勾线"))
        assertEquals(LenovoPenHapticType.CHISEL_MARKER, map(brushGroup = "绘画"))
    }

    @Test
    fun `unknown and blank inputs default to ball point pen`() {
        assertEquals(LenovoPenHapticType.BALL_POINT_PEN, map())
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(toolId = "", paintOpId = "", brushGroup = "", brushName = ""),
        )
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(toolId = "  ", paintOpId = "  ", brushGroup = "  ", brushName = "  "),
        )
        assertEquals(
            LenovoPenHapticType.BALL_POINT_PEN,
            map(toolId = "unknown", paintOpId = "unknown", brushGroup = "custom", brushName = "My Brush"),
        )
    }
}
