// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioEraserWorkbenchSceneTest {
    private fun workbench(state: StudioState) = Panel(860, 1200) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
    }

    @Test fun eraserHasItsOwnMaskAndRevertAndDoesNotExposeTheLastStamp() {
        val stamp = StudioStamp("ink", "Ink stamp", ImageBitmap(2, 2), 2, 2)
        val brush = RasterSurface(texture = true, pattern = "Paper", masking = true, shape = 1)
        val state = StudioState().apply {
            stamps.restore(listOf(stamp), stamp.id)
            rasterSurface = brush
            kritaAvailable = true
            eraserUseBuiltin()
            tool = StudioTool.Eraser
        }
        val pattern = "rp_p_${"a".repeat(64)}.png"
        state.presets.importPattern = { _, select ->
            state.presets.customPatterns = mapOf(pattern to "Canvas")
            select(pattern)
        }
        val mask = "rp_b_${"b".repeat(64)}.png"
        state.presets.importMaskTip = { _, select ->
            state.presets.customMaskTips = mapOf(mask to "Stencil")
            select(mask)
        }
        workbench(state).use { panel ->
            panel.text(runBlocking { getString(Res.string.tool_eraser) })
            panel.click(Res.string.brush_studio_tab_texture)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_tex_enable)
            panel.settleDialog()
            panel.click(Res.string.brush_studio_pattern_import)
            panel.settleDialog()
            panel.click(Res.string.common_close)
            panel.settleDialog()
            val textured = RasterSurface(texture = true, pattern = pattern)
            assertEquals(textured, state.eraser.surface)
            panel.click(Res.string.brush_studio_tab_masking)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_masking_enable)
            panel.click(Res.string.brush_studio_masking_tip_choose)
            panel.settleDialog()
            panel.click(Res.string.brush_studio_tip_import_btn)
            panel.settleDialog()
            panel.click(Res.string.common_close)
            panel.settleDialog()
            assertEquals(textured.copy(masking = true, maskTip = mask), state.eraser.surface)
            assertEquals(brush, state.rasterSurface)
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(RasterSurface(), state.eraser.surface)
            assertEquals(brush, state.rasterSurface)
            assertEquals(stamp, state.stamps.current)
            panel.click(Res.string.brush_studio_tab_tip)
            panel.settleBrushTab()
            assertNull(panel.findControl { config ->
                config.getOrNull(SemanticsProperties.Text)?.any { it.text == stamp.name } == true
            })
            panel.click(Res.string.tip_pencil)
            assertEquals(StudioTool.Brush, state.tool)
            assertEquals(BrushTip.Pencil, state.tip)
            assertNull(state.stamps.current)
        }
    }

    @Test fun delayedTextureImportCannotApplyToTheNewTool() {
        val state = StudioState().apply { tool = StudioTool.Eraser }
        var imported: ((String) -> Unit)? = null
        state.presets.importPattern = { _, select -> imported = select }
        workbench(state).use { panel ->
            panel.click(Res.string.brush_studio_tab_texture)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_tex_enable)
            panel.settleDialog()
            panel.click(Res.string.brush_studio_pattern_import)
            state.tool = StudioTool.Brush
            val pattern = "rp_p_${"a".repeat(64)}.png"
            state.presets.customPatterns = mapOf(pattern to "Canvas")
            assertNotNull(imported).invoke(pattern)
            panel.settleDialog()
            assertEquals(RasterSurface(), state.rasterSurface)
            assertEquals(RasterSurface(), state.eraser.surface)
        }
    }

    @Test fun choosingBuiltinInTheLibraryKeepsTheBrushUsingTheSamePreset() {
        val id = "a)_Eraser_Circle.kpp"
        val defaults = StudioPresetSettings(StudioPreset(id, 1f, 0f, .1f), 45f, .8f)
        val state = StudioState().apply {
            presets.names = listOf(id)
            presets.defaults = defaults
            defaults.applyTo(this)
            diameter = 28f
            eraserUseBuiltin()
            tool = StudioTool.Eraser
            presets.select = { selected ->
                assertEquals(id, selected)
                eraserUsePreset(defaults.preset, defaults)
            }
        }
        Panel(480, 620) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushPanel(state) }
        }.use { panel ->
            val row = panel.text(state.presets.catalog.displayName(id)).boundsInRoot.center
            panel.click(row.x, row.y)
            assertEquals(defaults, state.eraser.settings)
            state.diameter = 91f
            assertEquals(28f, state.requestedBrushDiameter)
            val label = runBlocking {
                getString(Res.string.tool_eraser) + " · " + getString(Res.string.brush_studio_tip_filter_builtin)
            }
            val button = panel.text(label).boundsInRoot.center
            panel.click(button.x, button.y)
            assertNull(state.activePreset)
            assertEquals(StudioTool.Eraser, state.tool)
            state.tool = StudioTool.Brush
            assertEquals(defaults.preset, state.activePreset)
            assertEquals(28f, state.diameter)
        }
    }

    @Test fun workbenchRevertsOneToolButFactoryResetAndDeleteClearEveryToolUsingTheCopy() {
        val source = "k)_Blender_Basic.kpp"
        val id = "brush_000000000000abcd.kpp"
        val preset = StudioPreset(id, .7f, 0f, .1f, PresetDynamics.load("mask=-1\n@SmudgeMode=1"))
        val defaults = StudioPresetSettings(preset, 45f, .8f)
        val state = StudioState().apply {
            presets.names = listOf(source)
            presets.catalog = presets.catalog.copy(copies = mapOf(id to BrushCopy("Copy", source)))
            presets.defaults = defaults
            defaults.applyTo(this)
            smudgeUsePreset(id, preset, defaults)
            eraserUsePreset(preset, defaults)
        }
        val tools = listOf(StudioTool.Brush, StudioTool.Smudge, StudioTool.Eraser)
        val sourceMemory = mapOf(StudioPresetKey(StudioTool.Brush, source) to StudioPresetParameters(17f, .5f, .9f))
        state.presets.parameters.putAll(sourceMemory)
        fun editEachTool() {
            tools.forEachIndexed { index, tool ->
                state.tool = tool
                state.diameter = 21f + index
                state.opacity = .4f + index * .1f
                state.brushFlow = .2f + index * .1f
            }
            state.rememberPresetEdits()
            assertTrue(tools.all { StudioPresetKey(it, id) in state.presets.parameters })
        }
        editEachTool()
        val initial = state.presets.parameters.toMap()
        workbench(state).use { panel ->
            state.diameter = 91f
            state.rememberPresetEdits()
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(23f, state.diameter)
            assertEquals(initial, state.presets.parameters.toMap())
        }
        // Slider memory alone does not enable factory reset. A preset adjustment does.
        assertFalse(state.presetModified(id))
        state.activePreset = assertNotNull(state.activePreset).copy(taper = .5f)
        state.rememberPresetEdits()
        assertTrue(state.presetModified(id))
        val manager = StudioBrushLibrary(state)
        manager.prompt = BrushPrompt.Reset(id)
        Panel(760, 620) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                manager.Dialogs(state, listOf(source, id), listOf(id), emptyMap())
            }
        }.use { panel ->
            panel.settleDialog()
            panel.click(Res.string.common_reset)
            panel.settleDialog()
            assertEquals(sourceMemory, state.presets.parameters.toMap())
            assertFalse(state.presetModified(id))
            for (tool in tools) {
                state.tool = tool
                assertEquals(defaults, state.currentSettings())
            }
            editEachTool()
            manager.prompt = BrushPrompt.Delete(setOf(id))
            panel.settleDialog()
            panel.click(Res.string.common_delete)
            panel.settleDialog()
            assertFalse(id in state.presets.catalog.copies)
            assertEquals(sourceMemory, state.presets.parameters.toMap())
            assertTrue(tools.none { state.presetFor(it)?.filename == id })
        }
    }
}
