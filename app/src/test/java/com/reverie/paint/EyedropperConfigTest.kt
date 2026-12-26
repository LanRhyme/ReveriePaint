/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint

import com.reverie.paint.model.EyedropperLoupeStyle
import com.reverie.paint.model.EyedropperOffsetDirection
import com.reverie.paint.model.PickerAfterAction
import com.reverie.paint.model.Tool
import com.reverie.paint.model.computeEyedropperOffsetXDp
import com.reverie.paint.model.computeEyedropperOffsetYDp
import com.reverie.paint.model.crosshairContrastMatrix
import com.reverie.paint.model.shouldUseDarkEyedropperCrosshair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EyedropperConfigTest {

    @Test
    fun `viewport contrast follows crosshair on both sides of the brightness threshold`() {
        val m = crosshairContrastMatrix()
        for (rgb in listOf(0x000000, 0xffffff, 0x7f7f7f, 0x808080, 0xff0000, 0x00ff00, 0x0000ff)) {
            val r = (rgb shr 16).toFloat()
            val g = (rgb shr 8 and 255).toFloat()
            val b = (rgb and 255).toFloat()
            val dark = shouldUseDarkEyedropperCrosshair(r / 255f, g / 255f, b / 255f, 1f)
            for (i in 0..10 step 5) {
                val result = m[i] * r + m[i + 1] * g + m[i + 2] * b + m[i + 3] * 255f + m[i + 4]
                assertEquals(if (dark) 0f else 255f, result.coerceIn(0f, 255f), 0.01f)
            }
        }
    }

    @Test
    fun `picker choice applies to toolbar and temporary picks alike`() {
        for (temporary in listOf(false, true)) {
            for (tool in listOf(Tool.ERASER, Tool.SMUDGE, Tool.BRUSH, Tool.FILL)) {
                assertEquals(Tool.BRUSH.id, PickerAfterAction.BRUSH.targetTool(tool.id, true, temporary))
                assertEquals(tool.id, PickerAfterAction.PREVIOUS.targetTool(tool.id, true, temporary))
                assertEquals(null, PickerAfterAction.CONTINUE.targetTool(tool.id, true, temporary))
            }
        }
    }

    @Test
    fun `cancelled picks restore only a temporary tool and never force brush`() {
        for (action in PickerAfterAction.entries) {
            assertEquals(null, action.targetTool(Tool.ERASER.id, sampled = false, temporary = false))
            assertEquals(Tool.ERASER.id, action.targetTool(Tool.ERASER.id, sampled = false, temporary = true))
        }
    }

    @Test
    fun `picker settings round trip and unset preferences preserve existing behaviour`() {
        for (action in PickerAfterAction.entries) assertEquals(action, PickerAfterAction.fromId(action.id))
        assertEquals(null, PickerAfterAction.fromId("unknown"))
        assertEquals(PickerAfterAction.CONTINUE, PickerAfterAction.defaultFor(temporary = false))
        assertEquals(PickerAfterAction.PREVIOUS, PickerAfterAction.defaultFor(temporary = true))
        for (previous in listOf("", Tool.PICKER.id)) {
            assertEquals(Tool.BRUSH.id, PickerAfterAction.PREVIOUS.targetTool(previous, true, false))
        }
    }

    @Test
    fun `loupe style defaults to centered and round trips all ids`() {
        assertEquals(EyedropperLoupeStyle.CENTERED, EyedropperLoupeStyle.fromId(null))
        assertEquals(EyedropperLoupeStyle.CENTERED, EyedropperLoupeStyle.fromId("unknown"))
        for (style in EyedropperLoupeStyle.entries) {
            assertEquals(style, EyedropperLoupeStyle.fromId(style.id))
        }
    }

    @Test
    fun `offset direction defaults to top and round trips all ids`() {
        assertEquals(EyedropperOffsetDirection.TOP, EyedropperOffsetDirection.fromId(null))
        assertEquals(EyedropperOffsetDirection.TOP, EyedropperOffsetDirection.fromId("unknown"))
        for (dir in EyedropperOffsetDirection.entries) {
            assertEquals(dir, EyedropperOffsetDirection.fromId(dir.id))
        }
    }

    @Test
    fun `offset direction migrates from legacy boolean when stored id absent`() {
        assertEquals(
            EyedropperOffsetDirection.TOP,
            EyedropperOffsetDirection.migrateFromLegacy(null, legacyOffsetEnabled = true),
        )
        assertEquals(
            EyedropperOffsetDirection.NONE,
            EyedropperOffsetDirection.migrateFromLegacy("", legacyOffsetEnabled = false),
        )
        assertEquals(
            EyedropperOffsetDirection.TOP_RIGHT,
            EyedropperOffsetDirection.migrateFromLegacy("top_right", legacyOffsetEnabled = false),
        )
    }

    @Test
    fun `canvas offset dp matches direction and loupe style`() {
        assertEquals(0f, computeEyedropperOffsetXDp(EyedropperOffsetDirection.NONE), 0.001f)
        assertEquals(0f, computeEyedropperOffsetYDp(EyedropperOffsetDirection.NONE, EyedropperLoupeStyle.CENTERED), 0.001f)

        assertEquals(0f, computeEyedropperOffsetXDp(EyedropperOffsetDirection.TOP), 0.001f)
        assertEquals(-64f, computeEyedropperOffsetYDp(EyedropperOffsetDirection.TOP, EyedropperLoupeStyle.CENTERED), 0.001f)
        assertEquals(-48f, computeEyedropperOffsetYDp(EyedropperOffsetDirection.TOP, EyedropperLoupeStyle.CLASSIC), 0.001f)

        assertEquals(-48f, computeEyedropperOffsetXDp(EyedropperOffsetDirection.TOP_LEFT), 0.001f)
        assertEquals(-48f, computeEyedropperOffsetYDp(EyedropperOffsetDirection.TOP_LEFT, EyedropperLoupeStyle.CENTERED), 0.001f)

        assertEquals(48f, computeEyedropperOffsetXDp(EyedropperOffsetDirection.TOP_RIGHT), 0.001f)
        assertEquals(-48f, computeEyedropperOffsetYDp(EyedropperOffsetDirection.TOP_RIGHT, EyedropperLoupeStyle.CLASSIC), 0.001f)
    }

    @Test
    fun `reference window offset dp uses compact distances`() {
        assertEquals(0f, computeEyedropperOffsetXDp(EyedropperOffsetDirection.TOP, isReference = true), 0.001f)
        assertEquals(-52f, computeEyedropperOffsetYDp(EyedropperOffsetDirection.TOP, EyedropperLoupeStyle.CENTERED, isReference = true), 0.001f)
        assertEquals(-36f, computeEyedropperOffsetYDp(EyedropperOffsetDirection.TOP, EyedropperLoupeStyle.CLASSIC, isReference = true), 0.001f)
        assertEquals(36f, computeEyedropperOffsetXDp(EyedropperOffsetDirection.TOP_RIGHT, isReference = true), 0.001f)
        assertEquals(-36f, computeEyedropperOffsetYDp(EyedropperOffsetDirection.TOP_RIGHT, EyedropperLoupeStyle.CENTERED, isReference = true), 0.001f)
    }

    @Test
    fun `crosshair contrast selects dark on light or transparent and white on dark`() {
        assertTrue(shouldUseDarkEyedropperCrosshair(1f, 1f, 1f, 1f))
        assertTrue(shouldUseDarkEyedropperCrosshair(1f, 0.95f, 0.2f, 1f))
        assertTrue(shouldUseDarkEyedropperCrosshair(0f, 0f, 0f, 0f))
        assertFalse(shouldUseDarkEyedropperCrosshair(0f, 0f, 0f, 1f))
        assertFalse(shouldUseDarkEyedropperCrosshair(0.05f, 0.1f, 0.5f, 1f))
    }
}
