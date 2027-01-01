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

    private val options = RasterBrushSettings(.29f, 5f, .21f, false, StampPreset(32f, .6f, .8f, .33f, .43f, .47f))

    @Test fun factoryOverridesMergeAcrossWindowsAndRejectSimultaneousChangesToTheSameBrush() {
        val first = DesktopBrushStore(root)
        val second = DesktopBrushStore(root)
        val left = StudioPresets().also(first::restore)
        val right = StudioPresets().also(second::restore)
        left.raster.edits[factory] = options
        first.save(left)
        val charcoal = "h)_Charcoal_pencil_large.kpp"
        right.raster.edits[charcoal] = options.copy(angle = 90f)
        second.save(right)
        right.raster.edits[factory] = options.copy(angle = 45f)
        assertFailsWith<IOException> { second.save(right) }
        val restored = StudioPresets().also(DesktopBrushStore(root)::restore)
        assertEquals(mapOf(factory to options, charcoal to options.copy(angle = 90f)), restored.raster.edits.toMap())
    }

    @Test fun deletingACopyConflictsWithItsFirstDabOrSliderEditInEitherSaveOrder() {
        for (deleteFirst in listOf(true, false)) for (slider in listOf(true, false)) {
            val dir = root.resolve("case-$deleteFirst-$slider").also { it.mkdir() }
            DesktopBrushStore(dir).save(StudioPresets().also { it.catalog = catalog })
            val first = DesktopBrushStore(dir)
            val second = DesktopBrushStore(dir)
            val deleting = StudioPresets().also(first::restore)
            val editing = StudioPresets().also(second::restore)
            deleting.catalog = BrushCatalog()
            val key = StudioPresetKey(StudioTool.Brush, copy)
            if (slider) editing.parameters[key] = StudioPresetParameters(44f, .8f, .57f)
            else editing.raster.edits[copy] = options
            if (deleteFirst) {
                first.save(deleting)
                assertFailsWith<IOException> { second.save(editing) }
            } else {
                second.save(editing)
                assertFailsWith<IOException> { first.save(deleting) }
            }
            val restored = StudioPresets().also(DesktopBrushStore(dir)::restore)
            val kept = if (deleteFirst) deleting else editing
            assertEquals(kept.catalog, restored.catalog)
            assertEquals(kept.parameters.toMap(), restored.parameters.toMap())
            assertEquals(kept.raster.edits.toMap(), restored.raster.edits.toMap())
        }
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
