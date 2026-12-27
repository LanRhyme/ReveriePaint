// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterSelection
import com.reverie.paint.document.readEntry
import com.reverie.paint.document.selectionPath
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject

class StoredSelectionFilesTest {
    private val directory = Files.createTempDirectory("stored-selections").toFile()
    private val first = RasterSelection("one 🪷", " 选区 & <\"🌷\"> ")
    private val second = first.copy(id = "two")
    private val rectangle = ByteArray(15) { if (it % 5 in 1..3 && it < 10) -1 else 0 }
    private val inverse = ByteArray(15) { if (rectangle[it] == 0.toByte()) -1 else 0 }

    @AfterTest
    fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun saveSelections() {
        assertTrue(Core.setSelection(1, 0, 3, 2))
        assertTrue(Core.saveSelection(first.id, first.name))
        assertTrue(Core.invertSelection())
        assertTrue(Core.saveSelection(second.id, second.name))
    }

    private fun verifySelections() {
        assertNull(Core.info().selection)
        assertEquals(listOf(first, second), Core.storedSelections())
        assertContentEquals(rectangle, Core.storedSelectionMask(first.id))
        assertContentEquals(inverse, Core.storedSelectionMask(second.id))
        assertTrue(Core.loadSelection(first.id, 0))
        assertEquals(3, Core.info().selection?.width)
    }

    @Test
    fun editableProjectsKeepGraySamplesAndOrderBetweenFormats() {
        assertTrue(Core.newDocument(5, 3))
        saveSelections()
        for (ext in listOf("revp", "ora")) {
            val file = File(directory, "working.$ext")
            DocumentFiles.save(file)
            ZipFile(file).use { zip ->
                val png = zip.readEntry("selections/selection_000.png")
                assertEquals(8, png[24].toInt())
                assertEquals(0, png[25].toInt())
                assertEquals(255, ImageIO.read(png.inputStream()).raster.getSample(1, 0, 0))
                if (ext == "revp") {
                    val meta = JSONObject(zip.readEntry("meta.json").decodeToString())
                    val item = meta.getJSONArray("storedSelections").getJSONObject(1)
                    assertEquals(second.id, item.getString("id"))
                    assertEquals(second.name, item.getString("name"))
                    assertEquals("selections/selection_001.png", item.getString("file"))
                } else {
                    assertTrue("reverie:stored-selections" in zip.readEntry("stack.xml").decodeToString())
                }
            }
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(file))
            verifySelections()
            DocumentFiles.save(file)
        }
        val psd = File(directory, "working.psd")
        assertEquals(FileError.PSD_FEATURES, assertFailsWith<FileFailure> { DocumentFiles.export(psd) }.issue)
        assertFalse(psd.exists())
    }

    @Test
    fun recoveryPreservesBothLayerMaskAndStoredSelections() {
        val layer = LayerInfo(0, "Masked", true, 255, node = LayerNode(maskEnabled = true))
        val mask = IntArray(15) { 0xff808080.toInt() }
        assertTrue(Core.replaceDocument(5, 3, listOf(layer), arrayOf(IntArray(15) { -1 }), 0, arrayOf(mask)))
        saveSelections()
        RecoveryStore(directory).use { it.checkpoint() }
        assertTrue(Core.newDocument(1, 1))
        RecoveryStore(directory).use { store ->
            assertTrue(DocumentFiles.open(store.abandoned().single()))
            verifySelections()
            val actual = IntArray(mask.size)
            assertTrue(Core.readLayer(0, actual, mask = true))
            assertContentEquals(mask, actual)
        }
    }

    @Test
    fun androidProjectIsImportedAsCopyWithCompleteSelections() {
        val file = File(directory, "android.revp")
        assertTrue(Core.newDocument(5, 3))
        saveSelections()
        DocumentFiles.save(file)
        val entries = file.entries()
        val meta = JSONObject(entries.getValue("meta.json").decodeToString()).put("appName", "ReveriePaint")
        file.replaceEntries(entries + ("meta.json" to meta.toString().encodeToByteArray()))
        assertTrue(Core.newDocument(1, 1))
        assertFalse(DocumentFiles.open(file))
        verifySelections()
        val before = file.readBytes()
        assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { DocumentFiles.save(file) }.issue)
        assertContentEquals(before, file.readBytes())
    }

    @Test
    fun invalidSecondSelectionCannotChangeCurrentImageOrOverwriteSource() {
        for (ext in listOf("revp", "ora")) {
            val file = File(directory, "damaged.$ext")
            assertTrue(Core.newDocument(5, 3))
            saveSelections()
            DocumentFiles.save(file)
            val entries = file.entries()
            val path = selectionPath(1)
            val mask = entries.getValue(path)
            assertTrue(Core.newDocument(7, 2))
            assertTrue(Core.setSelection(1, 0, 2, 1))
            assertTrue(Core.saveSelection("kept", "Prior"))
            val prior = Core.info()
            val kept = Core.storedSelectionMask("kept")
            val invalid = listOf(
                null, mask.copyOf(42), mask.clone().apply { this[lastIndex] = 0 },
                gray(0), gray(1), gray(254), gray(255, width = 4), gray(255, type = BufferedImage.TYPE_INT_ARGB),
            )
            for (bytes in invalid) {
                file.replaceEntries(if (bytes == null) entries - path else entries + (path to bytes))
                val before = file.readBytes()
                assertFailsWith<FileFailure> { DocumentFiles.open(file) }
                assertEquals(prior, Core.info())
                assertEquals(listOf(RasterSelection("kept", "Prior")), Core.storedSelections())
                assertContentEquals(kept, Core.storedSelectionMask("kept"))
                assertFailsWith<FileFailure> { DocumentFiles.save(file) }
                assertContentEquals(before, file.readBytes())
            }
        }
    }

    private fun gray(value: Int, width: Int = 5, type: Int = BufferedImage.TYPE_BYTE_GRAY): ByteArray {
        val image = BufferedImage(width, 3, type)
        image.raster.setSample(0, 0, 0, value)
        return ByteArrayOutputStream().apply { ImageIO.write(image, "png", this) }.toByteArray()
    }

    private fun File.entries() = ZipFile(this).use { zip ->
        zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
    }

    private fun File.replaceEntries(entries: Map<String, ByteArray>) {
        ZipOutputStream(outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }
}
