// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.desktop.files.readTips
import com.reverie.paint.desktop.files.writeTip
import com.reverie.paint.document.LayerBlend
import com.reverie.paint.studio.RasterBrushSettings
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.chooseStamp
import com.reverie.paint.studio.StudioStamps
import com.reverie.paint.studio.StudioState
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.zip.CRC32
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
        assertEquals(0f, item.scatter)
        assertTrue(item.scatterBothAxes)
        assertEquals(127f / 255, item.preview.toPixelMap()[1, 0].alpha, .01f)
        assertContentEquals(mask, restored.stampStore.mask(id))
        val edit = item.copy(name = "石墨", spacing = 1.5f, angle = -33f, scatter = .68f, scatterBothAxes = false)
        state.stamps.restore(listOf(edit), id)
        restored.save(state)
        val reloaded = DesktopPreferences(home)
        val again = StudioState().also { reloaded.restore(it) }
        val selected = assertNotNull(again.stamps.current)
        assertEquals(id, selected.id)
        assertEquals(.68f, selected.scatter)
        assertFalse(selected.scatterBothAxes)
        val exported = assertNotNull(reloaded.stampStore.export(selected))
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

    // Independent fixtures with valid checksums, including semantically invalid scatter data.
    private fun record(scatter: Float? = null, axes: Int = 1): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeInt(if (scatter == null) 0x52505401 else 0x52505402)
            it.writeInt(1)
            it.writeUTF("legacy")
            it.writeUTF(tip.name)
            it.writeShort(tip.width)
            it.writeShort(tip.height)
            it.writeFloat(tip.spacing)
            it.writeFloat(tip.angle)
            if (scatter != null) {
                it.writeFloat(scatter)
                it.writeByte(axes)
            }
            it.write(mask)
            it.writeInt(CRC32().apply { update(bytes.toByteArray()) }.value.toInt())
        }
        return bytes.toByteArray()
    }

    @Test fun finishedImportSurvivesAnInterruptedSessionBeforeTheNextPreferencesSave() {
        val file = home.resolve("Ink.abr").apply { writeBytes(DesktopAbrFixture.guiProof()) }
        val incoming = readAbrStamps(listOf(file), emptyList())
        val nested = home.resolve("new-profile")
        val store = DesktopStampStore(nested)
        val library = StudioStamps()
        val publish = assertNotNull(store.commitImport(library.items, incoming.batch))
        assertTrue(library.items.isEmpty())
        val beforePublish = DesktopStampStore(nested)
        val fresh = StudioStamps().also { beforePublish.restore(it) }
        assertEquals(3, fresh.items.size)
        publish(library)
        assertEquals("Slanted Ink", library.current?.name)
        assertEquals(library.items.map { it.id }, fresh.items.map { it.id })
        for (brush in library.items) {
            val saved = fresh.items.single { it.id == brush.id }
            assertEquals(brush.preset, saved.preset)
            assertContentEquals(store.mask(brush.id), beforePublish.mask(brush.id))
        }
    }

    @Test fun aRejectedOrLockedBatchCannotUpdateTheOpenLibraryOrReplaceTheSavedOne() {
        val store = DesktopStampStore(home)
        val library = StudioStamps()
        val batch = StampImport.prepare(listOf(tip))
        assertNotNull(store.commitImport(library.items, batch)).invoke(library)
        val item = library.current
        val disk = file.readBytes()
        val next = StampImport.prepare(listOf(tip.copy(name = "Extra")))
        withLibraryLock(home.resolve("tips.lock")) {
            assertFailsWith<IOException> { store.commitImport(library.items, next) }
        }
        assertNull(store.commitImport(library.items, batch)) // duplicate IDs
        assertEquals(item, library.current)
        assertNull(store.mask(next.entries.single().id))
        assertContentEquals(disk, file.readBytes())
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertFailsWith<IOException> { store.commitImport(library.items, next) }
        assertContentEquals(byteArrayOf(1, 2, 3), file.readBytes())
        assertEquals(item, library.current)
    }

    @Test fun importKeepsConcurrentAdditionsAndUnpublishedLocalEdits() {
        val left = DesktopStampStore(home)
        val right = DesktopStampStore(home)
        val a = StudioStamps()
        val b = StudioStamps()
        fun insert(store: DesktopStampStore, state: StudioStamps, name: String) {
            val batch = StampImport.prepare(listOf(tip.copy(name = name)))
            assertNotNull(store.commitImport(state.items, batch)).invoke(state)
            assertEquals(name, state.current?.name)
        }
        insert(left, a, "First")
        right.restore(b)
        a.restore(a.items.map { it.copy(angle = 87f) }, a.selectedId)
        insert(right, b, "Second")
        insert(left, a, "Third")
        assertEquals(listOf("First", "Second", "Third"), a.items.map { it.name })
        assertEquals(87f, a.items.first().angle)
        assertTrue(a.items.all { left.mask(it.id)?.contentEquals(mask) == true })
        val fresh = StudioStamps().also { DesktopStampStore(home).restore(it) }
        assertEquals(a.items.map { it.angle }, fresh.items.map { it.angle })
    }

    @Test fun importedDefaultsSurviveRestartWithoutOverwritingLiveEditsUntilExplicitSelection() {
        val preset = StampPreset(61f, .8f, .5f, .1f, .2f, 1f)
        val prefs = DesktopPreferences(home)
        val state = StudioState()
        val entries = StampImport.prepareBrushes(
            listOf(StampSource(tip, preset, .6f, false), StampSource(tip.copy(name = "Plain"))),
        )
        assertTrue(prefs.stampStore.install(state.stamps, entries))
        val id = assertNotNull(state.stamps.selectedId)
        state.chooseStamp(id)
        assertEquals(61f, state.requestedBrushDiameter)
        assertEquals(.8f, state.brushOpacity)
        assertEquals(.5f, state.portableBrushFlow)
        state.restoreBrushDiameter(115f)
        state.brushOpacity = .35f
        state.portableBrushFlow = .2f
        prefs.save(state)
        assertEquals(3, file.readBytes()[3].toInt())
        val restored = DesktopPreferences(home)
        val next = StudioState().also { restored.restore(it) }
        val selected = assertNotNull(next.stamps.current)
        assertEquals(preset, selected.preset)
        assertEquals(.6f, selected.scatter)
        assertFalse(selected.scatterBothAxes)
        assertContentEquals(mask, restored.stampStore.mask(id))
        assertNull(next.stamps.items.last().preset)
        assertEquals(115f, next.requestedBrushDiameter)
        assertEquals(.35f, next.brushOpacity)
        assertEquals(.2f, next.portableBrushFlow)
        next.chooseStamp(next.stamps.items.last().id)
        assertEquals(115f, next.requestedBrushDiameter)
        next.chooseStamp(id)
        assertEquals(61f, next.requestedBrushDiameter)
        assertEquals(.8f, next.brushOpacity)
        assertEquals(.5f, next.portableBrushFlow)
        next.stamps.restore(listOf(next.stamps.items.last()), null)
        restored.save(next)
        assertEquals(1, file.readBytes()[3].toInt())
    }

    @Test fun dynamicAndLegacyBrushesRoundTripTogetherAndFallBackToV3WhenRemoved() {
        val classic = StampPreset(37f, .42f, .75f, .15f, .25f, .37f)
        val dynamic = classic.copy(variation = StampVariation(
            .31f, .17f, .44f, .28f, .5f, .32f, 16, scatterPressure = true, followDirection = false,
            flipXJitter = true, flipYJitter = false,
        ))
        val source = StampImport.prepareBrushes(listOf(
            StampSource(tip, dynamic, .3f, false),
            StampSource(tip.copy(name = "Classic"), classic),
            StampSource(tip.copy(name = "Plain")),
        ))
        val library = StudioStamps()
        val store = DesktopStampStore(home)
        assertTrue(store.install(library, source))
        store.save(library)
        assertEquals(4, file.readBytes()[3].toInt())
        val reload = DesktopStampStore(home)
        val next = StudioStamps().also { reload.restore(it) }
        assertEquals(listOf(dynamic, classic, null), next.items.map { it.preset })
        assertContentEquals(mask, reload.mask(next.items.first().id))
        next.restore(next.items.drop(1), null)
        reload.save(next)
        assertEquals(3, file.readBytes()[3].toInt())
        val legacy = StudioStamps().also { DesktopStampStore(home).restore(it) }
        assertEquals(listOf(classic, null), legacy.items.map { it.preset })
    }

    @Test fun compositeSettingsSurviveBothStoresAndCorruptModesCannotSilentlyBecomePaintOrErase() {
        val preset = StampPreset(16f, 1f, 1f, 0f, 1f, 1f, composite = LayerBlend.Dodge, eraser = true)
        val settings = RasterBrushSettings(.15f, 7f, 0f, true, preset)
        val studio = StudioState()
        val id = "Test.kpp"
        studio.presets.raster.edits[id] = settings
        DesktopBrushStore(home).save(studio.presets)
        val again = StudioState()
        DesktopBrushStore(home).restore(again.presets)
        assertEquals(settings, again.presets.raster.edits[id])
        val store = DesktopStampStore(home)
        val batch = StampImport.prepareBrushes(listOf(StampSource(tip, preset), StampSource(tip.copy(name = "A"))))
        assertTrue(store.install(studio.stamps, batch))
        store.save(studio.stamps)
        val original = file.readBytes()
        assertEquals(8, original[3].toInt())
        DesktopStampStore(home).restore(again.stamps)
        assertEquals(listOf(preset, null), again.stamps.items.map { it.preset })
        val offset = original.toString(Charsets.ISO_8859_1).indexOf("dodge")
        assertTrue(offset > 0)
        for (name in listOf("bogus", "erase", "dodge")) {
            val broken = original.copyOf()
            name.encodeToByteArray().copyInto(broken, offset)
            if (name == "dodge") broken[offset + 5] = 2
            val crc = CRC32().apply { update(broken, 0, broken.size - 4) }
            java.nio.ByteBuffer.wrap(broken).putInt(broken.size - 4, crc.value.toInt())
            file.writeBytes(broken)
            val fresh = StudioStamps().also { DesktopStampStore(home).restore(it) }
            assertTrue(fresh.items.isEmpty())
        }
    }

    @Test fun malformedDabControlsCannotReplaceALibraryEvenWithARecomputedChecksum() {
        val dynamic = StampPreset(32f, 1f, 1f, .1f, .2f, .3f, StampVariation(scatterCount = 4))
        val library = StudioStamps()
        val store = DesktopStampStore(home)
        assertTrue(store.install(library, StampImport.prepareBrushes(listOf(StampSource(tip, dynamic)))))
        store.save(library)
        val source = file.readBytes()
        val start = source.size - 4 - mask.size - 29
        for (kind in 0..4) {
            val broken = source.copyOf()
            val buffer = java.nio.ByteBuffer.wrap(broken)
            when (kind) {
                0 -> buffer.putFloat(start, Float.NaN)
                1 -> buffer.putFloat(start + 16, 1.1f)
                2 -> buffer.put(start + 24, 0)
                3 -> buffer.put(start + 24, 17)
                4 -> buffer.put(start + 28, 2)
            }
            buffer.putInt(broken.size - 4, CRC32().apply { update(broken, 0, broken.size - 4) }.value.toInt())
            file.writeBytes(broken)
            val safe = DesktopStampStore(home)
            val loaded = StudioStamps().also { safe.restore(it) }
            assertTrue(loaded.items.isEmpty())
            assertTrue(safe.install(loaded, StampImport.prepare(listOf(tip))))
            assertFailsWith<IOException> { safe.save(loaded) }
            assertContentEquals(broken, file.readBytes())
        }
    }

    @Test fun badFlagsAndInvalidPressureNeverReplaceAnExistingLibraryEvenWithAValidChecksum() {
        fun recordV3(flag: Int, floor: Float) = ByteArrayOutputStream().also { output ->
            val original = record(.15f).dropLast(mask.size + 4).toByteArray()
            original[3] = 3
            DataOutputStream(output).use { stream ->
                stream.write(original)
                stream.writeByte(flag)
                listOf(20f, .3f, 1f, .2f, .5f, floor).forEach(stream::writeFloat)
                stream.write(mask)
                stream.writeInt(CRC32().apply { update(output.toByteArray()) }.value.toInt())
            }
        }.toByteArray()
        for (broken in listOf(recordV3(2, 1f), recordV3(1, Float.NaN), recordV3(1, -1f), recordV3(1, 1.1f))) {
            file.writeBytes(broken)
            val store = DesktopStampStore(home)
            val library = StudioStamps().also { store.restore(it) }
            assertTrue(library.items.isEmpty())
            assertTrue(store.install(library, StampImport.prepare(listOf(tip))))
            assertFailsWith<IOException> { store.save(library) }
            assertContentEquals(broken, file.readBytes())
        }
    }

    @Test fun legacyDefaultsStayReadableAndAnAxisOnlyChangeSurvivesRestart() {
        val original = record()
        file.writeBytes(original)
        val store = DesktopStampStore(home)
        val state = StudioStamps()
        store.restore(state)
        val old = state.items.single()
        assertEquals(0f, old.scatter)
        assertTrue(old.scatterBothAxes)
        store.save(state)
        assertContentEquals(original, file.readBytes())
        state.restore(listOf(old.copy(scatterBothAxes = false)), old.id)
        store.save(state)
        val fresh = DesktopStampStore(home)
        val restored = StudioStamps().also { fresh.restore(it) }.items.single()
        assertEquals(0f, restored.scatter)
        assertFalse(restored.scatterBothAxes)
        assertContentEquals(mask, fresh.mask(old.id))
    }

    @Test fun corruptionIsNeverOverwrittenByStartingOrClosingTheEditor() {
        val store = DesktopStampStore(home)
        val source = StudioStamps()
        assertTrue(store.install(source, StampImport.prepare(listOf(tip))))
        store.save(source)
        val good = file.readBytes()
        for (bad in listOf(
            good.copyOf(8), good + byteArrayOf(17),
            record(Float.NaN), record(-.1f), record(1.01f), record(.5f, axes = 2),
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
        a.restore(listOf(item.copy(name = "Fine", scatter = .2f)), item.id)
        b.restore(listOf(b.items.single().copy(name = "Broad", scatter = 1f, scatterBothAxes = false)), item.id)
        first.save(a)
        second.save(b)
        assertEquals("Broad", b.current?.name)
        assertNotEquals(item.id, b.selectedId)
        val check = DesktopStampStore(home)
        val merged = StudioStamps()
        check.restore(merged)
        assertEquals(listOf("Fine", "Broad"), merged.items.map { it.name })
        assertEquals(listOf(.2f, 1f), merged.items.map { it.scatter })
        assertEquals(listOf(true, false), merged.items.map { it.scatterBothAxes })
        for (entry in merged.items) assertContentEquals(mask, check.mask(entry.id))
    }
}
