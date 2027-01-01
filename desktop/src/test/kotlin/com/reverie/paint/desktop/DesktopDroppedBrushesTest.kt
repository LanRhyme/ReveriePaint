// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.studio.resources.*
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.studio.*
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class DesktopDroppedBrushesTest {
    private val root = Files.createTempDirectory("dropped-brushes").toFile()
    private val prefs = DesktopPreferences(root)
    private val source = "b)_Basic-6_Details.kpp"

    @AfterTest fun close() {
        root.deleteRecursively()
    }

    @Test fun classifyOnlyDesktopBrushFormatsAndSuggestBundleName() {
        val brushes = listOf("Ink.BUNDLE", "Ink.bundle.zip", "Ink.revquill", "Ink.ABR", "Ink.KPP", "Ink.myb").map(::File)
        val docs = listOf(File("Lake.revp"), File("Ink.jpg"))
        assertEquals(brushes to docs, splitHomeDrop(brushes + docs))
        for (file in brushes.take(4)) assertEquals("Ink", recommendedBrushGroup(listOf(file)))
        assertEquals(BrushGroupIds.IMPORTED, recommendedBrushGroup(brushes))
        assertEquals(BrushGroupIds.IMPORTED, recommendedBrushGroup(listOf(brushes.last())))
    }

    @Test fun mixedDropKeepsEachPortableFormatImportableAndPreservesKritaBatchOrder() {
        val files = listOf("a.REVQUILL", "w.abr", "z.kpp", "n.revquill", "b.ABR", "y.myb").map(::File)
        val portable = groupDroppedBrushes(files, krita = false)
        assertEquals(
            listOf(BrushDropFormat.StampBundle, BrushDropFormat.Abr, BrushDropFormat.Library),
            portable.map { it.format },
        )
        assertEquals(listOf(files[0], files[3]), portable[0].files)
        assertEquals(listOf(files[1], files[4]), portable[1].files)
        assertEquals(listOf(files[2], files[5]), portable[2].files)
        val factory = groupDroppedBrushes(files, krita = true).single()
        assertEquals(BrushDropFormat.Library, factory.format)
        assertEquals(files, factory.files)
        assertTrue(groupDroppedBrushes(emptyList(), krita = false).isEmpty())
    }

    @Test fun importingBeforeFirstCanvasAppendsAndPersistsCopiesWithoutActivatingTheBrushEngine() {
        val state = StudioState()
        state.presets.select = { fail("Home has no canvas") }
        assertTrue(state.presets.names.isEmpty())
        val copy = PortableBrush(BrushCopy("Ink", source), null, "Linework")
        val transfer = BrushTransfer(listOf(copy, copy))
        assertFalse(state.importHomeBrushes(transfer, emptyList()))
        assertEquals(BrushCatalog(), state.presets.catalog)
        assertTrue(state.importHomeBrushes(transfer, listOf(source)))
        val result = state.presets.catalog
        assertEquals(setOf("Ink", "Ink (2)"), result.copies.values.map { it.name }.toSet())
        assertEquals("Linework", result.folders.values.single())
        assertEquals(setOf(result.folders.keys.single()), result.assignments.values.toSet())
        assertTrue(state.presets.names.isEmpty())
        assertNull(state.presets.active)
        prefs.saveBrush(prefs.captureBrush(state))
        val restored = StudioState()
        DesktopPreferences(root).restore(restored)
        assertEquals(result.copies, restored.presets.catalog.copies)
        assertEquals(result.folders, restored.presets.catalog.folders)
    }

    @Test fun readRealFactoryPresetAndBundleHonorsDestinationAndWholeBatchCapacity() {
        val preset = root.resolve(source)
        if (!Core.hasKritaBrushes()) {
            val failure = assertFailsWith<FileFailure> {
                readDroppedBrushes(listOf(preset), "Target", prefs.brushAssets, 1)
            }
            assertEquals(FileError.BRUSH_LIBRARY, failure.issue)
            assertEquals(Res.string.brush_library_unavailable, SessionError(Res.string.file_error, failure).description)
            return
        }
        val bundle = root.resolve("Original.revquill")
        val assets = prefs.brushAssets
        val copy = PortableBrush(BrushCopy("Ink", source), null, "Linework")
        DesktopBrushExchange(assets).write(bundle, BrushBundleDetails("Original"), BrushTransfer(listOf(copy)))
        preset.writeBytes(checkNotNull(javaClass.getResourceAsStream("/krita/paintoppresets/$source")).use {
            it.readBytes()
        })
        val files = listOf(bundle, preset)
        val grouped = groupDroppedBrushes(files, krita = true).single()
        assertEquals(BrushDropFormat.Library, grouped.format)
        assertEquals(files, grouped.files)
        assertFailsWith<FileFailure> { readDroppedBrushes(files, "Target", assets, 1) }
        val batch = readDroppedBrushes(files, "Target", assets, 2)
        assertTrue(source in batch.factory)
        assertEquals(listOf("Target", "Target"), batch.transfer.brushes.map { it.group })
        assertTrue(StudioState().importHomeBrushes(batch.transfer, batch.factory))
        preset.writeText("unsupported")
        assertFailsWith<FileFailure> { readDroppedBrushes(files, "Target", assets, 2) }
    }
}
