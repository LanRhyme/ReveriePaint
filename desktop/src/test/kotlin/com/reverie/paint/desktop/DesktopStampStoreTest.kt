// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.desktop.files.readTips
import com.reverie.paint.desktop.files.writeTip
import com.reverie.paint.studio.StudioStamps
import com.reverie.paint.studio.StudioState
import java.awt.image.BufferedImage
import java.io.IOException
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopStampStoreTest {
    private val home = createTempDirectory("reverie-tips-").toFile()
    private val mask = byteArrayOf(0, 0x7f, -1)
    private val tip = ImportedTip("铅笔 ✎", 3, 1, mask, .35f, 25f)
    private val file = home.resolve("tips.dat")

    @AfterTest fun cleanup() { home.deleteRecursively() }

    @Test fun maskAndSelectionRoundTripIndependentlyFromOtherBrushSettings() {
        val source = StudioState()
        val prefs = DesktopPreferences(home)
        assertTrue(prefs.stampStore.install(source.stamps, StampImport.prepare(listOf(tip))))
        val id = assertNotNull(source.stamps.selectedId)
        prefs.save(source)
        val restored = DesktopPreferences(home)
        val state = StudioState().also { restored.restore(it) }
        assertEquals(id, state.stamps.selectedId)
        val item = assertNotNull(state.stamps.current)
        assertEquals(tip.name, item.name)
        assertEquals(tip.angle, item.angle)
        assertEquals(tip.spacing, item.spacing)
        assertEquals(127f / 255, item.preview.toPixelMap()[1, 0].alpha, .01f)
        assertContentEquals(mask, restored.stampStore.mask(id))
        val edit = item.copy(name = "石墨", spacing = 1.5f, angle = -33f)
        state.stamps.restore(listOf(edit), id)
        restored.save(state)
        val reloaded = DesktopPreferences(home)
        val again = StudioState().also { reloaded.restore(it) }
        val exported = assertNotNull(reloaded.stampStore.export(assertNotNull(again.stamps.current)))
        assertContentEquals(mask, exported.mask)
        assertEquals("石墨", exported.name)
        assertEquals(-33f, exported.angle)
        assertEquals(1.5f, exported.spacing)
        again.stamps.restore(emptyList(), null)
        reloaded.save(again)
        assertNull(reloaded.stampStore.mask(id))
        val empty = StudioState()
        DesktopPreferences(home).restore(empty)
        assertTrue(empty.stamps.items.isEmpty())
    }

    @Test fun theCursorRetainsASingleMissingPixelThatTheDownsampledPreviewFillsIn() {
        val width = 192
        val coverage = ByteArray(width * width) { -1 }
        coverage[width * 96 + 96] = 0
        val ring = tip.copy(width = width, height = width, mask = coverage)
        val prefs = DesktopPreferences(home)
        val state = StudioState()
        assertTrue(prefs.stampStore.install(state.stamps, StampImport.prepare(listOf(ring))))
        prefs.save(state)
        val restored = StudioState().also { DesktopPreferences(home).restore(it) }
        for (item in listOf(state, restored)) {
            val stamp = assertNotNull(item.stamps.current)
            assertTrue(stamp.preview.width < width)
            val outline = assertNotNull(stamp.outline)
            assertFalse(outline.isInitialized())
            assertEquals(2, outline.value.size)
            assertTrue(outline.value.all { it.size == 8 })
        }
    }

    @Test fun alphaMaskSurvivesPngImportPreviewSettingsAndGbrExport() {
        val png = home.resolve("印章 🌙.png")
        val image = BufferedImage(512, 2, BufferedImage.TYPE_INT_ARGB)
        for (y in 0..1) for (x in 0..511) image.setRGB(x, y, (x / 2 shl 24) or 0x226688)
        assertTrue(ImageIO.write(image, "png", png))
        val store = DesktopStampStore(home)
        val library = StudioStamps()
        val batch = StampImport.prepare(readTips(png))
        assertTrue(store.install(library, batch))
        val item = assertNotNull(library.current)
        assertEquals(96, item.preview.width)
        assertEquals(1, item.preview.height)
        assertEquals(.5f, item.preview.toPixelMap()[48, 0].alpha, .02f)
        library.restore(listOf(item.copy(spacing = .42f, angle = 80f)), item.id)
        store.save(library)
        val fresh = DesktopStampStore(home)
        fresh.restore(library)
        val gbr = home.resolve("导出.gbr")
        writeTip(gbr, assertNotNull(fresh.export(library.items.single())))
        val decoded = readTips(gbr).single()
        assertEquals("印章 🌙", decoded.name)
        assertEquals(.42f, decoded.spacing)
        assertEquals(0f, decoded.angle)
        assertContentEquals(ByteArray(1024) { (it % 512 / 2).toByte() }, decoded.mask)
    }

    @Test fun invalidAndExcessiveImportsLeaveEarlierMasksAvailable() {
        val store = DesktopStampStore(home)
        val state = StudioStamps()
        assertTrue(store.install(state, StampImport.prepare(listOf(tip))))
        val first = assertNotNull(state.current)
        val tooMany = StampImport.prepare(List(64) { tip })
        assertFalse(store.install(state, tooMany))
        assertEquals(listOf(first), state.items)
        assertContentEquals(mask, store.mask(first.id))
        for (bad in listOf(
            tip.copy(width = 513), tip.copy(mask = ByteArray(3)), tip.copy(angle = Float.NaN),
            tip.copy(name = ""), tip.copy(spacing = Float.POSITIVE_INFINITY),
        )) {
            assertFailsWith<IOException> { StampImport.prepare(listOf(tip, bad)) }
        }
    }

    @Test fun corruptionIsNeverOverwrittenByStartingOrClosingTheEditor() {
        val store = DesktopStampStore(home)
        val source = StudioStamps()
        assertTrue(store.install(source, StampImport.prepare(listOf(tip))))
        store.save(source)
        val good = file.readBytes()
        for (bad in listOf(
            good.copyOf(8), good + byteArrayOf(17),
            good.copyOf().apply { this[lastIndex] = (last() + 1).toByte() },
        )) {
            file.writeBytes(bad)
            val fresh = DesktopStampStore(home)
            val empty = StudioStamps()
            fresh.restore(empty)
            assertTrue(empty.items.isEmpty())
            assertTrue(fresh.install(empty, StampImport.prepare(listOf(tip))))
            assertFailsWith<IOException> { fresh.save(empty) }
            assertContentEquals(bad, file.readBytes())
        }
    }

    @Test fun twoInstancesEditingTheSameTipPreserveBothVersionsWithoutLosingCoverage() {
        val first = DesktopStampStore(home)
        val second = DesktopStampStore(home)
        val a = StudioStamps()
        val b = StudioStamps()
        assertTrue(first.install(a, StampImport.prepare(listOf(tip))))
        first.save(a)
        second.restore(b)
        val item = a.items.single()
        a.restore(listOf(item.copy(name = "Fine")), item.id)
        b.restore(listOf(b.items.single().copy(name = "Broad")), item.id)
        first.save(a)
        second.save(b)
        assertEquals("Broad", b.current?.name)
        assertNotEquals(item.id, b.selectedId)
        val check = DesktopStampStore(home)
        val merged = StudioStamps()
        check.restore(merged)
        assertEquals(listOf("Fine", "Broad"), merged.items.map { it.name })
        for (entry in merged.items) assertContentEquals(mask, check.mask(entry.id))
    }
}
