// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.model.BrushPressure
import com.reverie.paint.studio.*
import java.io.IOException
import java.nio.file.Files
import java.util.Properties
import kotlin.test.*

class DesktopImportedBrushTest {
    private val root = Files.createTempDirectory("imported-brush-").toFile()
    private val file = root.resolve("brushes.properties")
    private val source = "b)_Basic-1.kpp"
    private val mapped = StudioPresetSettings(
        StudioPreset(
            source, .45f, 17f, .22f, PresetDynamics.restore("mask=-1\n@Tip=ink.png\n@TipFlipX=1"),
            pressure = BrushPressure(true, 2),
        ), 42f, .8f,
    )
    private val record = PortableBrush(BrushCopy("Ink", source), mapped, "Drawing", importedDefaults = mapped)

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun importBrush(state: StudioState): String {
        assertTrue(state.importHomeBrushes(BrushTransfer(listOf(record)), listOf(source)))
        return state.presets.catalog.copies.keys.single()
    }

    @Test fun aFrozenSnapshotStoresOneBaselineAndPreservesTheSeparateEditAndToolValuesAfterRestart() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        val id = importBrush(state)
        val original = state.presets.importedDefaults.getValue(id)
        assertEquals(id, original.filename)
        state.brushUsePreset(original.preset, original)
        val frozen = prefs.captureBrush(state)
        state.presets.importedDefaults.clear()
        prefs.saveBrush(frozen)
        val stored = Properties().also { file.reader().use(it::load) }
        assertEquals("4", stored.getProperty("version"))
        assertEquals(DesktopBrushRecord.encode(original), stored.getProperty("@imported/$id"))
        assertNull(stored.getProperty(id))

        val next = DesktopPreferences(root)
        val working = StudioState().also(next::restore)
        assertEquals(original, working.presets.importedDefaults[id])
        assertEquals(original.preset, working.presets.active)
        assertTrue(working.presets.parameters.isEmpty())
        val edited = original.preset.copy(angle = -24f, dynamics = PresetDynamics.restore("mask=-1\n@Tip=other.png"))
        working.brushUsePreset(edited, original)
        working.diameter = 77f
        working.brushFlow = .26f
        next.saveBrush(next.captureBrush(working))
        val reopened = StudioState().also(DesktopPreferences(root)::restore)
        assertEquals(original, reopened.presets.importedDefaults[id])
        assertEquals(edited, reopened.presets.edits.getValue(id).preset)
        assertEquals(edited.copy(flow = .26f), reopened.presets.active)
        assertEquals(77f, reopened.requestedBrushDiameter)
        assertEquals(77f, reopened.presets.parameters.getValue(StudioPresetKey(StudioTool.Brush, id)).size)
    }

    @Test fun aDeletedCopyAndAConcurrentFirstSliderEditConflictInBothOrders() {
        val state = StudioState()
        val id = importBrush(state)
        val first = DesktopBrushStore(root)
        first.save(state.presets)
        val stale = StudioPresets()
        val second = DesktopBrushStore(root).also { it.restore(stale) }
        assertFalse(second.legacyParameters)
        val key = StudioPresetKey(StudioTool.Eraser, id)
        stale.parameters[key] = StudioPresetParameters(21f, .4f, .7f)
        second.save(stale)
        state.presets.catalog = state.presets.catalog.removeCopies(listOf(id))
        state.presets.importedDefaults.remove(id)
        val before = file.readText()
        assertFailsWith<IOException> { first.save(state.presets) }
        assertEquals(before, file.readText())
        stale.parameters.remove(key)
        second.save(stale)
        first.save(state.presets)
        val deleted = file.readText()
        stale.edits[id] = stale.importedDefaults.getValue(id).copy(size = 31f)
        assertFailsWith<IOException> { second.save(stale) }
        assertEquals(deleted, file.readText())
        val reopened = StudioPresets().also(DesktopBrushStore(root)::restore)
        assertTrue(reopened.importedDefaults.isEmpty())
        assertTrue(reopened.edits.isEmpty())
        assertTrue(reopened.parameters.isEmpty())
    }

    @Test fun invalidOrOrphanedBaselinesFailBeforePublishingOrOverwriting() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        val invalid = record.copy(importedDefaults = mapped.copy(size = Float.NaN))
        assertFalse(state.importHomeBrushes(BrushTransfer(listOf(record, invalid)), listOf(source)))
        assertTrue(state.presets.catalog.copies.isEmpty())
        assertTrue(state.presets.importedDefaults.isEmpty())
        val bad = "version=4\n@imported/ink.kpp=10,0.5,0.7,3,0.1\n"
        file.writeText(bad)
        val store = DesktopBrushStore(root)
        store.restore(state.presets)
        assertTrue(state.presets.importedDefaults.isEmpty())
        importBrush(state)
        assertFailsWith<IOException> { store.save(state.presets) }
        assertEquals(bad, file.readText())
    }

    @Test fun aCombinedImportIsRefusedWhenEscapedPropertiesWouldExceedTheLibraryBudget() {
        val state = StudioState().also(DesktopPreferences(root)::restore)
        // The property writer escapes both surrogate halves. Leave ~12 KiB for the incoming copies,
        // despite the much smaller in-memory character count. Do not write a large file to disk.
        val stem = "🖌".repeat(500)
        val parameters = StudioPresetParameters(42f, .6f, 1f)
        state.presets.parameters.putAll((1000 until 3085).associate {
            StudioPresetKey(StudioTool.Brush, "$stem$it.kpp") to parameters
        })
        val batch = BrushTransfer(List(128) { record.copy(copy = BrushCopy("Ink $it", source)) })
        assertFalse(state.importHomeBrushes(batch, listOf(source)))
        assertTrue(state.presets.catalog.copies.isEmpty())
        assertTrue(state.presets.importedDefaults.isEmpty())
        assertFalse(file.exists())
        state.presets.parameters.clear()
        assertTrue(state.importHomeBrushes(batch, listOf(source)))
        assertEquals(128, state.presets.importedDefaults.size)
    }

    @Test fun importedDefaultsAndCurrentEditsResolveAgainstTheSameNativeBrushAndAssetSet() {
        val state = StudioState()
        val id = importBrush(state)
        val original = state.presets.importedDefaults.getValue(id)
        val edited = original.preset.copy(angle = -6f, dynamics = PresetDynamics.restore("mask=-1\n@Tip=alt.png"))
        val native = "mask=-1\n@Tip=auto\n@TipFlipX=0"
        val preset = StudioPreset(id, .8f, 0f, .1f, PresetDynamics.load(native))
        val factory = StudioPresetSettings(preset, 6f, .7f)
        fun load(saved: StudioPreset?, tips: Set<String>) =
            resolveDesktopPreset(factory, native, saved, original, emptySet(), tips)
        val tips = setOf("ink.png", "alt.png")
        val active = load(edited, tips)
        assertEquals(-6f, active.preset.angle)
        assertContains(active.preset.dynamics.encoded, "@Tip=alt.png")
        assertEquals(17f, active.defaults.preset.angle)
        assertContains(active.defaults.preset.dynamics.encoded, "@Tip=ink.png")
        assertEquals(42f, active.defaults.size)
        assertEquals(.8f, active.defaults.opacity)
        assertEquals(active.defaults.preset, load(null, tips).preset)
        val missing = load(edited, emptySet())
        assertFalse("alt.png" in missing.preset.dynamics.encoded)
        assertFalse("ink.png" in missing.defaults.preset.dynamics.encoded)
        assertEquals(original, state.presets.importedDefaults[id])
        val wrongId = resolveDesktopPreset(factory, native, null, mapped, emptySet(), tips)
        assertEquals(factory, wrongId.defaults)
        if (Core.hasKritaBrushes()) {
            assertTrue(Core.newDocument(120, 80, 0))
            try {
                val loaded = loadDesktopPreset(
                    id, edited, customTips = tips, source = source, importedDefaults = original,
                )
                assertContains(assertNotNull(loaded).defaults.preset.dynamics.encoded, "@Tip=ink.png")
                assertContains(loaded.preset.dynamics.encoded, "@Tip=alt.png")
            } finally {
                Core.closeDocument()
            }
        }
    }
}
