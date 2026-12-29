// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.studio.*
import java.io.IOException
import java.util.Properties
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopBrushSnapshotTest {
    private val root = createTempDirectory("brush-snapshot-").toFile()
    private val file = root.resolve("settings.properties")
    private val first = RasterSurface(texture = true, pattern = "paper.png", masking = true, maskTip = "ring.png")

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun reopen(prefs: DesktopPreferences = DesktopPreferences(root)) = StudioState().also(prefs::restore)

    @Test fun portableAssetsCanBeReplacedAndClearedBeforeExitWithoutSkippingSetup() {
        val prefs = DesktopPreferences(root)
        val state = reopen(prefs)
        state.rasterSurface = first
        val snapshot = prefs.captureBrush(state)
        val second = first.copy(pattern = "grain.png", maskTip = "dots.gih")
        state.rasterSurface = second
        prefs.saveBrush(snapshot)

        val next = DesktopPreferences(root)
        val restored = reopen(next)
        assertEquals(first, restored.rasterSurface)
        assertFalse(next.workspaceSetupCompleted)
        assertFalse(restored.onboarding.completed)
        assertTrue(next.initialBrushPending)
        prefs.saveBrush(prefs.captureBrush(state))
        assertEquals(second, reopen().rasterSurface)
        state.rasterSurface = RasterSurface()
        prefs.saveBrush(prefs.captureBrush(state))
        assertEquals(RasterSurface(), reopen().rasterSurface)
    }

    @Test fun legacyBrushSettingsAndInvalidValuesNeverSeedTheEraser() {
        file.writeText(
            "version=1\ntool=Eraser\ndiameter=14\nopacity=0.7\nportable_brush_flow=0.4\n" +
                "surface_texture=true\nsurface_pattern=paper.png\nsurface_masking=true\nsurface_mask_tip=ring.png\n",
        )
        fun checkDefaults() {
            val state = reopen()
            assertEquals(StudioTool.Eraser, state.tool)
            assertEquals("paper.png", state.rasterSurface.pattern)
            assertEquals("ring.png", state.rasterSurface.maskTip)
            assertEquals(48f, state.eraser.diameter)
            assertEquals(1f, state.eraser.opacity)
            assertEquals(1f, state.eraser.flow)
            assertEquals(RasterSurface(), state.eraser.surface)
            assertEquals(BrushGroupIds.ERASER, state.eraser.category)
            assertNull(state.eraser.presetId)
        }
        checkDefaults()
        file.appendText(
            "eraser_diameter=NaN\neraser_opacity=-1\neraser_flow=2\neraser_surface_scale=Infinity\n" +
                "eraser_category=\neraser_preset=bad.png\n",
        )
        checkDefaults()
    }

    @Test fun savingTheBuiltinEraserKeepsTheBrushAndImportedAssetsIndependent() {
        val prefs = DesktopPreferences(root)
        val state = reopen(prefs)
        val stamp = ImportedTip("铅笔", 3, 1, byteArrayOf(0, 0x7f, -1), .35f, 25f)
        assertTrue(prefs.stampStore.install(state.stamps, StampImport.prepare(listOf(stamp))))
        val id = assertNotNull(state.stamps.selectedId)
        state.restoreBrushDiameter(17f)
        state.brushOpacity = .7f
        state.portableBrushFlow = .4f
        state.rasterSurface = first
        state.tool = StudioTool.Eraser
        state.eraserUseBuiltin()
        state.diameter = 73f
        state.opacity = .55f
        state.brushFlow = .25f
        val surface = first.copy(pattern = "织布.png", maskTip = "dots.gih", flipX = true, scatter = .3f)
        state.activeRasterSurface = surface
        prefs.save(state)

        val restored = reopen()
        assertEquals(StudioTool.Eraser, restored.tool)
        assertEquals("", restored.eraser.presetId)
        assertEquals(73f, restored.requestedDiameter)
        assertEquals(.55f, restored.opacity)
        assertEquals(.25f, restored.brushFlow)
        assertEquals(surface, restored.activeRasterSurface)
        restored.tool = StudioTool.Brush
        assertEquals(17f, restored.requestedDiameter)
        assertEquals(.7f, restored.opacity)
        assertEquals(.4f, restored.brushFlow)
        assertEquals(first, restored.activeRasterSurface)
        assertEquals(id, restored.stamps.selectedId)
    }

    @Test fun eraserPresetAndBuiltinSurfaceAreCapturedBeforeSwitchingTools() {
        val prefs = DesktopPreferences(root)
        val state = reopen(prefs)
        val settings = StudioPresetSettings(StudioPreset("chalk.kpp", .8f, 5f, .3f), 36f, .7f)
        state.tool = StudioTool.Eraser
        state.eraser.surface = first
        state.eraser.category = "chalk"
        state.eraserUsePreset(settings.preset, settings)
        state.brushFlow = .5f
        val snapshot = prefs.captureBrush(state)
        state.eraserUseBuiltin()
        state.eraser.surface = RasterSurface()
        state.eraser.category = BrushGroupIds.ERASER
        state.tool = StudioTool.Brush
        prefs.saveBrush(snapshot)

        val restored = reopen()
        assertNull(restored.presets.active)
        assertEquals(settings.filename, restored.eraser.presetId)
        assertNull(restored.presets.edits[settings.filename])
        assertEquals(
            StudioPresetParameters(36f, .7f, .5f),
            restored.presets.parameters[StudioPresetKey(StudioTool.Eraser, settings.filename)],
        )
        assertEquals("chalk", restored.eraser.category)
        assertEquals(first, restored.eraser.surface)
        assertEquals(RasterSurface(), restored.rasterSurface)
    }

    @Test fun aSharedDynamicsEditKeepsFactorySlidersWhileEraserChangesStayLocalToTheTool() {
        val prefs = DesktopPreferences(root)
        val state = reopen(prefs)
        val id = "blend.kpp"
        val key = StudioPresetKey(StudioTool.Eraser, id)
        val base = StudioPreset(id, .8f, 0f, .2f, PresetDynamics.restore("mask=-1\n@Engine=colorsmudge"))
        val defaults = StudioPresetSettings(base, 39f, .6f)
        val edited = base.copy(
            dynamics = PresetDynamics.restore("mask=-1\n@Engine=colorsmudge\n@Texture=1\n@Pattern=paper.png"),
        )
        state.tool = StudioTool.Eraser
        state.eraserUsePreset(edited, defaults)
        state.diameter = 21f
        state.opacity = .47f
        state.brushFlow = .25f
        val snapshot = prefs.captureBrush(state)
        assertNull(state.presets.edits[id])
        assertNull(state.presets.parameters[key])
        state.brushFlow = .97f
        state.eraserUseBuiltin()
        prefs.saveBrush(snapshot)

        val restored = reopen()
        val shared = assertNotNull(restored.presets.edits[id])
        assertEquals(defaults.copy(preset = edited), shared)
        assertEquals(mapOf(key to StudioPresetParameters(21f, .47f, .25f)), restored.presets.parameters.toMap())
        restored.brushUsePreset(shared.preset, defaults)
        restored.smudgeUsePreset(id, shared.preset, defaults)
        restored.eraserUsePreset(shared.preset, defaults)
        assertEquals(shared.preset, restored.presets.active)
        assertEquals(defaults.size, restored.requestedBrushDiameter)
        assertEquals(defaults.opacity, restored.brushOpacity)
        assertEquals(shared, restored.smudgeSettings)
        assertEquals(StudioPresetSettings(edited.copy(flow = .25f), 21f, .47f), restored.eraser.settings)
    }

    @Test fun pendingBrushAndSmudgeOverridesAreCapturedSeparatelyBeforeTheUserSwitchesTools() {
        file.writeText("version=1\npreset_name=ink.kpp\npreset_dynamics=mask=0\n")
        val prefs = DesktopPreferences(root)
        val state = reopen(prefs)
        val brush = StudioPresetSettings(assertNotNull(state.presets.active), 23f, .7f)
        val blender = StudioPresetSettings(StudioPreset("blend.kpp", .8f, 0f, .2f), 42f, .6f)
        val inactive = StudioPresetSettings(StudioPreset("chalk.kpp", .4f, 5f, .3f), 16f, .8f)
        state.presets.edits[inactive.filename] = inactive
        val texture = PresetDynamics.restore("mask=-1\n@Engine=colorsmudge\n@Texture=1\n@Pattern=paper.png")
        val mask = PresetDynamics.restore("mask=1\n@MaskTip=ring.png")
        val smudge = blender.copy(preset = blender.preset.copy(dynamics = texture))
        val ink = brush.copy(preset = brush.preset.copy(dynamics = mask))
        state.tool = StudioTool.Smudge
        state.smudgeUsePreset(smudge.filename, smudge.preset, blender)
        state.presets.defaults = brush
        ink.applyTo(state)
        val snapshot = prefs.captureBrush(state)
        state.smudgeUseBuiltin()
        state.leavePreset()
        state.presets.edits.clear()
        prefs.saveBrush(snapshot)

        val restored = reopen()
        assertEquals(ink.preset, restored.presets.active)
        assertEquals(smudge.filename, restored.smudgePresetId)
        assertEquals(listOf(ink, smudge, inactive).associateBy { it.filename }, restored.presets.edits.toMap())
    }

    @Test fun legacySliderValuesSeedOnlyExistingToolsOnceAndNeverOverwriteNewValues() {
        val id = "Ink.kpp"
        val old = StudioPresetParameters(62f, .51f, .26f)
        val library = root.resolve("brushes.properties")
        library.writeText("version=1\n$id=62,0.51,0.26,0,0.2\n")
        file.writeText("version=1\neraser_preset=$id\n")
        val prefs = DesktopPreferences(root)
        val state = reopen(prefs)
        val ink = StudioPresetKey(StudioTool.Brush, id)
        val erase = StudioPresetKey(StudioTool.Eraser, id)
        assertEquals(mapOf(ink to old, erase to old), state.presets.parameters.toMap())
        val base = StudioPresetSettings(StudioPreset(id, .8f, 0f, .2f), 20f, .6f)
        state.eraserUsePreset(base.preset, base)
        state.tool = StudioTool.Eraser
        assertEquals(old.size, state.diameter)
        state.diameter = 31f
        state.opacity = .4f
        state.smudgeUsePreset(id, base.preset, base)
        assertEquals(base, state.smudgeSettings)
        state.brushUsePreset(base.preset, base)
        state.tool = StudioTool.Brush
        assertEquals(old.flow, state.brushFlow)
        prefs.save(state)
        assertTrue("version=3" in library.readLines())
        val restored = reopen()
        val changed = old.copy(size = 31f, opacity = .4f)
        assertEquals(mapOf(ink to old, erase to changed), restored.presets.parameters.toMap())
        assertNull(restored.presets.edits[id])
    }

    @Test fun leavingALegacyPresetRemovesStaleActiveSettingsAndKeepsUnrelatedDiskChanges() {
        file.writeText("version=1\npreset_name=old.kpp\npreset_flow=0.6\npreset_dynamics=mask=1\n")
        val prefs = DesktopPreferences(root)
        val state = reopen(prefs)
        assertNotNull(state.presets.active)
        state.leavePreset()
        state.rasterSurface = first
        val snapshot = prefs.captureBrush(state)
        file.appendText("app_language=ja\nfuture_option=保留\n")
        prefs.saveBrush(snapshot)

        val restored = reopen()
        assertNull(restored.presets.active)
        assertEquals(first, restored.rasterSurface)
        assertEquals("ja", restored.appLanguage)
        val values = Properties().apply { file.reader().use { load(it) } }
        assertEquals("保留", values["future_option"])
        assertNull(values.getProperty("preset_flow"))
        assertNull(values.getProperty("preset_dynamics"))
    }

    @Test fun invalidSettingsCannotBeReplacedByABackgroundWrite() {
        val prefs = DesktopPreferences(root)
        val state = reopen(prefs).apply { rasterSurface = first }
        val snapshot = prefs.captureBrush(state)
        for (bad in listOf("version=2\n", "version=1\nbad=\\uXXXX\n", "version=1\nx=" + "x".repeat(128 * 1024))) {
            file.writeText(bad)
            assertFailsWith<IOException> { prefs.saveBrush(snapshot) }
            assertContentEquals(bad.encodeToByteArray(), file.readBytes())
        }
    }

    @Test fun staleWindowKeepsAnotherWindowsBrushAndConflictingEditsAreRejected() {
        file.writeText("version=1\nworkspace_setup_completed_v2=true\n")
        val left = DesktopPreferences(root)
        val right = DesktopPreferences(root)
        val a = reopen(left)
        val b = reopen(right)
        a.rasterSurface = first
        left.saveBrush(left.captureBrush(a))
        b.dark = false
        right.save(b)
        assertEquals(first, reopen().rasterSurface)
        assertFalse(reopen().dark)
        b.rasterSurface = first.copy(pattern = "another.png")
        val saved = file.readBytes()
        assertFailsWith<IOException> { right.saveBrush(right.captureBrush(b)) }
        assertContentEquals(saved, file.readBytes())
    }
}
