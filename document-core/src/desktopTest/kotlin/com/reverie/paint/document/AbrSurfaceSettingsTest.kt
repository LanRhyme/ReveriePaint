// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.AbrBlendMapping.Policy.COMPAT_SAFE
import com.reverie.paint.document.AbrBlendMapping.Policy.PRECISION
import kotlin.test.Test
import kotlin.test.assertEquals

class AbrSurfaceSettingsTest {
    private val brush = AbrPresetInfo(
        "Canvas", diameter = 40.0,
        dualBrush = AbrDualBrushInfo(diameter = 20.0, spacing = .01, compositeOp = "linear_burn"),
        texture = AbrTextureInfo(
            depth = 1.0, mode = "subtract", brightness = 51, contrast = -50, depthPressure = true, depthMin = .3,
        ),
    )

    @Test fun subtractKeepsInkAndPressureOnlyInCompatibilityMode() {
        val precise = AbrSurfaceSettings(.5, .01, "linear_burn", "subtract", 1.0, .3, -.2, .5)
        val safe = precise.copy(maskSpacing = .05, maskBlend = "multiply", textureDepth = .08, textureMinimum = .08)
        assertEquals(safe, brush.surfaceSettings(COMPAT_SAFE))
        assertEquals(precise, brush.surfaceSettings(PRECISION))
        val single = brush.copy(dualBrush = null).surfaceSettings(COMPAT_SAFE)
        assertEquals(.30, single.textureDepth)
        assertEquals(.30, single.textureMinimum)
        assertEquals(1.0, single.maskRatio)
    }

    @Test fun scatteredMasksKeepSpacingAndDisabledPressureStaysConstant() {
        val mask = AbrDualBrushInfo(
            diameter = 2048.0, spacing = .02, scatter = .2, rawMode = "cBRN", compositeOp = "burn",
        )
        val texture = AbrTextureInfo(mode = "linear_burn", depth = .6, contrast = 100, depthMin = .4)
        val scattered = brush.copy(dualBrush = mask, texture = texture)
        val expected = AbrSurfaceSettings(5.0, .02, "multiply", "color_burn", .6, -1.0, -0.0, 2.0)
        assertEquals(expected, scattered.surfaceSettings(COMPAT_SAFE))
        val precise = expected.copy(maskBlend = "burn", textureMode = "linear_burn")
        assertEquals(precise, scattered.surfaceSettings(PRECISION))
        assertEquals(1.0, scattered.copy(diameter = 0.0).surfaceSettings(PRECISION).maskRatio)
        assertEquals(.05, scattered.copy(diameter = 65536.0).surfaceSettings(COMPAT_SAFE).maskRatio)
    }
}
