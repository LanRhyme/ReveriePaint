/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class OpacityTargetTest {
    @Test
    fun `bucket and gradient use independent targets while drawing tools keep brush memory`() {
        assertEquals(OpacityTarget.FILL, OpacityTarget.forTool(Tool.FILL.id))
        assertEquals(OpacityTarget.GRADIENT, OpacityTarget.forTool(Tool.GRADIENT.id))
        for (tool in listOf(Tool.BRUSH, Tool.ERASER, Tool.SMUDGE, Tool.ENCLOSE_FILL)) {
            assertEquals(OpacityTarget.BRUSH, OpacityTarget.forTool(tool.id))
        }
    }

    @Test
    fun `slider boundaries match the respective tool panels`() {
        assertEquals(0.0, OpacityTarget.FILL.clamp(-1.0), 0.0)
        assertEquals(0.01, OpacityTarget.GRADIENT.clamp(0.0), 0.0)
        for (target in OpacityTarget.entries) {
            assertEquals(0.375, target.clamp(0.375), 0.0)
            assertEquals(1.0, target.clamp(1.2), 0.0)
            assertEquals(1.0, target.clamp(Double.NaN), 0.0)
            assertEquals(1.0, target.clamp(Double.NEGATIVE_INFINITY), 0.0)
        }
    }
}
