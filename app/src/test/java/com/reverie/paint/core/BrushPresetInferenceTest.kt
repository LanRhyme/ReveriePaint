/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import org.junit.Assert.assertEquals
import org.junit.Test

class BrushPresetInferenceTest {

    @Test
    fun `Krita 默认预设与新增 RGBA 及 WaterC 正确推导分组`() {
        assertEquals(BrushGroupIds.ERASER, inferBrushGroup("a)_Eraser_Circle"))
        assertEquals(BrushGroupIds.BASIC, inferBrushGroup("b)_Basic-5_Size_default"))
        assertEquals(BrushGroupIds.BASIC, inferBrushGroup("b)_Airbrush_Soft"))
        assertEquals(BrushGroupIds.PENCIL, inferBrushGroup("c)_Pencil-1_Hard"))
        assertEquals(BrushGroupIds.PENCIL, inferBrushGroup("h)_Charcoal_Pencil_Medium"))
        assertEquals(BrushGroupIds.INK, inferBrushGroup("d)_Ink-3_Gpen"))
        assertEquals(BrushGroupIds.MARKER, inferBrushGroup("e)_Marker_Chisel_Smooth"))
        assertEquals(BrushGroupIds.PAINT, inferBrushGroup("f)_Bristles-1_Details"))
        assertEquals(BrushGroupIds.PAINT, inferBrushGroup("g)_Dry_Bristles"))
        assertEquals(BrushGroupIds.WATERCOLOR, inferBrushGroup("i)_Wet_Paint"))
        assertEquals(BrushGroupIds.WATERCOLOR, inferBrushGroup("j)_Watercolor_Texture"))
        assertEquals(BrushGroupIds.WATERCOLOR, inferBrushGroup("j)_WaterC_Basic_Lines-Dry"))
        assertEquals(BrushGroupIds.WATERCOLOR, inferBrushGroup("j)_WaterC_Water-Pattern"))
        assertEquals(BrushGroupIds.BLEND, inferBrushGroup("k)_Blender_Basic"))
        assertEquals(BrushGroupIds.FX, inferBrushGroup("l)_Adjust_Color"))
        assertEquals(BrushGroupIds.FX, inferBrushGroup("x)_Filter_Blur"))
        assertEquals(BrushGroupIds.SHAPE, inferBrushGroup("t)_Shapes_Fill"))
        assertEquals(BrushGroupIds.PIXEL, inferBrushGroup("u)_Pixel_Art"))
        assertEquals(BrushGroupIds.SKETCH, inferBrushGroup("v)_Sketching-1_Chrome_Thin"))
        assertEquals(BrushGroupIds.TEXTURE, inferBrushGroup("w)_Texture_Normal_Map"))
        assertEquals(BrushGroupIds.TEXTURE, inferBrushGroup("y)_Texture_Noise"))
        assertEquals(BrushGroupIds.STAMP, inferBrushGroup("z)_Stamp_Sparkles"))

        // RGBA / 厚涂预设归入绘画
        assertEquals(BrushGroupIds.PAINT, inferBrushGroup("m)_RGBA_01_Thick-dry"))
        assertEquals(BrushGroupIds.PAINT, inferBrushGroup("m)_RGBA_02_Thickpaint"))
        assertEquals(BrushGroupIds.PAINT, inferBrushGroup("m)_RGBA_03_Rake"))
        assertEquals(BrushGroupIds.PAINT, inferBrushGroup("m)_RGBA_04_Impasto"))
        assertEquals(BrushGroupIds.PAINT, inferBrushGroup("m)_RGBA_05_Impasto-details"))
        assertEquals(BrushGroupIds.PAINT, inferBrushGroup("m)_RGBA_06_Rock"))

        // MyPaint 预设分组验证
        assertEquals(BrushGroupIds.PENCIL, inferBrushGroup("c)_Pencil_1_Sketch_(mypaint)"))
        assertEquals(BrushGroupIds.PENCIL, inferBrushGroup("c)_Pencil_2b_(mypaint)"))
        assertEquals(BrushGroupIds.INK, inferBrushGroup("d)_Ink_pen_(mypaint)"))
        assertEquals(BrushGroupIds.MARKER, inferBrushGroup("e)_Marker_Medium_(mypaint)"))
        assertEquals(BrushGroupIds.MARKER, inferBrushGroup("e)_Marker_Plain_(mypaint)"))
        assertEquals(BrushGroupIds.WATERCOLOR, inferBrushGroup("i)_Wet_Knife_Plus_(mypaint)"))
        assertEquals(BrushGroupIds.WATERCOLOR, inferBrushGroup("i)_Wet_Paint_Plus_(mypaint)"))
    }
}
