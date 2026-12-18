/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core.brushstore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperimentTextureTest {
    @Test fun `lasso texture settings survive a preset round trip without changing the fill engine`() {
        val xml = """
            <Preset name="Shape_fill" paintopid="experimentbrush">
                <param type="string" name="paintop"><![CDATA[experimentbrush]]></param>
                <param type="string" name="Experiment/hardEdge"><![CDATA[true]]></param>
            </Preset>
        """.trimIndent()
        val base = PresetPropertyMap.readParams(xml)
        assertFalse(base.textureEnabled)
        val controls = mapOf(
            ControlId.TEXTURE_ENABLED to true,
            ControlId.TEXTURE_PATTERN to "03_default-paper.png",
            ControlId.TEXTURE_SCALE to 2.0,
            ControlId.TEXTURE_STRENGTH to 0.4,
            ControlId.TEXTURE_INVERT to true,
        )
        val params = PresetPropertyMap.applyToParams(base, controls)
        val result = PresetPropertyMap.applyToXml(xml, controls, params)
        val restored = PresetPropertyMap.readParams(result)
        assertEquals(PaintOpIds.EXPERIMENT, restored.paintOpId)
        assertTrue(KppXml.getBool(result, "Experiment/hardEdge", false))
        assertTrue(restored.textureEnabled)
        assertTrue(restored.textureInvert)
        assertEquals("03_default-paper.png", restored.texturePattern)
        assertEquals(2.0, restored.textureScale, 1e-6)
        assertEquals(0.4, restored.textureStrength, 1e-6)
    }
}
