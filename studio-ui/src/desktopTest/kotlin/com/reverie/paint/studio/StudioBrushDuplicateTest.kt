// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.model.BrushCredits
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioBrushDuplicateTest {
    private val source = "Ink.kpp"

    @Test fun repeatedCopiesNumberOnlyOccupiedNamesAndStayInTheSourceGroup() {
        val selected = mutableListOf<String>()
        val state = StudioState().apply {
            presets.names = listOf(source, "INK (COPY).kpp")
            presets.active = StudioPreset(source, 1f, 0f, .1f)
            presets.catalog = BrushCatalog(
                copies = mapOf("reserved" to BrushCopy("Ink (Copy) 3", source)),
                folders = mapOf("ink" to "Ink"),
                assignments = mapOf(source to "ink"),
            )
            presets.select = { selected += it }
        }
        val manager = StudioBrushLibrary(state)
        repeat(2) { assertTrue(manager.duplicateCurrent(source, " (Copy)", "Krita (Copy)")) }
        val catalog = state.presets.catalog
        assertEquals(listOf("Ink (Copy) 2", "Ink (Copy) 4"), selected.map(catalog::displayName))
        assertEquals(2, selected.distinct().size)
        for (id in selected) {
            assertEquals("ink", catalog.group(id))
            assertEquals("Krita (Copy)", catalog.copies[id]?.credits?.author)
        }
        assertNull(manager.prompt)
        state.busy = true
        assertFalse(manager.duplicateCurrent(source, " (Copy)", "Krita (Copy)"))
        state.busy = false
        assertFalse(manager.duplicateCurrent(selected.first(), " (Copy)", "Krita (Copy)"))
        assertEquals(catalog, state.presets.catalog)
    }

    @Test fun longCopyNamesKeepTheSuffixAndDoNotSplitSurrogatesOrLoseTheAuthor() {
        val name = "x".repeat(72) + "🎨brush"
        val credits = BrushCredits("Artist", "2", "Ink", false)
        val state = StudioState().apply {
            presets.names = listOf(source)
            presets.active = StudioPreset("custom", 1f, 0f, .1f)
            presets.catalog = BrushCatalog(copies = mapOf("custom" to BrushCopy(name, source, credits = credits)))
        }
        val manager = StudioBrushLibrary(state)
        repeat(2) { assertTrue(manager.duplicateCurrent("custom", " (Copy)", "Krita (Copy)")) }
        val copies = state.presets.catalog.copies - "custom"
        assertEquals(setOf("x".repeat(72) + " (Copy)", "x".repeat(71) + " (Copy) 2"), copies.values.map { it.name }.toSet())
        assertTrue(copies.values.all { BrushCatalog.validName(it.name) && it.source == source && it.credits == credits })
    }

    @Test fun bothWorkbenchButtonsActivateTheCopyWithoutLosingTheOpenTabOrLiveAssets() {
        val dynamics = PresetDynamics.load(
            "mask=1\n@MaskTip=auto\n@MaskMode=multiply\n@Texture=1\n@Pattern=Paper.pat",
        )
        val original = StudioPreset(source, .8f, 0f, .1f, dynamics)
        val edited = dynamics.withField(PresetField.MaskTip, "Mask.png").withField(PresetField.Pattern, "Ink.png")
        val state = StudioState().apply {
            kritaAvailable = true
            presets.names = listOf(source)
            presets.defaults = StudioPresetSettings(original, 24f, 1f)
            presets.active = original.copy(dynamics = edited)
            presets.select = { id ->
                val base = original.copy(filename = id)
                brushUsePreset(presets.edits[id]?.preset ?: base, StudioPresetSettings(base, 24f, 1f))
            }
        }
        Panel(940, 1100) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
        }.use { panel ->
            panel.click(Res.string.brush_studio_tab_texture)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_duplicate_brush)
            panel.settleBrushTab()
            val copy = assertNotNull(state.activePreset)
            assertNotEquals(source, copy.filename)
            val title = runBlocking { getString(Res.string.common_copy_suffix, "Ink") }
            panel.text(title)
            panel.text(runBlocking { getString(Res.string.brush_studio_pattern_choose) })
            assertEquals("Mask.png", copy.dynamics[PresetField.MaskTip])
            assertEquals("Ink.png", copy.dynamics[PresetField.Pattern])
            panel.click(Res.string.brush_studio_tex_enable)
            assertEquals("0", state.activePreset?.dynamics?.get(PresetField.Texture))
            assertEquals(edited, state.presets.edits[source]?.preset?.dynamics)

            panel.click(Res.string.brush_studio_tab_engine)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_prop_copy)
            panel.settleBrushTab()
            val next = assertNotNull(state.activePreset)
            assertNotEquals(copy.filename, next.filename)
            assertEquals(source, state.presets.catalog.source(next.filename))
            assertEquals("0", next.dynamics[PresetField.Texture])
            panel.text(runBlocking { getString(Res.string.brush_studio_prop_copy) })
            panel.text(runBlocking { getString(Res.string.common_copy_suffix, title) })
            assertEquals(2, state.presets.catalog.copies.size)
        }
    }
}
