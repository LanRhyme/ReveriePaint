// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.*
import com.reverie.paint.studio.*
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import org.json.JSONObject

class DesktopBundledStampsTest {
    private val root = createTempDirectory("bundled-stamps-").toFile()
    private val bundle = DesktopStampBundle(DesktopBrushAssets(root), DesktopStampStore(root))
    private val file = root.resolve("Factory.revquill")
    private val catalog = BrushCatalog()

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    /** Only asset names are rewritten to their content hashes. */
    private fun StudioStamp.normalized(): DesktopTipSettings {
        val settings = assertNotNull(preset)
        val surface = settings.surface?.bindAssets { _, _ -> "asset" }
        return tipSettings().copy(preset = settings.copy(surface = surface))
    }

    @Test fun theFullLibraryIsIndependentOfTheCustomQuotaAndCanBeExportedInOnePass() {
        if (bundledKrita) return
        assertFalse(Core.hasKritaBrushes())
        val names = DesktopBundledStamps.names
        assertTrue(names.size > StudioStamps.MAX_STAMPS)
        assertEquals(names.distinct().sorted(), names)
        assertNull(DesktopBundledStamps.load(catalog, "../" + names.first()))
        val all = names.map { id ->
            val loaded = assertNotNull(DesktopBundledStamps.load(catalog, id), id)
            val stamp = loaded.stamp
            assertEquals(stamp.width * stamp.height, loaded.mask.size, id)
            assertTrue(loaded.mask.any { it != 0.toByte() }, id)
            val preset = assertNotNull(stamp.preset, id)
            assertTrue(preset.valid, id)
            preset.surface?.let {
                if (it.maskTip.isNotEmpty()) assertContains(DesktopNativeLibrary.maskTips, it.maskTip, id)
                if (it.pattern.isNotEmpty()) assertContains(DesktopNativeLibrary.patterns, it.pattern, id)
            }
            PortableBrush(BrushCopy(stamp.name, id), null, catalog.group(id))
        }
        bundle.writePresets(file, BrushBundleDetails("Factory"), BrushTransfer(all))
        val book = bundle.inspect(listOf(file), StudioStamps.MAX_STAMPS)
        assertEquals(names.size, book.choices.size)
        assertTrue(book.needsPicker)
        for (subset in names.indices.chunked(StudioStamps.MAX_STAMPS)) {
            val stage = book.prepare(subset.toSet())
            assertEquals(0, stage.approximate)
            assertEquals(0, stage.skipped)
            assertEquals(subset.size, stage.batch.entries.size)
            for ((index, stamp) in subset.zip(stage.batch.entries)) {
                val id = names[index]
                val original = assertNotNull(DesktopBundledStamps.load(catalog, id))
                assertContentEquals(original.mask, stage.batch.masks.getValue(stamp.id), id)
                assertEquals(original.stamp.normalized(), stamp.normalized(), id)
            }
        }
        assertFalse(root.resolve("tips.dat").exists())
    }

    @Test fun namedCopyCarriesItsOwnDabParametersAttributionAndSliderSlots() {
        if (bundledKrita) return
        assertFalse(Core.hasKritaBrushes())
        val id = assertNotNull(DesktopBundledStamps.initial)
        val credits = BrushCredits("Violet", "1.3", "Pencil", false)
        val copy = BrushCopy("绘画 1", id, credits = credits)
        val slots = BrushSliderSlots(true, mapOf(PresetSlider.FLOW to PresetSlider.FLOW.defaults))
        val options = RasterBrushSettings(.31f, 15f, .23f, false, StampPreset(37f, .45f, .75f, 0f, .4f, .8f))
        val brush = PortableBrush(copy, null, "My tools", slotOverride = slots, raster = options)
        val details = BrushBundleDetails("Travel", "Adobe Valley", "Travel sketches")
        bundle.writePresets(file, details, BrushTransfer(listOf(brush)))
        val content = DesktopBrushArchive.read(file)
        val manifest = ReverieBrushManifest.decode(content.getValue(ReverieBrushManifest.PATH))
        val key = manifest.keys().asSequence().single()
        assertEquals(slots, readBrushInput(manifest.getJSONObject(key)).sliderSlots)
        val metadata = JSONObject(content.getValue(BrushBundleArchive.CREDITS_PATH).decodeToString())
        assertEquals(credits, readBrushCredits(metadata.getJSONObject("presets").getJSONObject(key)))
        val imported = bundle.inspect(listOf(file), 1).prepare().batch.entries.single()
        assertEquals(copy.name, imported.name)
        assertEquals(options.applyTo(imported).tipSettings(), imported.tipSettings())
    }
}
