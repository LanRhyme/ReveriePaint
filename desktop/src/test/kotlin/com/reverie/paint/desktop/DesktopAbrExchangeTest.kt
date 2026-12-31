// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.studio.*
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import org.json.JSONObject

/** The bundle codec only compares factory bytes. These tests do not require loading a native paintop. */
class DesktopAbrExchangeTest {
    private val root = createTempDirectory("abr-exchange-").toFile()
    private val local = DesktopBrushAssets(root.resolve("local"))
    private val remote = DesktopBrushAssets(root.resolve("remote"))
    private val file = root.resolve("drawing.revquill")
    private val abr = root.resolve("drawing.ABR").apply { writeBytes(DesktopAbrFixture.guiProof()) }
    private val reference = "test pixel preset".encodeToByteArray()
    private fun exchange(assets: DesktopBrushAssets) = DesktopBrushExchange(
        assets, { listOf(ABR_FACTORY_PRESET) }, { name ->
            if (name == ABR_FACTORY_PRESET) reference.inputStream() else null
        },
    )

    @AfterTest fun close() {
        root.deleteRecursively()
    }

    @Test fun materialAssetsRemainEditableWhenTheReceivingLibraryHasNoOriginalAbr() {
        abr.writeBytes(DesktopAbrFixture.woven())
        val sender = exchange(local)
        val source = sender.read(abr, 3)
        val tip = source.tips.keys.single()
        val paper = source.patterns.keys.single()
        val preset = assertNotNull(source.brushes.last().settings).preset.dynamics
        assertEquals(true, preset.masking)
        assertEquals(listOf("brushes/$tip", "patterns/$paper"), preset.brushResources())
        for (field in listOf("MaskSpacing=0.03", "MaskAngle=315.0", "TextureMinimum=0.08", "TextureSoft=1")) {
            assertContains(preset.encoded, "@$field")
        }
        sender.write(file, BrushBundleDetails("Paper"), source)
        val restored = exchange(remote).read(file, 3)
        assertEquals(source.tips, restored.tips)
        assertEquals(source.patterns, restored.patterns)
        assertEquals(source.brushes.map { it.settings }, restored.brushes.map { it.importedDefaults })
        assertContentEquals(local.patterns.archive(paper), remote.patterns.archive(paper))
        assertContentEquals(local.tips.archive(tip), remote.tips.archive(tip))
    }

    @Test fun changingTipAndDiameterKeepsTheOriginalTipAvailableForResetAfterRoundTrip() {
        val sender = exchange(local)
        val pack = sender.read(abr, 3)
        val slant = pack.brushes.first()
        val nib = pack.brushes[1]
        val original = assertNotNull(nib.importedDefaults)
        val replacement = assertNotNull(slant.settings).copy(size = 79f)
        val edited = nib.copy(settings = replacement)
        val transfer = pack.copy(brushes = listOf(edited))
        sender.write(file, BrushBundleDetails("Pens"), transfer)
        val decoded = exchange(remote).read(file, 1)
        assertEquals(transfer.tips, decoded.tips)
        assertEquals(1, remote.tips.restore().size)
        assertEquals(original, decoded.brushes.single().importedDefaults)
        assertEquals(replacement, decoded.brushes.single().settings)
        assertNull(decoded.brushes.single().copy.credits)
        assertEquals(original.preset.dynamics.brushResources().single(), "brushes/" + decoded.tips.keys.single())
    }

    @Test fun unmodifiedImportCarriesOneEffectiveRecordAndAResetMarker() {
        val sender = exchange(local)
        val pack = sender.read(abr, 3)
        sender.write(file, BrushBundleDetails("Pens"), pack)
        ZipFile(file).use { zip ->
            val manifest = zip.getInputStream(zip.getEntry(ReverieBrushManifest.PATH)).use { it.readBytes() }
            val data = ReverieBrushManifest.decode(manifest)
            assertEquals(3, data.length())
            for (id in data.keys()) {
                val desktop = data.getJSONObject(id).getJSONObject("desktop")
                assertTrue(desktop.has("settings"))
                assertTrue(desktop.getBoolean("reset_to_settings"))
                assertFalse(desktop.has("imported_defaults"))
            }
        }
        val restored = exchange(remote).read(file, 3)
        for (entry in restored.brushes) {
            val old = pack.brushes.single { it.copy.name == entry.copy.name }
            assertEquals(old.settings, entry.settings)
            assertEquals(old.importedDefaults, entry.importedDefaults)
        }
        assertEquals(pack.tips, restored.tips)
        assertEquals(1, restored.tips.size)
    }

    private fun corrupt(change: (JSONObject) -> Unit) {
        val forged = root.resolve("forged.revquill")
        ZipFile(file).use { zip ->
            ZipOutputStream(forged.outputStream()).use { out ->
                for (entry in zip.entries()) {
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    out.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == ReverieBrushManifest.PATH) {
                        val data = ReverieBrushManifest.decode(bytes)
                        change(data.getJSONObject(data.keys().next()).getJSONObject("desktop"))
                        out.write(ReverieBrushManifest.encode(data))
                    } else out.write(bytes)
                    out.closeEntry()
                }
            }
        }
        val error = assertFailsWith<FileFailure> { exchange(remote).read(forged, 3) }
        assertEquals(FileError.DAMAGED, error.issue)
        assertTrue(remote.tips.restore().isEmpty())
    }

    @Test fun malformedAndAmbiguousDefaultsAreRejectedBeforeRegisteringResources() {
        val sender = exchange(local)
        sender.write(file, BrushBundleDetails("Pens"), sender.read(abr, 3))
        corrupt { it.remove("settings") }
        corrupt { it.put("imported_defaults", it.getString("settings")) }
        corrupt { it.put("reset_to_settings", "true") }
        corrupt {
            it.remove("reset_to_settings")
            it.put("imported_defaults", "invalid")
        }
    }

    @Test fun unknownOrChangedSourcesAreNeverTreatedAsLocalFactoryPresets() {
        val sender = exchange(local)
        val pack = sender.read(abr, 3)
        sender.write(file, BrushBundleDetails("Pens"), pack)
        val missing = DesktopBrushExchange(remote, { emptyList() })
        assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { missing.read(abr, 3) }.issue)
        val changed = DesktopBrushExchange(remote, { listOf(ABR_FACTORY_PRESET) }, { byteArrayOf(1).inputStream() })
        assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { changed.read(file, 3) }.issue)
        assertTrue(remote.tips.restore().isEmpty())
    }
}
