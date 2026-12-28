// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.TypographyConfig
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

class DesktopFontStoreTest {
    private val root = Files.createTempDirectory("reverie-font-").toFile()
    private val folder = root.resolve("custom_fonts")
    private val store = DesktopFontStore(root)

    private fun sample(): File {
        val file = root.resolve("书写 示例.TTF")
        checkNotNull(javaClass.getResourceAsStream("/fonts/LXGWWenKaiLite-Regular.ttf")).use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        return file
    }

    @AfterTest fun clean() {
        if (Files.isSymbolicLink(folder.toPath())) Files.delete(folder.toPath())
        root.deleteRecursively()
    }

    @Test fun importedFontIsStoredByContentWithAnIndependentLabelAndEditableOnAnotherLaunch() {
        assertTrue(store.list().isEmpty())
        val source = sample()
        val item = store.importFont(source)
        assertEquals("书写 示例", item.displayName)
        assertTrue(item.id.startsWith("custom_") && !item.id.contains(item.displayName))
        val renamed = root.resolve("renamed.ttf")
        assertTrue(source.renameTo(renamed))
        assertEquals(item, store.importFont(renamed))
        assertTrue(assertNotNull(store.bytes(item.id)).contentEquals(renamed.readBytes()))
        renamed.writeText("unrelated changes")

        val restored = DesktopFontStore(root)
        assertEquals(listOf(item), restored.list())
        assertNotNull(restored.resolve(item.id))
        val config = TypographyConfig(text = "字体 42", posX = 8f, posY = 10f, fontSize = 32f)
        val custom = config.copy(fontFamilyName = item.id, fontPath = renamed.absolutePath)
        val expected = DesktopTypography.render(listOf(config), 200, 80, 1.0)
        assertTrue(expected.any { it != 0 })
        assertContentEquals(expected, DesktopTypography.render(listOf(custom), 200, 80, 1.0, restored::resolve))
        assertTrue(restored.delete(item.id))
        assertFalse(restored.delete(item.id))
        assertEquals("unrelated changes", renamed.readText())
        assertNull(store.resolve(item.id))
        assertNull(store.bytes(item.id))
        assertTrue(store.list().isEmpty())
    }

    @Test fun malformedOversizedAndUnsupportedSourcesNeverCreateRecords() {
        for (extension in listOf("ttf", "otf", "ttc", "exe")) {
            val invalid = root.resolve("bad.$extension").apply { writeText("invalid") }
            assertFailsWith<IOException> { store.importFont(invalid) }
            assertEquals("invalid", invalid.readText())
        }
        val oversized = root.resolve("huge.ttf")
        RandomAccessFile(oversized, "rw").use { it.setLength(64L * 1024 * 1024 + 1) }
        assertFailsWith<IOException> { store.importFont(oversized) }
        assertTrue(store.list().isEmpty())
    }

    @Test fun invalidIdsAndChangedFilesCannotBeOpenedDeletedOrOverwrittenByImport() {
        val source = sample()
        val item = store.importFont(source)
        for (id in listOf("../" + source.name, source.path, "system:sans", item.id + ":stream", "custom_../a")) {
            assertNull(store.bytes(id))
            assertNull(store.resolve(id))
            assertFalse(store.delete(id))
        }
        val record = folder.listFiles()!!.single()
        val foreign = folder.resolve("custom_" + "f".repeat(64) + ".font")
        record.copyTo(foreign)
        assertEquals(listOf(item), store.list())
        assertFalse(store.delete(foreign.nameWithoutExtension))
        record.writeText("foreign file")
        assertNull(store.resolve(item.id))
        assertTrue(store.list().isEmpty())
        assertFalse(store.delete(item.id))
        assertFailsWith<IOException> { store.importFont(source) }
        assertEquals("foreign file", record.readText())
        assertTrue(source.length() > 0)
        assertTrue(foreign.isFile)
    }

    @Test fun symbolicLinksCannotRedirectReadsImportsOrDeletion() {
        val real = root.resolve("real").apply { mkdirs() }
        val source = sample()
        val other = DesktopFontStore(real)
        val item = other.importFont(source)
        val target = real.resolve("custom_fonts")
        val windows = System.getProperty("os.name").startsWith("Windows")
        try {
            Files.createSymbolicLink(folder.toPath(), target.toPath())
        } catch (error: IOException) {
            if (!windows) throw error
        }
        if (windows) assumeTrue("Symbolic links unavailable", Files.isSymbolicLink(folder.toPath()))
        assertNull(store.resolve(item.id))
        assertTrue(store.list().isEmpty())
        assertFalse(store.delete(item.id))
        assertFailsWith<IOException> { store.importFont(source) }
        Files.delete(folder.toPath())
        folder.mkdirs()
        val original = target.listFiles()!!.single()
        val link = folder.resolve(original.name)
        Files.createSymbolicLink(link.toPath(), original.toPath())
        assertNull(store.bytes(item.id))
        assertFalse(store.delete(item.id))
        assertFailsWith<IOException> { store.importFont(source) }
        assertTrue(Files.isSymbolicLink(link.toPath()))
        assertEquals(listOf(item), other.list())
    }
}
