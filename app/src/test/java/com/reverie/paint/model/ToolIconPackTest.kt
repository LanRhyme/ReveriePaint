/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import com.reverie.paint.model.ToolIconPack.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ToolIconPackTest {
    private val pack = ToolIconPack(Tool.toolbarEntries.map { it.id })
    @get:Rule val cache = TemporaryFolder()

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((path, data) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun read(bytes: ByteArray) = pack.read(bytes.inputStream(), cache.root) {
        it.singleOrNull()?.toInt()
    }

    @Test
    fun `every filename in the guide maps back to its toolbar tool`() {
        val expected = Tool.entries - setOf(Tool.SYMMETRY, Tool.PERSPECTIVE, Tool.PLUGIN)
        val archive = zip(*expected.map { "${it.id}.png" to byteArrayOf(it.ordinal.toByte()) }.toTypedArray())
        val result = read(archive)
        assertEquals(expected.map { it.id }, result.matches.map { it.id })
        assertEquals(expected.map { it.ordinal }, result.matches.map { it.image })
        assertTrue(result.skipped.isEmpty())
        assertTrue(cache.root.listFiles()!!.isEmpty())
    }

    @Test
    fun `mixed folders and case match by filename and malformed images do not hide other tools`() {
        val result = read(
            zip(
                "theme/" to byteArrayOf(),
                "theme/BRUSH.PnG" to byteArrayOf(1),
                "theme/nested/eraser.png" to byteArrayOf(2),
                "smudge.png" to byteArrayOf(1, 2),
                "fill.png" to byteArrayOf(),
                "notes.txt" to byteArrayOf(3),
            ),
        )
        assertEquals(listOf("brush", "eraser"), result.matches.map { it.id })
        assertEquals(
            mapOf("smudge.png" to Reason.INVALID, "fill.png" to Reason.INVALID, "notes.txt" to Reason.UNKNOWN),
            result.skipped.associate { it.path to it.reason },
        )
    }

    @Test
    fun `duplicate targets are all skipped and never decoded`() {
        val archive = zip(
            "brush.png" to byteArrayOf(1),
            "other/Brush.PNG" to byteArrayOf(2),
            "fill.png" to byteArrayOf(3),
        )
        var calls = 0
        val result = pack.read(archive.inputStream(), cache.root) {
            calls++
            it.single().toInt()
        }
        assertEquals(1, calls)
        assertEquals("fill", result.matches.single().id)
        assertEquals(listOf("brush.png", "other/Brush.PNG"), result.skipped.map { it.path })
        assertTrue(result.skipped.all { it.reason == Reason.DUPLICATE })
    }

    @Test
    fun `unsupported names never resolve to brush or overwrite other icon keys`() {
        val names = listOf(
            "bad.png", "brush.jpg", "brush.png.exe", "symmetry.png", "perspective.png", "plugin.png",
            "action:undo.png", "../brush.png", "/eraser.png", "folder\\..\\fill.png", "__MACOSX/brush.png",
        )
        val archive = zip(*names.map { it to byteArrayOf(1) }.toTypedArray())
        val result = pack.read(archive.inputStream(), cache.root) { error("Unexpected image decode") }
        assertTrue(result.matches.isEmpty())
        assertEquals(names, result.skipped.map { it.path })
        assertTrue(result.skipped.all { it.reason == Reason.UNKNOWN })
        assertTrue(read(zip()).matches.isEmpty())
    }

    @Test
    fun `large compressed image is skipped before decoding and the archive count is capped`() {
        val result = read(zip("brush.png" to ByteArray(4 * 1024 * 1024 + 1), "zoom.png" to byteArrayOf(1)))
        assertEquals(Reason.TOO_LARGE, result.skipped.single().reason)
        assertEquals("zoom", result.matches.single().id)
        val tooMany = zip(*(0..256).map { "$it.txt" to byteArrayOf() }.toTypedArray())
        assertThrows(ToolIconPack.TooLarge::class.java) { read(tooMany) }
        assertTrue(cache.root.listFiles()!!.isEmpty())
    }

    @Test
    fun `valid icons survive a corrupt entry with the wrong checksum`() {
        val archive = zip("brush.png" to byteArrayOf(1), "eraser.png" to byteArrayOf(2))
        // Point to the first central directory record using the end-of-central-directory offset.
        val directory = java.nio.ByteBuffer.wrap(archive).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val crcOffset = directory.getInt(archive.size - 6) + 16
        directory.putInt(crcOffset, 0)
        val result = read(archive)
        assertEquals(listOf("eraser"), result.matches.map { it.id })
        assertEquals(listOf(ToolIconPack.Skipped("brush.png", Reason.INVALID)), result.skipped)
    }

    @Test
    fun `aggregate limit stops a highly compressed batch before decoding it all`() {
        val large = ByteArray(4 * 1024 * 1024)
        val archive = zip(*Tool.toolbarEntries.take(9).map { ToolIconPack.filename(it.id) to large }.toTypedArray())
        var calls = 0
        assertThrows(ToolIconPack.TooLarge::class.java) {
            pack.read(archive.inputStream(), cache.root) { calls++ }
        }
        assertEquals(8, calls)
        assertTrue(cache.root.listFiles()!!.isEmpty())
    }

    @Test
    fun `broken archives and interrupted reads leave no temporary files`() {
        val broken = zip("brush.png" to byteArrayOf(1)).dropLast(22).toByteArray()
        assertThrows(IOException::class.java) { read(broken) }
        assertThrows(IOException::class.java) {
            pack.read(zip("brush.png" to byteArrayOf(1)).inputStream(), cache.root) {
                throw IOException("Interrupted")
            }
        }
        assertTrue(cache.root.listFiles()!!.isEmpty())
    }
}
