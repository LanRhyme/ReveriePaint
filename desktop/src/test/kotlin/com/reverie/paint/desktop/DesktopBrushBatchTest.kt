// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopBrushBatchTest {
    private val root = createTempDirectory("brush-batch").toFile()

    @AfterTest fun close() {
        root.deleteRecursively()
    }

    private fun sample(index: Int, label: String = "Ink"): File {
        val file = root.resolve("$index/$label.png")
        file.parentFile.mkdirs()
        val image = BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(index, index, 0xff000000.toInt())
        assertTrue(ImageIO.write(image, "png", file))
        return file
    }

    @Test fun identicalContentKeepsFirstLabelAndDifferentContentSurvivesNameCollisions() {
        val first = sample(0)
        val duplicate = sample(0, "Alias")
        val second = sample(1)
        for (pattern in listOf(true, false)) {
            fun open() = DesktopBrushAssetStore(root, if (pattern) "patterns" else "brushes", pattern) { null }
            val assets = open().installBatch(listOf(first, second, duplicate))
            assertEquals(2, assets.size)
            assertEquals("Ink", assets.first().label)
            assertTrue(assets.last().label.startsWith("Ink_"))
            assertEquals(assets.reversed(), open().installBatch(listOf(second, duplicate)))
            assertEquals(assets.associate { it.filename to it.label }, open().restore())
        }
    }

    @Test fun invalidLastFileAndOverfullSelectionLeaveExistingLibraryAlone() {
        val tips = DesktopBrushAssetStore(root, "brushes", false) { null }
        val old = tips.install(sample(0))
        val next = sample(1)
        val broken = root.resolve("missing.abr").apply { writeBytes(byteArrayOf(1)) }
        assertFailsWith<FileFailure> { tips.installBatch(listOf(next, broken)) }
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { tips.installBatch(List(65) { next }) }.issue)
        assertEquals(mapOf(old.filename to old.label), tips.restore())
    }

    @Test fun lateRuntimeConflictRollsBackBothCopiesWithoutRemovingPreexistingFiles() {
        val runtime = root.resolve("runtime").apply { mkdir() }
        val store = DesktopBrushAssetStore(root, "brushes", false) { runtime.toPath() }
        val original = sample(0)
        val old = store.install(original)
        val before = runtime.resolve(old.filename).readBytes()
        val last = sample(2)
        val separate = DesktopBrushAssetStore(root, "reference", false) { null }
        val collision = runtime.resolve(separate.install(last).filename)
        val bytes = byteArrayOf(1, 2, 3)
        collision.writeBytes(bytes)
        val error = assertFailsWith<FileFailure> { store.installBatch(listOf(original, sample(1), last)) }
        assertEquals(FileError.CHANGED, error.issue)
        assertEquals(setOf(old.filename, collision.name), runtime.list()!!.toSet())
        assertContentEquals(bytes, collision.readBytes())
        assertContentEquals(before, runtime.resolve(old.filename).readBytes())
        assertEquals(mapOf(old.filename to old.label), store.restore())
        assertEquals(1, root.resolve("brushes").list()!!.size)
    }
}
