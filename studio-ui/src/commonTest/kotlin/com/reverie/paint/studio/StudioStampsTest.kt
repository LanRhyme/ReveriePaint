// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import com.reverie.paint.model.BrushSizeLimits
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

    private val libraryStamp = first.copy(
        id = "Fern.kpp", preset = StampPreset(38f, .85f, .6f, .25f, .5f, 1f, surface = RasterSurface()),
    )

    private fun studio() = StudioState().apply {
        presets.raster.available = true
        presets.names = listOf(libraryStamp.id, "Ink.kpp")
    }

    @Test fun penTailKeepsItsOwnSizeWhileTheLimitedFactoryBrushRemainsSelected() {
        val state = studio()
        assertTrue(state.activateRasterPreset(libraryStamp))
        val limits = mapOf(libraryStamp.id to BrushSizeLimits(30.0, 50.0))
        state.presets.catalog = state.presets.catalog.copy(sizeLimits = limits)
        state.eraser.diameter = 152f
        state.restoreBrushDiameter(96f)
        assertEquals(50f, state.diameter)
        assertEquals(152f, state.diameterFor(StudioTool.Eraser))
        state.tool = StudioTool.Eraser
        assertEquals(50f, state.diameterFor(StudioTool.Brush))
        assertEquals(152f, state.diameter)
    }

    @Test fun stampEditorExposesOnlyAvailablePaintOperationsAndKeepsEraseIndependent() {
        val studio = studio()
        val all = LayerMode.entries.map { it.id }.toSet()
        val visible = brushBlendCategories(all).flatMap { it.entries }.map { it.id }
        assertEquals(all - "erase", visible.toSet())
        assertTrue(brushBlendCategories(null).flatMap { it.entries }.any { it.id == "behind" })
        val subset = listOf(LayerMode.Normal, LayerMode.Multiply, LayerMode.Erase)
        studio.layerBlendModes = subset
        val ids = subset.map { it.id }.toSet()
        assertEquals(ids - "erase", brushBlendCategories(ids).flatMap { it.entries }.map { it.id }.toSet())
        assertTrue(studio.activateRasterPreset(libraryStamp))
        val id = libraryStamp.id
        studio.changeStampComposite(id, "multiply")
        for (bad in listOf("unknown", "screen", "erase", "copy")) studio.changeStampComposite(id, bad)
        studio.changeStampComposite("Ink.kpp", "normal")
        studio.changeStampEraser("Ink.kpp", true)
        assertFalse(studio.brushEraseMode)
        assertEquals(LayerMode.Multiply, studio.stamps.current?.preset?.composite)
        studio.changeStampEraser(id, true)
        assertTrue(studio.brushEraseMode)
        studio.toggleBrushEraseMode()
        assertFalse(studio.brushEraseMode)
        assertTrue(studio.stamps.current?.preset?.eraser == true)
        val opened = BrushWorkbenchSnapshot(studio)
        studio.changeStampEraser(id, false)
        studio.changeStampComposite(id, "normal")
        assertTrue(opened.changed(studio))
        assertFalse(studio.presets.raster.edits.containsKey(id))
        opened.revert(studio)
        assertFalse(studio.brushEraseMode)
        assertEquals(LayerMode.Multiply, studio.stamps.current?.preset?.composite)
        studio.tool = StudioTool.Brush
        assertTrue(studio.brushEraseMode)
        studio.tool = StudioTool.Eraser
        studio.changeStampEraser(id, false)
        studio.changeStampComposite(id, "normal")
        assertFalse(studio.brushEraseMode)
        studio.tool = StudioTool.Brush
        assertTrue(studio.brushEraseMode)
        assertEquals(LayerMode.Multiply, studio.stamps.current?.preset?.composite)
    }

    @Test fun fullCustomLibraryAndFactoryShareTheEditorWithoutSharingOwnership() {
        val state = studio()
        val all = List(StudioStamps.MAX_STAMPS) { first.copy(id = "item-$it") }
        state.stamps.restore(all, all.first().id)
        assertTrue(state.activateRasterPreset(libraryStamp))
        assertNull(state.activePreset)
        assertNull(state.stamps.custom)
        assertSame(libraryStamp, state.stamps.current)
        assertEquals(libraryStamp.id, state.sliderBrushId)
        assertEquals(38f, state.diameter)
        assertFalse(state.stamps.rename("Changed"))
        assertFalse(state.stamps.delete())
        assertTrue(state.stamps.setSpacing(.48f))
        state.rotateBrushTip(45f)
        state.diameter = 80f
        state.opacity = .75f
        state.brushFlow = .35f
        val surface = RasterSurface(masking = true, shape = 1)
        state.activeRasterSurface = surface
        val current = assertNotNull(state.stamps.current)
        assertEquals(45f, current.angle)
        assertSame(Preview, current.preview)
        assertEquals(.48f, current.spacing)
        assertEquals(surface, current.preset?.surface)
        assertFalse(state.activateRasterPreset(libraryStamp.copy(id = "Missing.kpp")))
        assertFalse(state.activateRasterPreset(libraryStamp.copy(width = 0)))
        assertFalse(state.activateRasterPreset(libraryStamp.copy(height = 513)))
        assertFalse(state.activateRasterPreset(libraryStamp.copy(name = "")))
        assertSame(current, state.stamps.current)
        state.chooseStamp(all.last().id)
        assertSame(all.last(), state.stamps.current)
        assertNull(state.libraryBrushId)
        assertEquals(all, state.stamps.items)
        state.diameter = 10f
        assertTrue(state.activateRasterPreset(libraryStamp))
        assertEquals(current, state.stamps.current)
        assertEquals(80f, state.diameter)
        assertEquals(.75f, state.opacity)
        assertEquals(.35f, state.brushFlow)
        state.chooseQuickBrush(BrushTip.Pencil)
        assertNull(state.stamps.current)
        assertNull(state.libraryBrushId)
        assertNull(state.sliderBrushId)
        assertEquals(all, state.stamps.items)
    }

    @Test fun duplicateRenameResetAndDeleteAffectOnlyTheChosenLibraryEntry() {
        val state = studio()
        val manager = StudioBrushLibrary(state)
        val library = state.presets
        val source = libraryStamp.id
        library.select = { id ->
            assertTrue(state.activateRasterPreset(libraryStamp.copy(id = id, name = library.catalog.displayName(id))))
        }
        library.select(source)
        assertTrue(state.stamps.setScatter(.25f))
        state.brushFlow = .23f
        assertTrue(manager.duplicateCurrent(source, " copy", "Painter"))
        val duplicate = assertNotNull(state.libraryBrushId)
        assertNotEquals(source, duplicate)
        assertEquals("Fern copy", state.stamps.current?.name)
        assertEquals(.25f, state.stamps.current?.scatter)
        assertTrue(manager.rename(duplicate, "Another fern"))
        assertTrue(state.stamps.setScatter(.5f))
        assertTrue(state.presetModified(duplicate))
        state.brushFlow = .4f
        manager.reset(duplicate)
        assertEquals("Another fern", state.stamps.current?.name)
        assertEquals(0f, state.stamps.current?.scatter)
        assertEquals(.6f, state.brushFlow)
        assertFalse(state.presetModified(duplicate))
        assertTrue(state.presetModified(source))
        manager.delete(setOf(duplicate))
        assertEquals(source, state.libraryBrushId)
        assertEquals(.25f, state.stamps.current?.scatter)
        assertEquals(.23f, state.brushFlow)
        assertFalse(duplicate in library.catalog.copies)
        assertFalse(duplicate in library.raster.edits)
        assertTrue(state.stamps.items.isEmpty())
    }

    @Test fun presetShortcutsCycleFromCustomTipsIntoFactoryBrushesAndBack() {
        val state = studio()
        state.stamps.restore(listOf(first), first.id)
        val order = mutableListOf<String>()
        state.presets.select = { id ->
            order += id
            assertTrue(state.activateRasterPreset(libraryStamp.copy(id = id)))
        }
        repeat(3) { state.stepBrushPreset(1) }
        assertEquals(state.presets.names, order)
        assertNull(state.stamps.current)
        assertEquals(state.brushTips.first(), state.tip)
        repeat(3) { state.stepBrushPreset(-1) }
        assertEquals(state.presets.names + state.presets.names.reversed(), order)
        assertSame(first, state.stamps.current)
    }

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

    @Test fun stampColorDefaultsAreNeutralAndEveryAmountMustBeFiniteAndNormalized() {
        val base = StampPreset(24f, .5f, .75f, .13f, .35f, .1f)
        assertEquals(StampColor.None, base.variation.color)
        assertTrue(StampColor.None.valid)
        assertTrue(StampColor(1f, 1f, 1f, 1f, pressureMix = true).valid)
        val state = StudioState()
        val tip = first.copy(preset = base)
        for (bad in listOf(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, -.01f, 1.001f)) {
            for (color in listOf(
                StampColor(hueJitter = bad), StampColor(satJitter = bad),
                StampColor(valJitter = bad), StampColor(secondaryMix = bad),
            )) {
                val damaged = base.copy(variation = StampVariation(color = color))
                assertFalse(color.valid)
                assertFalse(damaged.valid)
                state.stamps.restore(listOf(first.copy(preset = damaged), tip), tip.id)
                assertEquals(listOf(tip), state.stamps.items)
                assertFalse(state.editStampColor(tip.id) { color })
                assertEquals(tip, state.stamps.current)
            }
        }
    }

    @Test fun curveBrushEditsTargetOnlyTheSelectedPathAndKeepUnusedControlsHidden() {
        val base = StampPreset(4f, .5f, .75f, .13f, .35f, .1f)
        val path = first.copy(preset = base.copy(curveBrush = StampCurveBrush()))
        val other = second.copy(preset = base.copy(curveBrush = StampCurveBrush(history = 10)))
        val state = StudioState()
        state.stamps.restore(listOf(path, other), path.id)
        state.chooseStamp(path.id)
        assertFalse(state.editStampColor(path.id) { error("Path colors are fixed") })
        assertFalse(state.stamps.setScatter(.45f))
        assertFalse(state.stamps.setScatterBothAxes(false))
        assertFalse(StudioTab.COLOR in null.editorTabs(path.preset))
        assertTrue(StudioTab.COLOR in null.editorTabs(base))
        for (bad in listOf(
            StampCurveBrush(1), StampCurveBrush(301), StampCurveBrush(curvesOpacity = Float.NaN),
            StampCurveBrush(widthScale = -1f), StampCurveBrush(opacityScale = 1.1f),
        )) assertFalse(state.editStampCurveBrush(path.id) { bad })
        assertEquals(path, state.stamps.current)
        state.chooseStamp(other.id)
        assertFalse(state.editStampCurveBrush(path.id) { error("Stale dialog") })
        assertTrue(state.editStampCurveBrush(other.id) { copy(makeConnection = true) })
        assertEquals(StampCurveBrush(10, true), state.stamps.current?.preset?.curveBrush)
    }

    @Test fun hatchingEditsRejectStaleDialogResultsAndInvalidOptions() {
        val base = StampPreset(24f, .5f, .75f, .13f, .35f, .1f)
        val firstGrid = first.copy(preset = base.copy(hatching = StampHatching()))
        val nextGrid = second.copy(preset = base.copy(hatching = StampHatching(angle = 45f)))
        val state = StudioState()
        state.stamps.restore(listOf(firstGrid, nextGrid), firstGrid.id)
        state.chooseStamp(firstGrid.id)
        assertFalse(state.editStampColor(firstGrid.id) { error("Hatching supplies its own colors") })
        for (bad in listOf(
            StampHatching(angle = -91f), StampHatching(thickness = Float.NaN), StampHatching(originY = 301f),
            StampHatching(separation = 0f), StampHatching(intervals = 8), StampHatching(thicknessScale = -.5f),
        )) assertFalse(state.editStampHatching(firstGrid.id) { bad })
        assertEquals(firstGrid, state.stamps.current)
        state.chooseStamp(nextGrid.id)
        assertFalse(state.editStampHatching(firstGrid.id) { error("Stale callback") })
        assertEquals(nextGrid, state.stamps.current)
        state.tool = StudioTool.Eraser
        assertFalse(state.editStampHatching(nextGrid.id) { error("Eraser active") })
    }

    @Test fun resettingSketchGeometryDoesNotReplaceColorConnectionOrImportedSensorStrengths() {
        val base = StampSketch(widthScale = .3f, densityScale = .85f, offsetScale = .6f)
        val changed = base.copy(
            lineWidth = 82, probability = .04f, offset = 1.4f, simpleMode = true, antiAliasing = true,
            makeConnection = false, magnetify = false, distanceDensity = false, randomRGB = true,
            randomOpacity = true, distanceOpacity = true,
        )
        val geometry = changed.resetSection(StudioTab.TIP)
        val color = base.copy(randomRGB = true, randomOpacity = true, distanceOpacity = true)
        assertEquals(color.copy(makeConnection = false, magnetify = false, distanceDensity = false), geometry)
        assertEquals(color, geometry.resetSection(StudioTab.STROKE))
        assertEquals(base, color.resetSection(StudioTab.COLOR))
        assertEquals(changed, changed.resetSection(StudioTab.DYNAMICS))
    }

    @Test fun sketchSettingsAreTransactionalAndCannotOverwriteAnotherBrush() {
        val base = StampPreset(24f, .5f, .75f, .13f, .35f, .1f)
        val original = first.copy(preset = base.copy(sketch = StampSketch()))
        val alternate = second.copy(preset = base)
        val state = StudioState()
        state.stamps.restore(listOf(original, alternate), original.id)
        state.chooseStamp(original.id)
        assertFalse(state.editStampColor(original.id) { error("Sketch supplies the color") })
        for (invalid in listOf(
            StampSketch(0), StampSketch(101), StampSketch(probability = Float.NaN), StampSketch(offset = 2.1f),
            StampSketch(widthScale = -1f), StampSketch(densityScale = 2f), StampSketch(offsetScale = Float.NaN),
        )) assertFalse(state.editStampSketch(original.id) { invalid })
        assertEquals(original, state.stamps.current)
        val initial = BrushWorkbenchSnapshot(state)
        assertTrue(state.editStampSketch(original.id) { copy(offset = 1.75f, lineWidth = 9) })
        assertTrue(initial.changed(state))
        state.chooseStamp(alternate.id)
        assertFalse(state.editStampSketch(alternate.id) { error("Plain brush") })
        assertFalse(state.editStampSketch(original.id) { error("Stale callback") })
        state.chooseStamp(original.id)
        state.tool = StudioTool.Eraser
        assertFalse(state.editStampSketch(original.id) { error("Eraser") })
        assertEquals(StampSketch(9, offset = 1.75f), state.stamps.current?.preset?.sketch)
    }

    @Test fun normalEditsRejectStaleSourcesAndCannotOverrideNonNormalBrushes() {
        val base = StampPreset(24f, .5f, .75f, .13f, .35f, .1f)
        val original = first.copy(preset = base.copy(tangent = StampTangent()))
        val alternate = second.copy(preset = base)
        val state = StudioState()
        state.stamps.restore(listOf(original, alternate), original.id)
        state.chooseStamp(original.id)
        assertFalse(state.editStampColor(original.id) { error("Unexpected color edit") })
        assertFalse(state.editStampTangent(original.id) { copy(blue = 6) })
        assertFalse(state.editStampTangent(original.id) { copy(mix = Float.NaN) })
        assertEquals(original, state.stamps.current)
        val initial = BrushWorkbenchSnapshot(state)
        assertTrue(state.editStampTangent(original.id) { copy(green = 5) })
        assertTrue(initial.changed(state))
        state.chooseStamp(alternate.id)
        assertFalse(state.editStampTangent(alternate.id) { StampTangent() })
        assertFalse(state.editStampTangent(original.id) { error("Stale callback") })
        assertEquals(alternate, state.stamps.current)
        state.chooseStamp(original.id)
        state.tool = StudioTool.Eraser
        assertFalse(state.editStampTangent(original.id) { copy(red = 1) })
        assertEquals(StampTangent(green = 5), state.stamps.current?.preset?.tangent)
    }

    @Test fun colorEditsRespectTheSelectedTipAndCanBeResetWithoutAffectingOtherDynamics() {
        val color = StampColor(.11f, .22f, .33f, .44f, pressureMix = true)
        val variation = StampVariation(sizeJitter = .18f, scatterCount = 5, followDirection = true, color = color)
        val preset = StampPreset(24f, .5f, .75f, .13f, .35f, .1f, variation, RasterSurface(fade = .6f))
        val original = first.copy(preset = preset)
        val alternate = second.copy(preset = preset.copy(variation = StampVariation.None))
        val mask = first.copy(id = "mask")
        val state = StudioState()
        state.stamps.restore(listOf(original, alternate, mask), original.id)
        state.chooseStamp(original.id)
        val initial = BrushWorkbenchSnapshot(state)
        assertTrue(state.editStampColor(original.id) { copy(secondaryMix = .67f) })
        assertTrue(initial.changed(state))
        assertTrue(state.editStampColor(original.id) { StampColor.None })
        assertEquals(preset.copy(variation = variation.copy(color = StampColor.None)), state.stamps.current?.preset)
        state.chooseStamp(alternate.id)
        assertFalse(state.editStampColor(original.id) { color })
        initial.revert(state)
        assertEquals(alternate, state.stamps.current)
        state.tool = StudioTool.Eraser
        assertFalse(state.editStampColor(alternate.id) { color })
        state.chooseStamp(mask.id)
        assertFalse(state.editStampColor(mask.id) { color })
        state.chooseStamp(original.id)
        initial.revert(state)
        assertFalse(initial.changed(state))
        assertEquals(listOf(original, alternate, mask), state.stamps.items)
        assertTrue(state.stamps.resetScatter())
        assertEquals(color, state.stamps.current?.preset?.variation?.color)
    }

    @Test fun onlyAnImportedPresetAddsPortableDynamicsAndColorTabs() {
        val builtin: StudioPreset? = null
        val basic = listOf(StudioTab.GENERAL, StudioTab.TIP, StudioTab.STROKE)
        assertEquals(basic, builtin.editorTabs())
        assertEquals(basic, builtin.editorTabs(first.preset))
        val stamp = StampPreset(24f, .5f, .75f, .13f, .35f, .1f)
        assertEquals(basic + listOf(StudioTab.DYNAMICS, StudioTab.COLOR), builtin.editorTabs(stamp))
        val native = StudioPreset("native.kpp", 1f, 0f, .25f)
        assertEquals(native.editorTabs(), native.editorTabs(stamp))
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
