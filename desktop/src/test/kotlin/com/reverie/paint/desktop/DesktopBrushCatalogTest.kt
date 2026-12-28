// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.model.BrushSizeLimits
import com.reverie.paint.model.BrushSliderSlots
import com.reverie.paint.model.PresetSlider
import com.reverie.paint.studio.*
import java.io.IOException
import java.nio.file.Files
import kotlin.test.*

class DesktopBrushCatalogTest {
    private val root = Files.createTempDirectory("reverie-brush-catalog-").toFile()
    private val factory = "b)_Basic-1.kpp"
    private val folder = "folder_0000000000000001"
    private val copy = "brush_0123456789abcdef.kpp"
    private val catalog = BrushCatalog(
        folders = mapOf(folder to "Water 🖌"),
        copies = mapOf(copy to BrushCopy("Soft / 2", factory)),
        assignments = mapOf(copy to folder, factory to folder),
        folderOrder = listOf(folder, "ink"),
        order = listOf(copy, factory),
        icons = mapOf(factory to "b".repeat(64), copy to "a".repeat(64)),
        sizeLimits = mapOf(copy to BrushSizeLimits(12.0, 107.0)),
    )

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    @Test fun globalAndLocalSliderSlotsSurviveRelaunchWithoutChangingFactoryDefaults() {
        val prefs = DesktopPreferences(root)
        val state = StudioState()
        prefs.restore(state)
        val global = mapOf(PresetSlider.FLOW to List(9) { if (it == 4) .35 else null })
        val slots = mapOf(PresetSlider.SIZE to List<Double?>(9) { null })
        state.globalSliderSlots = global
        state.presets.catalog = catalog.copy(
            slotOverrides = mapOf(factory to BrushSliderSlots(true, slots), copy to BrushSliderSlots(false, slots)),
        )
        prefs.save(state)
        val restored = StudioState()
        DesktopPreferences(root).restore(restored)
        assertEquals(global, restored.globalSliderSlots)
        assertEquals(state.presets.catalog, restored.presets.catalog)
        assertNull(restored.presets.catalog.copies.getValue(copy).input)
    }

    @Test fun folderOrderCopyIdentityOverridesAndSelectionSurviveRelaunch() {
        val prefs = DesktopPreferences(root)
        val state = StudioState()
        prefs.restore(state)
        val settings = StudioPresetSettings(StudioPreset(copy, .3f, 32f, .1f, taper = .5f), 31f, .8f)
        state.presets.catalog = catalog
        state.presets.category = folder
        state.presets.favorites = setOf(copy)
        state.presets.recent = listOf(copy, factory)
        state.presets.edits[copy] = settings
        settings.applyTo(state)
        prefs.save(state)
        val restored = StudioState()
        DesktopPreferences(root).restore(restored)
        assertEquals(catalog, restored.presets.catalog)
        assertEquals(folder, restored.presets.category)
        assertEquals(setOf(copy), restored.presets.favorites)
        assertEquals(listOf(copy, factory), restored.presets.recent)
        assertEquals(settings.preset, restored.activePreset)
        assertEquals(settings, restored.presets.edits[copy])
    }

    @Test fun corruptedIdsPathsAndCopyChainsAreRejected() {
        val text = catalog.toCatalogJson()
        assertEquals(catalog, readBrushCatalog(text))
        assertNull(readBrushCatalog(text.replace(factory, "../other.kpp")))
        assertNull(readBrushCatalog(text.replace("b".repeat(64), "../other.png")))
        assertNull(readBrushCatalog(text.replace("107", "49")))
        assertNull(readBrushCatalog(text.replace(factory, copy)))
        assertNull(readBrushCatalog(text.replace(folder, "all")))
        assertNull(readBrushCatalog(text.replace(copy, "legacy.kpp")))
        assertNull(readBrushCatalog("{}"))
        assertNull(readBrushCatalog("[]"))
    }

    @Test fun conflictingWritesAndCorruptFilesKeepThePreviousCatalog() {
        val first = DesktopBrushStore(root)
        val other = DesktopBrushStore(root)
        val library = StudioPresets()
        first.restore(library)
        val stale = StudioPresets()
        other.restore(stale)
        library.catalog = catalog
        first.save(library)
        stale.catalog = catalog.removeFolder(folder)
        assertFailsWith<IOException> { other.save(stale) }
        val restored = StudioPresets()
        DesktopBrushStore(root).restore(restored)
        assertEquals(catalog, restored.catalog)
        val file = root.resolve("brushes.properties")
        val invalid = "version=2\n@catalog={}\n"
        file.writeText(invalid)
        assertFailsWith<IOException> { other.save(stale) }
        assertEquals(invalid, file.readText())
    }

    @Test fun kritaLoadsOnlyBundledSourcesAndKeepsUserCopyIdentity() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(128, 64, 0))
        try {
            assertNull(loadDesktopPreset(copy, source = "../$factory"))
            assertNull(loadDesktopPreset(copy))
            val saved = StudioPreset(copy, .37f, 12f, .15f)
            val loaded = assertNotNull(loadDesktopPreset(copy, saved, source = catalog.source(copy)))
            assertEquals(copy, loaded.defaults.filename)
            assertEquals(copy, loaded.preset.filename)
            assertEquals(.37f, loaded.preset.flow)
        } finally {
            Core.closeDocument()
        }
    }
}
