// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.TemplateEdit
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*

class DesktopTemplateStoreTest {
    private val directory = Files.createTempDirectory("templates-test").toFile()
    private val store = DesktopTemplateStore(directory)
    private val input = File(directory, "原稿.png").also {
        ImageIO.write(BufferedImage(32, 64, BufferedImage.TYPE_INT_ARGB), "png", it)
    }

    @AfterTest fun clean() {
        directory.deleteRecursively()
    }

    @Test fun importAndExportUseIndependentCopiesAndNeverOverwriteExistingArtwork() {
        val original = input.readBytes()
        val first = store.importFile(input, "画册").templates.single()
        assertEquals(32, first.width)
        assertEquals(64, first.height)
        val copy = File(first.filePath)
        assertNotEquals(copy, input)
        assertContentEquals(original, copy.readBytes())
        val other = store.importFile(input, "画册").templates.first()
        val ids = setOf(first.id, other.id)
        store.edit(TemplateEdit.Rename(other.id, "../原稿"))
        val changed = store.edit(TemplateEdit.Move(ids, "海报"))
        assertEquals(changed, DesktopTemplateStore(directory).load())
        input.writeText("independent edits")
        store.export(ids, directory)
        assertEquals("independent edits", input.readText())
        for (n in 2..3) assertContentEquals(original, File(directory, "原稿 ($n).png").readBytes())
        store.edit(TemplateEdit.Delete(ids))
        assertFalse(copy.exists())
        assertFalse(File(other.filePath).exists())
        assertTrue(store.load().templates.isEmpty())
        assertEquals("independent edits", input.readText())
    }

    @Test fun importReturnsThePublishedNameEvenIfTheCurrentSearchHidesTheCard() {
        val first = store.importFile(input, "Sketch").templates.single()
        val next = input.copyTo(File(directory, "画布 01.副本.png"))
        val updated = store.importFile(next, "Sketch")
        assertEquals("画布 01.副本", updated.templates.first().name)
        assertEquals(updated.templates.first(), store.load().templates.first())
        assertEquals(listOf(first), updated.filtered("Sketch", "原稿"))
    }

    @Test fun anInvalidDocumentDoesNotEnterTheIndexOrLeaveAFileBehind() {
        val old = store.importFile(input, "Sketch")
        input.writeText("invalid")
        assertFailsWith<IOException> { store.importFile(input, "Bad") }
        assertEquals(old, store.load())
        assertEquals(1, File(directory, "templates").listFiles().orEmpty().count { it.extension == "png" })
    }

    @Test fun aCorruptIndexCannotDeleteAnExternalFileOrBeReplacedWithAnEmptyLibrary() {
        val item = store.importFile(input, "Sketch").templates.single()
        val index = directory.resolve("templates/templates_meta.json")
        val corrupted = index.readText().replace(item.id, "../external")
        index.writeText(corrupted)
        assertFailsWith<IOException> { store.edit(TemplateEdit.Delete(setOf("../external"))) }
        assertFailsWith<IOException> { store.importFile(input, "Sketch") }
        assertTrue(File(item.filePath).isFile)
        assertTrue(input.isFile)
        assertEquals(corrupted, index.readText())
    }
}
