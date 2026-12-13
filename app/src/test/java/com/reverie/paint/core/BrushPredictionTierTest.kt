/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import org.junit.Assert.assertEquals
import org.junit.Test

class BrushPredictionTierTest {

    private fun resolve(
        predictionEnabled: Boolean = true,
        toolId: String = "brush",
        compositeOp: String = "normal",
        scatter: Double = 0.0,
        spacing: Double = 0.1,
        opacity: Double = 1.0,
        flow: Double = 1.0,
        textureEnabled: Boolean = false,
        presetGroup: String? = null,
        presetName: String = "b)_Basic-1"
    ): PaintViewModel.PredictionFidelityTier {
        return PaintViewModel.resolvePredictionTier(
            predictionEnabled = predictionEnabled,
            toolId = toolId,
            compositeOp = compositeOp,
            scatter = scatter,
            spacing = spacing,
            opacity = opacity,
            flow = flow,
            textureEnabled = textureEnabled,
            presetGroup = presetGroup,
            presetName = presetName
        )
    }

    @Test
    fun `disabled prediction returns NONE`() {
        assertEquals(
            PaintViewModel.PredictionFidelityTier.NONE,
            resolve(predictionEnabled = false)
        )
    }

    @Test
    fun `unsupported tools return NONE`() {
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(toolId = "smudge"))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(toolId = "fill"))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(toolId = "lasso"))
    }

    @Test
    fun `non-standard composite ops return NONE`() {
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(compositeOp = "multiply"))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(compositeOp = "screen"))
    }

    @Test
    fun `scatter and spacing thresholds guard against dotted brushes`() {
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(scatter = 0.25))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(spacing = 0.50))
    }

    @Test
    fun `extremely low opacity returns NONE to prevent ghost lines`() {
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(opacity = 0.25))
    }

    @Test
    fun `hard excluded groups and names return NONE`() {
        // Groups
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(presetGroup = BrushGroupIds.STAMP))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(presetGroup = BrushGroupIds.FX))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(presetGroup = BrushGroupIds.SHAPE))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(presetGroup = BrushGroupIds.BLEND))

        // Names
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(presetName = "Ink_Stamp_Grunge"))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(presetName = "Spray_Can"))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(presetName = "Splat_Wet"))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(presetName = "Grid_Pattern"))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(presetName = "Color_Blender_Smooth"))
        assertEquals(PaintViewModel.PredictionFidelityTier.NONE, resolve(presetName = "Brush_Smudge_Soft"))
    }

    @Test
    fun `watercolor returns STAMP - real tip stamping replaces fake line`() {
        // v1 假线与真墨形状颜色流量全对不上故曾硬拦截为 NONE;
        // STAMP 盖印真实 tip (形状颜色一致, 仅湿润累积近似), 故升级放行。
        assertEquals(
            PaintViewModel.PredictionFidelityTier.STAMP,
            resolve(presetGroup = BrushGroupIds.WATERCOLOR, presetName = "i)_Wet_Bleed")
        )
        assertEquals(
            PaintViewModel.PredictionFidelityTier.STAMP,
            resolve(presetName = "Water_Color_Bleed")
        )
        assertEquals(
            PaintViewModel.PredictionFidelityTier.STAMP,
            resolve(presetName = "Wet_Paint_Wash")
        )
        // 橡皮擦不参与 STAMP (挖除语义无法用叠加表达): 保持旧行为 NONE
        assertEquals(
            PaintViewModel.PredictionFidelityTier.NONE,
            resolve(toolId = "eraser", presetGroup = BrushGroupIds.WATERCOLOR, presetName = "i)_Wet_Bleed")
        )
        // 点刷家族优先于 Wet: Splat_Wet 仍为 NONE
        assertEquals(
            PaintViewModel.PredictionFidelityTier.NONE,
            resolve(presetName = "Splat_Wet")
        )
    }

    @Test
    fun `safety net downgrades texture and low flow or opacity to TIER_2`() {
        // Texture enabled downgrades basic brush to TIER_2 (only micro hairline guide)
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_2,
            resolve(presetName = "b)_Basic-1", textureEnabled = true)
        )

        // Low flow (< 0.60) downgrades to TIER_2
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_2,
            resolve(presetName = "b)_Basic-1", flow = 0.45)
        )

        // Low opacity (< 0.60, but >= 0.35) downgrades to TIER_2
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_2,
            resolve(presetName = "b)_Basic-1", opacity = 0.50)
        )

        // Airbrush and soft edges downgrade to TIER_2
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_2,
            resolve(presetGroup = "喷枪", presetName = "Airbrush_Soft")
        )
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_2,
            resolve(presetName = "Soft_Round_Brush")
        )
    }

    @Test
    fun `pencil and sketch brushes stay at TIER_2 hairline`() {
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_2,
            resolve(presetGroup = BrushGroupIds.PENCIL, presetName = "c)_Pencil-2B")
        )
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_2,
            resolve(presetGroup = BrushGroupIds.SKETCH, presetName = "v)_Sketching_Rough")
        )
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_2,
            resolve(presetName = "Charcoal_Soft")
        )
    }

    @Test
    fun `textured and oil painting brushes upgrade to STAMP`() {
        // 真实 tip 戳印比发丝线更接近真墨 (形状/颗粒), 故从 TIER_2 升级
        assertEquals(
            PaintViewModel.PredictionFidelityTier.STAMP,
            resolve(presetGroup = BrushGroupIds.TEXTURE, presetName = "w)_Texture_Hatch")
        )
        assertEquals(
            PaintViewModel.PredictionFidelityTier.STAMP,
            resolve(presetGroup = BrushGroupIds.PAINT, presetName = "f)_Oils_Bristle")
        )
    }

    @Test
    fun `unknown and custom presets fall back defensively to TIER_2`() {
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_2,
            resolve(presetGroup = "我的分组", presetName = "Custom_Anime_Brush")
        )
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_2,
            resolve(presetGroup = BrushGroupIds.IMPORTED, presetName = "Photoshop_Import_12")
        )
    }

    @Test
    fun `standard solid inking brushes evaluate to TIER_1 for full backfill`() {
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_1,
            resolve(presetGroup = BrushGroupIds.BASIC, presetName = "b)_Basic-1")
        )
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_1,
            resolve(presetGroup = BrushGroupIds.INK, presetName = "d)_Ink-Gpen")
        )
        assertEquals(
            PaintViewModel.PredictionFidelityTier.TIER_1,
            resolve(presetGroup = BrushGroupIds.MARKER, presetName = "e)_Marker_Chisel")
        )
    }
}
