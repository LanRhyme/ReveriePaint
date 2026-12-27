// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BrushPanelViewMode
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
        assertEquals(101f, saved.size)
        assertEquals(modified, PresetDynamics.load(native, saved.preset.dynamics))
        defaults.applyTo(state)
        prefs.save(state)
        val reset = StudioState()
        DesktopPreferences(root).restore(reset)
        assertEquals(setOf(another.filename), reset.presets.edits.keys.toSet())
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
}
