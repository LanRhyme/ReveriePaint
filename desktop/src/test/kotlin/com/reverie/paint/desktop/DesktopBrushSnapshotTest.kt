// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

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
