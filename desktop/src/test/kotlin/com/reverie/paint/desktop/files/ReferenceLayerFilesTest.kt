// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.DesktopTemplateStore
import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.readEntry
import com.reverie.paint.model.TemplateCategories
import com.reverie.paint.studio.create.TemplateDetails
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONObject

class ReferenceLayerFilesTest {
    private val root = Files.createTempDirectory("reference-layers").toFile()
    private val paperId = "a4526108-a9cf-4189-872b-2af1257354f5"
    private val reference = "91757792-79d1-4abd-a27f-8c4eaa701619"
    private val other = "6bfd7da8-6e5f-4404-aa18-1b589820d293"
    private val ink = intArrayOf(0xffaabbcc.toInt(), -1, 0)

    @AfterTest
    fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun create() {
        val layers = listOf(
            LayerInfo(0, "Paper", true, 255, locked = true, alphaLocked = true, isBackground = true, uuid = paperId),
            LayerInfo(0, "Same", false, 85, locked = true, isReference = true, uuid = reference),
            LayerInfo(0, "Same", true, 255, uuid = other),
        )
        assertTrue(Core.replaceDocument(3, 1, layers, arrayOf(IntArray(3) { -1 }, ink, IntArray(3)), 2))
    }

    private fun verify() {
        val layers = Core.info().layers
        assertEquals(paperId, layers.single { it.isBackground }.uuid)
        val selected = layers.single { it.isReference }
        assertEquals(reference, selected.uuid)
        assertFalse(selected.visible)
        assertEquals(85, selected.opacity)
        val samples = IntArray(3)
        assertTrue(Core.readLayer(layers.indexOf(selected), samples))
        assertContentEquals(ink, samples)
    }

    @Test
    fun androidReferenceTracksTheSameHiddenLayerAfterReorderAndSurvivesTemplatesAndRecovery() {
        create()
        val android = File(root, "android.revp")
        DocumentFiles.save(android)
        val original = android.entries()
        val meta = JSONObject(original.getValue("meta.json").decodeToString())
        assertEquals(reference, meta.getString("reference_layer_uuid"))
        meta.put("appName", "ReveriePaint")
        meta.remove("desktopWhiteBackground")
        meta.remove("desktopBackgroundLayer")
        android.replaceEntries(original + ("meta.json" to meta.toString().encodeToByteArray()))
        assertTrue(Core.newDocument(1, 1))
        assertFalse(DocumentFiles.open(android))
        verify()
        assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { DocumentFiles.save(android) }.issue)
        assertTrue(Core.moveLayer(2, 1))
        assertTrue(Core.info().layers.last().isReference)
        val store = DesktopTemplateStore(root)
        for (ext in listOf("ora", "revp")) {
            val output = File(root, "reference.$ext")
            DocumentFiles.save(output)
            assertTrue(DocumentFiles.open(output))
            verify()
            DocumentFiles.save(output)
            store.capture(TemplateDetails(ext, TemplateCategories.UNCATEGORIZED, ""), 300, structured = ext == "ora")
            val template = store.load().templates.single { it.name == ext }
            assertTrue(DocumentFiles.open(File(template.filePath)))
            verify()
        }
        RecoveryStore(root).use { it.checkpoint() }
        assertTrue(Core.newDocument(1, 1))
        RecoveryStore(root).use { assertTrue(DocumentFiles.open(it.abandoned().single())) }
        verify()
        val psd = File(root, "copy.psd")
        assertEquals(FileError.PSD_FEATURES, assertFailsWith<FileFailure> { DocumentFiles.export(psd) }.issue)
        assertFalse(psd.exists())
    }

    @Test
    fun markingAWhiteBottomLayerAllocatesAStableIdAndForcesSeparateAndroidPaper() {
        val bottom = LayerInfo(0, "Not paper", true, 255, locked = true, alphaLocked = true)
        val layers = listOf(bottom, LayerInfo(0, "Ink", true, 255))
        assertTrue(Core.replaceDocument(3, 1, layers, arrayOf(IntArray(3) { -1 }, ink), 1))
        assertTrue(Core.setReferenceLayer(Core.info().layers.first().id, true))
        val id = checkNotNull(Core.info().layers.first().uuid)
        val file = File(root, "bottom.revp")
        repeat(2) {
            DocumentFiles.save(file)
            val meta = JSONObject(file.entries().getValue("meta.json").decodeToString())
            assertEquals(id, meta.getString("reference_layer_uuid"))
            assertEquals(3, meta.getInt("layerCount"))
        }
        assertTrue(DocumentFiles.open(file))
        assertEquals(2, Core.info().layers.size)
        assertEquals(id, Core.info().layers.first().uuid)
        assertTrue(Core.info().layers.first().isReference)
        assertFalse(Core.info().layers.first().isBackground)
    }

    @Test
    fun conflictingReferencesDoNotInstallOrOverwritePartialDocuments() {
        create()
        val file = File(root, "bad.revp")
        val ora = File(root, "bad.ora")
        DocumentFiles.save(file)
        DocumentFiles.save(ora)
        assertTrue(Core.newDocument(8, 2))
        val current = Core.info()
        fun reject(target: File, entries: Map<String, ByteArray>) {
            target.replaceEntries(entries)
            val before = target.readBytes()
            assertFailsWith<FileFailure> { DocumentFiles.open(target) }
            assertEquals(current, Core.info())
            assertFailsWith<FileFailure> { DocumentFiles.save(target) }
            assertContentEquals(before, target.readBytes())
        }
        val original = file.entries()
        val text = original.getValue("meta.json").decodeToString()
        val xml = original.getValue("layers.xml").decodeToString()
        reject(file, original - "layers.xml")
        for (wrong in listOf("", "bad", 1234, paperId, reference.uppercase(), "11111111-1111-1111-1111-111111111111")) {
            val meta = JSONObject(text).put("reference_layer_uuid", wrong)
            reject(file, original + ("meta.json" to meta.toString().encodeToByteArray()))
        }
        for (invalid in listOf(xml.replace(other, reference), xml.replace(other, reference.uppercase()))) {
            reject(file, original + ("layers.xml" to invalid.encodeToByteArray()))
        }
        val base = ora.entries()
        val stack = base.getValue("stack.xml").decodeToString()
        for (invalid in listOf(
            stack.replace(other, reference),
            stack.replace("reverie:reference=\"true\"", "reverie:reference=\"1\""),
            stack.replace("reverie:background=", "reverie:reference=\"true\" reverie:background="),
        )) reject(ora, base + ("stack.xml" to invalid.encodeToByteArray()))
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
