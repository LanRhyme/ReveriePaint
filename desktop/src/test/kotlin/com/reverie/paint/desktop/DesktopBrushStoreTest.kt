// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.model.BrushPressure
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.StrokeFilterOptions
import com.reverie.paint.studio.*
import java.io.IOException
import java.nio.file.Files
import kotlin.test.*

class DesktopBrushStoreTest {
    private val root = Files.createTempDirectory("reverie-brush-store-").toFile()
    private val native = "mask=0\nSize|1|pressure|1|0,0;1,1;"
    private val dynamics = PresetDynamics.load(native)
    private val defaults = StudioPresetSettings(StudioPreset("brush.kpp", .8f, 15f, .1f, dynamics), 6f, .7f)
    private val another = StudioPresetSettings(StudioPreset("ink 🖌.myb", .7f, 0f, 0f), 17f, .8f)

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    @Test fun activeAndInactiveEditsAndModeSurviveRelaunch() {
        val state = StudioState()
        val prefs = DesktopPreferences(root)
        prefs.restore(state)
        assertEquals(BrushPanelViewMode.STROKE_ICON_NAME, state.presets.mode)
        state.presets.mode = BrushPanelViewMode.TWO_COLUMN
        state.presets.edits[another.filename] = another
        state.presets.defaults = defaults
        defaults.applyTo(state)
        val modified = dynamics.withOption(dynamics.options.getValue("Size").copy(strength = .6f)).withMask(true)
        state.presets.active = defaults.preset.copy(angle = -11f, dynamics = modified)
        state.diameter = 101f
        prefs.save(state)
        val restored = StudioState()
        DesktopPreferences(root).restore(restored)
        assertEquals(BrushPanelViewMode.TWO_COLUMN, restored.presets.mode)
        assertEquals(another, restored.presets.edits[another.filename])
        val saved = restored.presets.edits.getValue("brush.kpp")
        assertEquals(-11f, saved.preset.angle)
        assertEquals(defaults.size, saved.size)
        assertEquals(101f, restored.presets.parameters[StudioPresetKey(StudioTool.Brush, saved.filename)]?.size)
        assertEquals(modified, PresetDynamics.load(native, saved.preset.dynamics))
        defaults.applyTo(state)
        prefs.save(state)
        val reset = StudioState()
        DesktopPreferences(root).restore(reset)
        assertEquals(setOf(another.filename), reset.presets.edits.keys.toSet())
    }

    @Test fun strokeAndColorChangesPersistWithBothSpacingLimitsAndLegacyRecords() {
        val config = "mask=-1\n@StrokeAuto=1\n@SizeJitter=0.4\n@ColorSource=pattern_locked\n@ValJitter=0.25"
        val preset = defaults.preset.copy(spacing = 3f, dynamics = PresetDynamics.restore(config))
        val brush = defaults.copy(preset = preset)
        val prefs = DesktopPreferences(root)
        val state = StudioState()
        prefs.restore(state)
        state.presets.defaults = defaults
        brush.applyTo(state)
        val other = another.copy(preset = another.preset.copy(spacing = .02f))
        state.presets.edits[other.filename] = other
        prefs.save(state)
        val restored = StudioState()
        DesktopPreferences(root).restore(restored)
        assertEquals(preset, restored.activePreset)
        assertEquals(brush, restored.presets.edits[brush.filename])
        assertEquals(other, restored.presets.edits[other.filename])
        assertNull(DesktopBrushRecord.decode("basic.kpp", "25,1,1,0,3.01"))
        assertNull(DesktopBrushRecord.decode("basic.kpp", "25,1,1,0,0.019"))
    }

    @Test fun fullStrokeProfilesAndInputOverridesSurvivePresetAndPreferenceRestore() {
        val state = StudioState()
        val prefs = DesktopPreferences(root)
        prefs.restore(state)
        val global = BrushSmoothing(
            BrushSmoothing.WEIGHTED, .54,
            StrokeFilterOptions(weightedSpeed = 3.7, delay = 16.0, stabilizeSensors = false),
            minDistance = 23.0, maxDistance = 101.0, linked = false, pressure = false, scalable = false, tail = .33,
        )
        val custom = global.copy(mode = BrushSmoothing.STABILIZER, options = global.options.copy(samples = 99))
        val base = "mask=-1\n@Composite=normal\n@Eraser=0"
        val color = PresetDynamics.load(base).withComposite("multiply").withEraser(true)
        state.smoothing = global
        state.presets.defaults = defaults
        defaults.applyTo(state)
        state.presets.active = defaults.preset.copy(
            dynamics = color, streamline = .45f, taper = .64f, smoothing = custom,
        )
        val other = another.copy(preset = another.preset.copy(streamline = .38f, taper = .22f))
        state.presets.edits[another.filename] = other
        prefs.save(state)

        val restored = StudioState()
        DesktopPreferences(root).restore(restored)
        assertEquals(global, restored.smoothing)
        val active = assertNotNull(restored.activePreset)
        assertEquals(active, restored.presets.edits.getValue(active.filename).preset)
        assertEquals(color, PresetDynamics.load(base, active.dynamics))
        assertEquals(custom, active.smoothing)
        assertEquals(custom, active.effectiveSmoothing(BrushSmoothing()))
        assertEquals(.45f, active.copy(smoothing = null).effectiveSmoothing(BrushSmoothing()).strength.toFloat())
        assertEquals(.64f, active.taper)
        assertEquals(other, restored.presets.edits.getValue(another.filename))
    }

    @Test fun existingBrushFilesAndLegacyGlobalSmoothingRemainReadable() {
        root.resolve("brushes.properties").writeText("version=1\nink.kpp=11,0.5,0.7,3,0.1\n")
        root.resolve("settings.properties").writeText(
            "version=1\nsmoothing_mode=2\nsmoothing_distance=27.5\nsmoothing_profile=broken\n",
        )
        val state = StudioState()
        DesktopPreferences(root).restore(state)
        assertEquals(BrushSmoothing.WEIGHTED, state.smoothing.mode)
        assertEquals(27.5, state.smoothing.minDistance)
        assertEquals(27.5, state.smoothing.maxDistance)
        assertEquals(StudioPreset("ink.kpp", .7f, 3f, .1f), state.presets.edits.getValue("ink.kpp").preset)
    }

    @Test fun invalidBrushFiltersDoNotEnableOrInjectUnboundedSettings() {
        assertNull(decodeBrushSmoothing("""{"mode":8}"""))
        assertNull(decodeBrushSmoothing("""{"mode":1}""" + " ".repeat(2048)))
        val filter = assertNotNull(
            decodeBrushSmoothing("""{"mode":2,"strength":-1,"min_distance":9999,"stroke_delay":999}"""),
        )
        assertEquals(0.0, filter.strength)
        assertEquals(BrushSmoothing.MAX_DISTANCE, filter.minDistance)
        assertEquals(100.0, filter.options.delay)
    }

    @Test fun separateWindowsKeepUnrelatedEditsAndRejectConflictingReplacements() {
        val target = StudioPresets()
        val first = DesktopBrushStore(root)
        val second = DesktopBrushStore(root)
        first.restore(target)
        val other = StudioPresets()
        second.restore(other)
        target.edits[defaults.filename] = defaults
        first.save(target)
        other.edits[another.filename] = another
        second.save(other)
        val all = StudioPresets()
        DesktopBrushStore(root).restore(all)
        assertEquals(setOf(defaults.filename, another.filename), all.edits.keys.toSet())
        other.edits[defaults.filename] = defaults.copy(size = 66f)
        assertFailsWith<IOException> { second.save(other) }
    }

    @Test fun perToolParametersRoundTripWithAndWithoutCatalogAndClearBackToLegacyVersions() {
        val file = root.resolve("brushes.properties")
        val store = DesktopBrushStore(root)
        val library = StudioPresets().also(store::restore)
        assertFalse(store.legacyParameters)
        library.edits[another.filename] = another
        store.save(library)
        assertTrue("version=1" in file.readLines())
        val old = DesktopBrushStore(root)
        assertTrue(StudioPresets().also(old::restore).parameters.isEmpty())
        assertTrue(old.legacyParameters)

        val parameters = mapOf(
            StudioPresetKey(StudioTool.Brush, another.filename) to StudioPresetParameters(1f, 0f, 1f),
            StudioPresetKey(StudioTool.Smudge, another.filename) to StudioPresetParameters(1000f, 1f, 0f),
            StudioPresetKey(StudioTool.Eraser, another.filename) to StudioPresetParameters(64.5f, .3f, .7f),
            StudioPresetKey(StudioTool.Eraser, defaults.filename) to StudioPresetParameters(47f, .6f, .4f),
        )
        library.parameters.putAll(parameters)
        for (catalog in listOf(BrushCatalog(), BrushCatalog(order = listOf(defaults.filename)))) {
            library.catalog = catalog
            store.save(library)
            assertTrue("version=3" in file.readLines())
            assertTrue("@eraser/brush.kpp=47.0,0.6,0.4" in file.readLines())
            val next = DesktopBrushStore(root)
            val restored = StudioPresets().also(next::restore)
            assertFalse(next.legacyParameters)
            assertEquals(catalog, restored.catalog)
            assertEquals(parameters, restored.parameters.toMap())
            assertEquals(mapOf(another.filename to another), restored.edits.toMap())
        }
        library.parameters.clear()
        store.save(library)
        assertTrue("version=2" in file.readLines())
        val previous = DesktopBrushStore(root)
        assertTrue(StudioPresets().also(previous::restore).parameters.isEmpty())
        assertTrue(previous.legacyParameters)
        library.catalog = BrushCatalog()
        store.save(library)
        assertTrue("version=1" in file.readLines())
    }

    @Test fun staleWindowsMergeIndependentToolsAndRejectAConcurrentReplacementOrRemoval() {
        val first = DesktopBrushStore(root)
        val second = DesktopBrushStore(root)
        val left = StudioPresets().also(first::restore)
        val right = StudioPresets().also(second::restore)
        val brush = StudioPresetKey(StudioTool.Brush, defaults.filename)
        val eraser = StudioPresetKey(StudioTool.Eraser, defaults.filename)
        val ink = StudioPresetParameters(9f, .8f, .4f)
        val rubber = StudioPresetParameters(72f, .5f, 1f)
        left.parameters[brush] = ink
        first.save(left)
        right.edits[another.filename] = another
        second.save(right)
        val file = root.resolve("brushes.properties")
        assertTrue("version=3" in file.readLines())
        right.parameters[eraser] = rubber
        second.save(right)
        val third = DesktopBrushStore(root)
        val fresh = StudioPresets().also(third::restore)
        assertEquals(mapOf(brush to ink, eraser to rubber), fresh.parameters.toMap())
        assertEquals(another, fresh.edits[another.filename])

        left.parameters[brush] = ink.copy(size = 27f)
        first.save(left)
        val expected = file.readBytes()
        right.parameters[brush] = ink
        assertFailsWith<IOException> { second.save(right) }
        fresh.parameters.remove(brush)
        assertFailsWith<IOException> { third.save(fresh) }
        assertContentEquals(expected, file.readBytes())
    }

    @Test fun invalidToolRecordsOrVersionMismatchBlockTheEntireReadAndReplacement() {
        val file = root.resolve("brushes.properties")
        for (bad in listOf(
            "version=1\n@eraser/ink.kpp=24,1,1",
            "version=3",
            "version=3\n@fill/ink.kpp=24,1,1",
            "version=3\n@brush/../ink.kpp=24,1,1",
            "version=3\n@eraser/ink.png=24,1,1",
            "version=3\n@smudge/ink.kpp=0,1,1",
            "version=3\n@smudge/ink.kpp=1001,1,1",
            "version=3\n@brush/ink.kpp=24,NaN,1",
            "version=3\n@brush/ink.kpp=24,1,Infinity",
            "version=3\n@brush/ink.kpp=24,1.1,0",
            "version=3\n@eraser/ink.kpp=24,1,-0.1",
            "version=3\n@eraser/ink.kpp=24,1",
            "version=3\n@eraser/ink.kpp=24,1,1,1",
        )) {
            val contents = "valid.kpp=11,0.5,0.7,3,0.1\n$bad\n"
            file.writeText(contents)
            val store = DesktopBrushStore(root)
            val library = StudioPresets().also(store::restore)
            assertTrue(library.edits.isEmpty(), bad)
            assertTrue(library.parameters.isEmpty(), bad)
            library.edits[another.filename] = another
            assertFailsWith<IOException>(bad) { store.save(library) }
            assertEquals(contents, file.readText())
        }
    }

    @Test fun invalidParametersCannotCorruptAValidLibraryOnSave() {
        val store = DesktopBrushStore(root)
        val library = StudioPresets()
        val key = StudioPresetKey(StudioTool.Eraser, defaults.filename)
        val values = StudioPresetParameters(18f, .3f, .9f)
        library.parameters[key] = values
        store.save(library)
        val file = root.resolve("brushes.properties")
        val expected = file.readBytes()
        for ((id, parameters) in listOf(
            key to values.copy(size = Float.NaN),
            key to values.copy(opacity = 2f),
            key to values.copy(flow = -.1f),
            key.copy(filename = "tips/ink.kpp") to values,
            key.copy(filename = "ink.png") to values,
        )) {
            library.parameters.clear()
            library.parameters[id] = parameters
            assertFailsWith<IOException> { store.save(library) }
            assertContentEquals(expected, file.readBytes())
        }
    }

    @Test fun damagedOverridesCannotReplaceTheExistingFileOnExit() {
        val file = root.resolve("brushes.properties")
        val bad = "version=1\nink.kpp=10,0.7,NaN,0,0\n"
        file.writeText(bad)
        val store = DesktopBrushStore(root)
        val target = StudioPresets()
        store.restore(target)
        assertTrue(target.edits.isEmpty())
        target.edits[another.filename] = another
        assertFailsWith<IOException> { store.save(target) }
        assertEquals(bad, file.readText())
    }

    @Test fun pressureOverridesRoundTripIndependentlyAndRejectInvalidCurveRecords() {
        val state = StudioState()
        val prefs = DesktopPreferences(root)
        prefs.restore(state)
        state.presets.defaults = defaults
        val active = defaults.preset.copy(pressure = BrushPressure(false, 2))
        defaults.copy(preset = active).applyTo(state)
        val saved = another.copy(preset = another.preset.copy(pressure = BrushPressure(curve = 1)))
        state.presets.edits[saved.filename] = saved
        prefs.save(state)
        val next = StudioState().also(DesktopPreferences(root)::restore)
        assertEquals(active.pressure, next.activePreset?.pressure)
        assertEquals(saved, next.presets.edits[saved.filename])
        val old = DesktopBrushRecord.encode(defaults)
        assertNull(assertNotNull(DesktopBrushRecord.decode(defaults.filename, old)).preset.pressure)
        for (invalid in listOf("true,-1", "false,4", "bad,3", "true", "true,1,2")) {
            assertNull(DesktopBrushRecord.decode(defaults.filename, "pressure=$invalid\n$old"))
        }
    }
}
