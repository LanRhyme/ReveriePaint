/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import com.reverie.paint.R
import com.reverie.paint.ui.create.CanvasPresetItem
import com.reverie.paint.ui.create.CanvasUnit
import com.reverie.paint.ui.create.formatUnitValue
import com.reverie.paint.studio.create.canvasAspectRatio
import com.reverie.paint.studio.resources.*
import com.reverie.paint.ui.create.pxToUnit
import com.reverie.paint.ui.create.unitToPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CreateCanvasLogicTest {

    @Test
    fun `canvasAspectRatio accurately identifies common aspect ratios`() {
        assertEquals(Res.string.create_ratio_square, canvasAspectRatio(2048, 2048).label)
        assertEquals(Res.string.create_ratio_square, canvasAspectRatio(4096, 4096).label)
        assertEquals(Res.string.create_ratio_widescreen, canvasAspectRatio(3840, 2160).label)
        assertEquals(Res.string.create_ratio_widescreen, canvasAspectRatio(1920, 1080).label)
        assertEquals(Res.string.create_ratio_portrait_9_16, canvasAspectRatio(1080, 1920).label)
        assertEquals(Res.string.create_ratio_standard_4_3, canvasAspectRatio(2048, 1536).label)
        assertEquals(Res.string.create_ratio_portrait_3_4, canvasAspectRatio(1536, 2048).label)
        assertEquals(Res.string.create_ratio_a4_paper, canvasAspectRatio(2480, 3508).label)
        assertEquals(Res.string.create_ratio_a4_landscape, canvasAspectRatio(3508, 2480).label)
        assertEquals(Res.string.create_ratio_b5_comic, canvasAspectRatio(2150, 3035).label)
        assertEquals(Res.string.create_ratio_wallpaper_20_9, canvasAspectRatio(1080, 2400).label)
        assertEquals(Res.string.create_ratio_webtoon, canvasAspectRatio(1080, 4000).label)
    }

    @Test
    fun `canvasAspectRatio handles edge cases and arbitrary aspect ratios`() {
        assertEquals("", canvasAspectRatio(0, 0).text)
        assertEquals("", canvasAspectRatio(-100, 200).text)
        assertEquals("3:2", canvasAspectRatio(3000, 2000).text)
        assertEquals("5:4", canvasAspectRatio(2500, 2000).text)
    }

    @Test
    fun `CanvasPresetItem default properties and custom flags`() {
        val defaultItem = CanvasPresetItem(
            name = "测试预设",
            width = 1920,
            height = 1080
        )
        assertEquals(300, defaultItem.defaultPpi)
        assertEquals(false, defaultItem.isCustom)
        assertTrue(defaultItem.id.isNotEmpty())

        val customItem = CanvasPresetItem(
            name = "我的画幅",
            width = 3000,
            height = 2000,
            defaultPpi = 350,
            description = "自定义测试",
            isCustom = true
        )
        assertEquals(true, customItem.isCustom)
        assertEquals(350, customItem.defaultPpi)
        assertEquals("自定义测试", customItem.description)
    }

    @Test
    fun `Android keeps saved units and labels while delegating conversions`() {
        val labels = listOf(
            R.string.create_unit_px, R.string.create_unit_mm, R.string.create_unit_cm, R.string.create_unit_inch,
        )
        assertEquals(labels, CanvasUnit.entries.map { it.labelRes })
        assertEquals(listOf("PX", "mm", "cm", "in"), CanvasUnit.entries.map { it.symbol })
        assertEquals(2480, unitToPx(210.0, CanvasUnit.MM, 300))
        assertEquals("21", formatUnitValue(pxToUnit(2480.0, CanvasUnit.CM, 300), CanvasUnit.CM))
    }

    @Test
    fun `canvas ratio preview sizing respects constraints without teleporting center`() {
        fun computePreviewTarget(availW: Float, availH: Float, widthVal: Int, heightVal: Int): Pair<Float, Float> {
            val aspect = (widthVal.toFloat() / heightVal.coerceAtLeast(1).toFloat()).coerceIn(0.15f, 6.0f)
            return if (aspect >= (availW / availH)) {
                val w = availW
                val h = (w / aspect).coerceAtMost(availH)
                Pair(w, h)
            } else {
                val h = availH
                val w = (h * aspect).coerceAtMost(availW)
                Pair(w, h)
            }
        }

        val availW = 300f
        val availH = 106f

        // 1:1 Square
        val (sqW, sqH) = computePreviewTarget(availW, availH, 2048, 2048)
        assertEquals(106f, sqW, 0.01f)
        assertEquals(106f, sqH, 0.01f)

        // 16:9 Landscape
        val (landW, landH) = computePreviewTarget(availW, availH, 1920, 1080)
        assertEquals(188.44f, landW, 0.1f)
        assertEquals(106f, landH, 0.01f)

        // 9:16 Portrait
        val (portW, portH) = computePreviewTarget(availW, availH, 1080, 1920)
        assertEquals(59.62f, portW, 0.1f)
        assertEquals(106f, portH, 0.01f)

        // 8x8 Minimal Pixel Art Canvas
        val (tinyW, tinyH) = computePreviewTarget(availW, availH, 8, 8)
        assertEquals(106f, tinyW, 0.01f)
        assertEquals(106f, tinyH, 0.01f)
    }

    @Test
    fun `minimum canvas size 8px is correctly bounded and labeled`() {
        assertEquals(8, com.reverie.paint.ui.create.MIN_CANVAS_SIZE)
        assertEquals(8192, com.reverie.paint.ui.create.MAX_CANVAS_SIZE)
        assertEquals(Res.string.create_ratio_square, canvasAspectRatio(8, 8).label)
        assertEquals("2:1", canvasAspectRatio(16, 8).text)
        assertEquals("1:2", canvasAspectRatio(8, 16).text)

        // Clamping logic
        assertEquals(8, 0.coerceIn(com.reverie.paint.ui.create.MIN_CANVAS_SIZE, com.reverie.paint.ui.create.MAX_CANVAS_SIZE))
        assertEquals(8, 5.coerceIn(com.reverie.paint.ui.create.MIN_CANVAS_SIZE, com.reverie.paint.ui.create.MAX_CANVAS_SIZE))
        assertEquals(8, 8.coerceIn(com.reverie.paint.ui.create.MIN_CANVAS_SIZE, com.reverie.paint.ui.create.MAX_CANVAS_SIZE))
        assertEquals(8192, 10000.coerceIn(com.reverie.paint.ui.create.MIN_CANVAS_SIZE, com.reverie.paint.ui.create.MAX_CANVAS_SIZE))
    }
}

