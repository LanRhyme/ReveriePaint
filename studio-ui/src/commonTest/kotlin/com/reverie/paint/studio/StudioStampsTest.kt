// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import kotlin.test.*

class StudioStampsTest {
    /** The shared library only stores the host's thumbnail. Android host tests need no graphics runtime. */
    private object Preview : ImageBitmap {
        override val width = 12
        override val height = 8
        override val hasAlpha = true
        override val config = ImageBitmapConfig.Argb8888
        override val colorSpace get() = ColorSpaces.Srgb
        override fun prepareToDraw() = error("Unexpected draw")
        override fun readPixels(
            buffer: IntArray, startX: Int, startY: Int, width: Int, height: Int, bufferOffset: Int, stride: Int,
        ) = error("Unexpected pixel read")
    }

    private val first = StudioStamp("one", "Fern", Preview, 120, 80)
    private val second = first.copy(id = "two", angle = -180f, spacing = 2f)
    private val stamps = StudioStamps()

    @Test fun restoreKeepsAValidIdentityAndIgnoresMalformedOrDuplicateItems() {
        val items = mutableListOf(
            first.copy(id = ""), first.copy(id = "bad\nkey"),
            first.copy(id = "x".repeat(StudioStamps.MAX_ID_LENGTH + 1)),
            first.copy(name = "   "), first.copy(name = "x".repeat(StudioStamps.MAX_NAME_LENGTH + 1)),
            first.copy(width = 0), first.copy(height = -1),
            first.copy(angle = Float.NaN), first.copy(angle = 181f),
            first.copy(spacing = .01f), first.copy(spacing = Float.POSITIVE_INFINITY),
            first.copy(scatter = Float.NaN), first.copy(scatter = -.001f), first.copy(scatter = 1.01f),
            first.copy(name = "  Fern "), first.copy(name = "Duplicate"), second,
        )
        stamps.restore(items, second.id)
        items.clear()
        assertEquals(listOf(first, second), stamps.items)
        assertEquals(second, stamps.current)
        assertFalse(stamps.select("missing"))
        assertEquals(second.id, stamps.selectedId)
        stamps.restore(listOf(first), second.id)
        assertNull(stamps.current)
        assertNull(stamps.selectedId)
        assertTrue(stamps.select(first.id))
        assertTrue(stamps.select(null))
        assertNull(stamps.current)
    }

    @Test fun editsAffectOnlyTheSelectedIdAndReuseTheMaskPreview() {
        stamps.restore(listOf(first, second), first.id)
        assertTrue(stamps.rename("  印章 🍁  "))
        assertTrue(stamps.setSpacing(.05f))
        assertTrue(stamps.setAngle(180f))
        assertSame(Preview, stamps.current?.preview)
        assertEquals(first.copy(name = "印章 🍁", spacing = .05f, angle = 180f), stamps.current)
        val saved = stamps.items
        assertFalse(stamps.rename(" "))
        assertFalse(stamps.rename("line\nbreak"))
        assertFalse(stamps.setSpacing(2.001f))
        assertFalse(stamps.setSpacing(Float.NaN))
        assertFalse(stamps.setAngle(-180.1f))
        assertFalse(stamps.setAngle(Float.POSITIVE_INFINITY))
        assertSame(saved, stamps.items)
        assertTrue(stamps.delete())
        assertNull(stamps.current)
        assertEquals(listOf(second), stamps.items)
        assertFalse(stamps.delete())
        assertFalse(stamps.rename("Other"))
        assertFalse(stamps.setSpacing(.5f))
        assertFalse(stamps.setAngle(10f))
    }

    @Test fun scatterIsPerStampAndItsResetPreservesTheOriginalMaskAndGeometry() {
        assertFalse(stamps.setScatter(.5f))
        assertFalse(stamps.setScatterBothAxes(false))
        stamps.restore(listOf(first, second), second.id)
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -.01f, 1.001f)) {
            assertFalse(stamps.setScatter(bad))
        }
        assertEquals(second, stamps.current)
        assertTrue(stamps.setScatter(1f))
        assertTrue(stamps.setScatterBothAxes(false))
        val changed = second.copy(scatter = 1f, scatterBothAxes = false)
        assertEquals(changed, stamps.current)
        assertTrue(stamps.select(first.id))
        assertEquals(first, stamps.current)
        assertFalse(stamps.restoreSettings(changed))
        assertTrue(stamps.select(second.id))
        assertEquals(changed, stamps.current)
        assertTrue(stamps.resetScatter())
        assertEquals(second, stamps.current)
        assertSame(Preview, stamps.current?.preview)
    }

    @Test fun workbenchRevertsOnlyTheOriginalStampAndLeavesTheSecondaryTipIndependent() {
        val state = StudioState()
        val original = first.copy(scatter = .28f, scatterBothAxes = false)
        val mask = RasterSurface(masking = true, scatter = .51f)
        state.rasterSurface = mask
        state.stamps.restore(listOf(original, second), original.id)
        val initial = BrushWorkbenchSnapshot(state)
        assertFalse(initial.changed(state))
        state.stamps.setScatterBothAxes(true)
        assertTrue(initial.changed(state))
        initial.revert(state)
        assertEquals(original, state.stamps.current)
        state.stamps.setScatter(0f)
        assertTrue(initial.changed(state))
        assertEquals(mask, state.rasterSurface)
        state.stamps.select(second.id)
        initial.revert(state)
        assertEquals(second, state.stamps.current)
        state.stamps.select(original.id)
        state.stamps.rename("Renamed")
        initial.revert(state)
        assertEquals(original.copy(name = "Renamed"), state.stamps.current)
        assertEquals(mask, state.rasterSurface)
        assertFalse(initial.changed(state))
    }

    @Test fun tipChangesRejectStaleEditsAndDoNotPromoteStandaloneMasksIntoPresets() {
        val original = StampPreset(24f, .5f, .75f, .13f, .35f, .1f)
        val tip = first.copy(preset = original)
        stamps.restore(listOf(tip, second), tip.id)
        assertFalse(stamps.editPreset(tip.id) { it.copy(sizeMinimum = Float.NaN) })
        assertFalse(stamps.editPreset(tip.id) { it.copy(variation = it.variation.copy(scatterCount = 17)) })
        assertEquals(tip, stamps.current)
        assertTrue(stamps.select(second.id))
        assertFalse(stamps.editPreset(tip.id) { it.copy(sizeMinimum = .7f) })
        assertFalse(stamps.editPreset(second.id) { original })
        assertEquals(listOf(tip, second), stamps.items)
    }

    @Test fun stampSurfacesFollowThePresetWhileOlderStampsAndTheEraserKeepIndependentDefaults() {
        val state = StudioState()
        val old = StampPreset(24f, .5f, .75f, .13f, .35f, .1f)
        val texture = RasterSurface(
            masking = true, maskTip = "fabric.png", texture = true, pattern = "paper.png", ratio = 1.5f,
        )
        val shared = RasterSurface(masking = true, fade = .42f)
        val fabric = first.copy(preset = old.copy(surface = texture))
        val pencil = second.copy(preset = old)
        state.presets.patterns = listOf("paper.png")
        state.presets.maskTips = listOf("fabric.png")
        state.rasterSurface = shared
        state.stamps.restore(listOf(fabric, pencil), first.id)
        val before = BrushWorkbenchSnapshot(state)
        assertEquals(texture, state.activeRasterSurface)
        state.activeRasterSurface = texture.copy(scatter = .34f)
        assertTrue(before.changed(state))
        state.chooseStamp(second.id)
        assertEquals(shared, state.activeRasterSurface)
        val local = shared.copy(fade = .24f)
        state.activeRasterSurface = local
        before.revert(state)
        assertEquals(local, state.activeRasterSurface)
        state.chooseStamp(first.id)
        assertEquals(.34f, state.activeRasterSurface.scatter)
        before.revert(state)
        assertEquals(texture, state.activeRasterSurface)
        state.activeRasterSurface = texture.copy(maskTip = "../bad.png")
        state.activeRasterSurface = texture.copy(ratio = Float.NaN)
        assertEquals(texture, state.activeRasterSurface)
        state.presets.maskTips = emptyList()
        assertEquals(texture.copy(maskTip = "", masking = false), state.activeRasterSurface)
        assertEquals(texture, state.stamps.current?.preset?.surface)
        state.presets.customMaskTips = mapOf("fabric.png" to "Fabric")
        assertEquals(texture, state.activeRasterSurface)
        state.tool = StudioTool.Eraser
        state.activeRasterSurface = RasterSurface(masking = true, shape = 1)
        state.chooseStamp(second.id)
        assertEquals(local, state.activeRasterSurface)
        assertEquals(1, state.eraser.surface.shape)
        state.chooseStamp(null)
        assertEquals(shared, state.activeRasterSurface)
    }

    @Test fun scatterResetOnlyClearsScatterAndWorkbenchRevertRestoresAllDynamics() {
        val original = StampPreset(24f, .5f, .75f, .13f, .35f, .1f)
        val tip = first.copy(preset = original)
        val state = StudioState()
        state.stamps.restore(listOf(tip, second), tip.id)
        val initial = BrushWorkbenchSnapshot(state)
        val pressure = StampVariation(roundnessMinimum = .25f, followDirection = true, sizeJitter = .1f)
        val multi = pressure.copy(scatterCount = 8, scatterPressure = true)
        assertTrue(state.stamps.editPreset(tip.id) { it.copy(flowMinimum = .2f, variation = multi) })
        assertTrue(initial.changed(state))
        state.stamps.setScatter(.8f)
        state.stamps.setScatterBothAxes(false)
        assertTrue(state.stamps.resetScatter())
        assertEquals(tip.copy(preset = original.copy(flowMinimum = .2f, variation = pressure)), state.stamps.current)
        initial.revert(state)
        assertEquals(listOf(tip, second), state.stamps.items)
        assertFalse(initial.changed(state))
    }

    @Test fun onlyTheFirstSixtyFourUniqueValidTipsCanBeRestored() {
        val incoming = List(70) { first.copy(id = "tip$it") }
        stamps.restore(incoming, "tip64")
        assertEquals(64, stamps.items.size)
        assertNull(stamps.selectedId)
        assertTrue(stamps.select("tip63"))
        assertEquals(incoming[63], stamps.current)
        stamps.restore(emptyList(), "tip63")
        assertNull(stamps.current)
        assertTrue(stamps.items.isEmpty())
    }
}
