/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.core.BrushParams
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 回归验证（#285）：同批覆盖里同时包含 PAINTOP_ID 切换为 colorsmudge 与涂抹参数时，
 * applyToXml 必须先刷新 PresetContext 再判定后续涂抹控件适用性，避免涂抹设置被跳过。
 */
class ColorSmudgeInheritanceTest {

    private fun samplePaintbrushXml(): String =
        KppFixtures.all.first { (_, xml) -> PresetContext.of(xml).paintOpId == "paintbrush" }.second

    @Test
    fun `switching engine to colorsmudge in same applyToXml batch preserves smudge controls`() {
        val baseXml = samplePaintbrushXml()
        val eff = BrushParams(
            paintOpId = "colorsmudge",
            colorRate = 0.42,
            smudgeLength = 0.78,
            smudgeMode = 1,
            smudgeSmearAlpha = true,
            smudgeRadius = 1.25,
        )
        val controls = mapOf<ControlId, Any>(
            ControlId.PAINTOP_ID to "colorsmudge",
            ControlId.COLOR_RATE to 0.42,
            ControlId.SMUDGE_LENGTH to 0.78,
            ControlId.SMUDGE_MODE to 1,
            ControlId.SMUDGE_SMEAR_ALPHA to true,
            ControlId.SMUDGE_RADIUS to 1.25,
        )

        val outXml = PresetPropertyMap.applyToXml(baseXml, controls, eff)
        val readBack = PresetReadback.fromXml(outXml)

        assertEquals("colorsmudge", readBack.paintOpId)
        assertEquals(0.42, readBack.colorRate, 1e-4)
        assertEquals(0.78, readBack.smudgeLength, 1e-4)
        assertEquals(1, readBack.smudgeMode)
        assertEquals(true, readBack.smudgeSmearAlpha)
        assertEquals(1.25, readBack.smudgeRadius, 1e-4)
    }

    @Test
    fun `smudge controls are still skipped when engine remains paintbrush`() {
        val baseXml = samplePaintbrushXml()
        val eff = BrushParams(
            paintOpId = "paintbrush",
            colorRate = 0.42,
            smudgeLength = 0.78,
        )
        val controls = mapOf<ControlId, Any>(
            ControlId.COLOR_RATE to 0.42,
            ControlId.SMUDGE_LENGTH to 0.78,
        )

        val outXml = PresetPropertyMap.applyToXml(baseXml, controls, eff)
        assertEquals(baseXml, outXml)
    }
}
