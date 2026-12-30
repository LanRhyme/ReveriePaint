// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GuideMode
import com.reverie.paint.studio.home.CursorPreferences
import kotlin.test.*

class StudioBrushCursorRenderTest {
    private val state = StudioState().apply {
        document = document.copy(width = 128, height = 128)
        viewport.resize(128, 128, 128, 128, fitToEdges = true)
        diameter = 40f
    }
    private val cursor = StudioBrushCursor().apply { moveTo(Offset(64.5f, 64.5f), state.viewport, down = true) }

    private fun render(style: Int, density: Float = 2f, scale: Float = state.viewport.scale): PixelMap {
        val image = ImageBitmap(128, 128)
        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, Canvas(image), Size(128f, 128f)) {
            drawBrushCursor(state, cursor, CursorPreferences(style = style), scale)
        }
        return image.toPixelMap()
    }

    @Test fun cyclingAndRotatingCustomStampsUpdatesTheCursorAndKeepsOtherTipsIntact() {
        val first = StudioStamp("a", "Nib", ImageBitmap(4, 2), 4, 2)
        val second = first.copy(id = "b", name = "Bar", angle = 30f)
        state.stamps.restore(listOf(first, second), null)
        fun press(action: InkAction) = state.activate(action) { fail() }
        press(InkAction.PreviousPreset)
        assertEquals(second, state.stamps.current)
        press(InkAction.PreviousPreset)
        assertEquals("Nib", state.actions.argument)
        assertTrue(render(0)[76, 64].alpha > .7f)
        repeat(6) { press(InkAction.RotateTipLeft) }
        assertEquals(-90f, state.stamps.current?.angle)
        assertTrue(render(0)[64, 50].alpha > .7f)
        press(InkAction.NextPreset)
        assertEquals(second, state.stamps.current)
        press(InkAction.NextPreset)
        assertNull(state.stamps.current)
        assertEquals(BrushTip.Round, state.tip)
        repeat(2) { press(InkAction.PreviousPreset) }
        assertEquals(-90f, state.stamps.current?.angle)
        press(InkAction.ResetTipAngle)
        assertEquals(first, state.stamps.current)
    }

    @Test fun ringHasAnInwardTickAtTheStampAngleAndASeparateOuterShadow() {
        val stamp = StudioStamp("test", "Stamp", ImageBitmap(2, 2), 2, 2, angle = -90f)
        state.stamps.restore(listOf(stamp), stamp.id)
        val up = render(0)
        assertTrue(up[64, 50].alpha > .7f)
        assertEquals(0f, up[78, 64].alpha)
        assertTrue(up[84, 64].red > .7f)
        assertTrue(up[86, 64].alpha in .1f.. .6f)
        assertTrue(up[86, 64].red < .1f)
        state.viewport.rotateQuarter(clockwise = true)
        val right = render(0)
        assertTrue(right[76, 64].alpha > .7f)
        assertEquals(0f, right[64, 50].alpha)
        // At 1x the 5 dp tick ends at x=78.7, so x=78 can be partially covered.
        val normal = render(0, density = 1f)
        assertEquals(0f, normal[76, 64].alpha)
        assertTrue(normal[81, 64].alpha > .5f)
    }

    @Test fun crosshairRotatesAndTheCombinedStyleHasShorterArmsAndNoTick() {
        val full = render(1)
        assertTrue(full[76, 64].alpha > .7f)
        assertEquals(0f, full[76, 66].alpha)
        val combined = render(5)
        assertTrue(combined[72, 64].alpha > .7f)
        assertEquals(0f, combined[76, 64].alpha)
        assertTrue(combined[84, 64].alpha > .7f)
        state.activePreset = StudioPreset("test.kpp", 1f, 45f, .1f)
        val rotated = render(1)
        assertTrue(rotated[72, 72].alpha > .7f)
        assertEquals(0f, rotated[76, 64].alpha)
        assertTrue(render(5)[69, 69].alpha > .7f)
    }

    @Test fun outlineKeepsTheStampHoleAndRotatesWithoutRetracingOrUsingTheThumbnail() {
        val coverage = ByteArray(32) { i -> if (i / 8 in 1..2 && i % 8 in 3..4) 0 else -1 }
        var traces = 0
        val stamp = StudioStamp("ring", "Ring", ImageBitmap(1, 1), 8, 4, outline = lazy {
            traces++
            com.reverie.paint.model.BrushTipOutline.trace(8, 4, coverage)
        })
        state.stamps.restore(listOf(stamp), stamp.id)
        render(5)
        assertEquals(0, traces)
        val wide = render(6)
        assertEquals(0f, wide[64, 64].alpha)
        assertTrue(wide[69, 64].alpha > .4f)
        assertTrue(wide[84, 64].alpha > .4f)
        assertEquals(0f, wide[84, 64].red)
        assertEquals(0f, wide[64, 84].alpha)
        state.stamps.restore(listOf(stamp.copy(angle = 90f)), stamp.id)
        val tall = render(6)
        assertTrue(tall[64, 84].alpha > .4f)
        assertEquals(0f, tall[84, 64].alpha)
        state.diameter = 24f
        assertTrue(render(6)[64, 76].alpha > .4f)
        assertEquals(1, traces)
    }

    @Test fun outlineUsesTheDiagonalNibAndFallsBackToASingleDarkCircleForUnavailableContours() {
        state.tip = BrushTip.Calligraphy
        state.diameter = 40f
        val nib = render(6)
        assertTrue(nib[78, 50].alpha > .2f)
        assertEquals(0f, nib[78, 78].alpha)
        val stamp = StudioStamp("empty", "Empty", ImageBitmap(2, 2), 2, 2, outline = lazy { emptyList() })
        state.stamps.restore(listOf(stamp), stamp.id)
        val fallback = render(6)
        assertTrue(fallback[84, 64].alpha > .4f)
        assertEquals(0f, fallback[84, 64].red)
        assertEquals(0f, fallback[64, 64].alpha)
    }

    @Test fun preciseDotIsHollowAndHiddenAndSystemModesDoNotDraw() {
        val dot = render(2)
        assertEquals(0f, dot[64, 64].alpha)
        assertTrue(dot[68, 64].red > .7f)
        assertTrue(dot[70, 64].alpha in .3f.. .6f)
        for (style in listOf(3, 4)) {
            val pixels = render(style)
            assertTrue((0 until 128).all { pixels[it, 64].alpha == 0f })
        }
    }

    @Test fun vectorTrimIgnoresZoomAndPressureWhileWidthAndEraseUseTheActiveDiameter() {
        val layer = StudioLayer(21, "Lines", true, false, 255, node = LayerNode(LayerKind.Vector))
        state.document = state.document.copy(layers = listOf(layer), active = 0)
        state.tip = BrushTip.Calligraphy
        state.diameter = 64f
        cursor.touching = true
        cursor.pressure = .05f
        state.vectorInkMode = StudioVectorInkMode.Trim
        for (scale in listOf(.5f, 1f, 2f)) {
            val trim = render(6, scale = scale)
            assertTrue(trim[84, 64].alpha > .7f && trim[64, 44].alpha > .7f)
            assertEquals(0f, trim[96, 64].alpha)
        }
        assertTrue(render(0, density = 1f)[74, 64].alpha > .5f)
        for (style in listOf(3, 4)) assertEquals(0f, render(style)[84, 64].alpha)
        state.toggleBrushEraseMode()
        assertTrue(render(0)[96, 64].alpha > .7f)
        state.tool = StudioTool.Eraser
        state.diameter = 48f
        assertTrue(render(0)[88, 64].alpha > .7f)
        state.tool = StudioTool.Brush
        state.vectorInkMode = StudioVectorInkMode.Widen
        assertTrue(render(5, scale = .5f)[80, 64].alpha > .7f)
    }

    @Test fun vectorInkDoesNotPromiseMirrorCopiesButItsMaskStillHasThem() {
        val vector = LayerNode(LayerKind.Vector, maskEnabled = true)
        val layer = StudioLayer(21, "Lines", true, false, 255, node = vector)
        state.document = state.document.copy(layers = listOf(layer), active = 0)
        cursor.moveTo(Offset(32.5f, 64.5f), state.viewport, down = true)
        state.guides = StudioGuides(DrawingGuideConfig(mode = GuideMode.SYMMETRY, assistedDrawing = true))
        assertEquals(0f, render(1)[115, 64].alpha)
        state.document = state.document.copy(layers = listOf(layer.copy(node = vector.copy(maskSelected = true))))
        assertTrue(render(1)[115, 64].alpha > .7f)
    }

    @Test fun assistedSymmetryAddsAnUntickedRingEvenForTheCrosshair() {
        cursor.moveTo(Offset(32.5f, 64.5f), state.viewport, down = true)
        state.guides = StudioGuides(DrawingGuideConfig(mode = GuideMode.SYMMETRY))
        assertEquals(0f, render(1)[115, 64].alpha)
        state.guides = StudioGuides(state.guides.config.copy(assistedDrawing = true))
        val mirror = render(1)
        assertTrue(mirror[115, 64].alpha > .7f)
        assertEquals(0f, mirror[109, 64].alpha)
        assertEquals(0f, mirror[95, 64].alpha)
    }
}
