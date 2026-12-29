// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.desktop.files.readReference
import com.reverie.paint.model.ProjectReferences
import com.reverie.paint.model.ReferenceViewState
import com.reverie.paint.studio.ReferenceImage
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import org.junit.Assume.assumeTrue

class DesktopReferenceStoreTest {
    private val root = createTempDirectory("reference-").toFile()
    private val config = root.resolve("config")
    private val directory = config.resolve("project_references")
    private val store = DesktopReferenceStore(config)
    private val project = root.resolve("private-work.rvp")
    private val navigator = DesktopReference(ReferenceViewState(open = true, tab = 1, canvasZoom = 3f), "", null)
    private val empty = DesktopReference(ReferenceViewState(), "", null)

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun record() = directory.listFiles()!!.single { it.extension == "ref" }

    private fun importPreview(source: File): DesktopReference {
        val raster = BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB)
        val pixels = intArrayOf(0xffff0000.toInt(), 0x8000ff00.toInt(), 0, -1, 0xff0000ff.toInt(), 0xff010203.toInt())
        raster.setRGB(0, 0, 3, 2, pixels, 0, 3)
        assertTrue(ImageIO.write(raster, "png", source))
        val view = ReferenceViewState(
            open = true, grayscale = true, flipped = true, tab = 1, collapsed = true,
            zoom = 2.25f, rotation = 90f, panX = 15f, panY = -12f,
            canvasZoom = .5f, canvasRotation = -45f, canvasPanX = -9f, canvasPanY = 20f,
        )
        return DesktopReference(view, source.name, readReference(source))
    }

    private fun ImageBitmap.pixels() = IntArray(width * height).also { readPixels(it) }

    @Test fun privatePreviewSurvivesRestartAndLossOfOriginalWithoutChangingProject() {
        project.writeText("document")
        val source = root.resolve("翻转🌈.png")
        val data = importPreview(source)
        val original = source.readBytes()
        store.write(project, data)
        assertContentEquals(original, source.readBytes())
        assertTrue(source.delete())
        val record = record()
        assertEquals(record.length(), store.cacheBytes())
        assertTrue(record.name.matches(Regex("[0-9a-f]{64}\\.ref")))
        assertFalse(record.readBytes().decodeToString().contains(project.name))
        val reopened = DesktopReferenceStore(config)
        val restored = assertNotNull(reopened.read(root.resolve("other/../private-work.rvp")))
        assertEquals(data.view, restored.view)
        assertEquals(data.name, restored.name)
        val image = assertNotNull(restored.image)
        assertEquals(3, image.width)
        assertEquals(2, image.height)
        assertContentEquals(assertNotNull(data.image).pixels(), image.pixels())
        source.writeText("replacement")
        reopened.forget(project)
        assertNull(store.read(project))
        assertEquals("replacement", source.readText())
        assertEquals("document", project.readText())
    }

    @Test fun readsLegacyRecordWithOrWithoutAnImageAndOnlyWritesAlbums() {
        store.write(project, navigator)
        val path = record()
        val legacy = ByteArrayOutputStream()
        fun header(name: String, side: Int) {
            legacy.reset()
            val crc = CRC32()
            with(DataOutputStream(CheckedOutputStream(legacy, crc))) {
                writeInt(0x52524631)
                write(byteArrayOf(1, 0, 0, 1, 0))
                for (v in floatArrayOf(1f, 0f, 0f, 0f, 3f, 0f, 0f, 0f)) writeFloat(v)
                writeUTF(name)
                writeInt(side)
                writeInt(side)
                writeInt(crc.value.toInt())
            }
        }
        header("", 0)
        path.writeBytes(legacy.toByteArray())
        assertEquals(navigator, store.read(project))
        header("legacy.png", 1)
        val raster = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
        raster.setRGB(0, 0, 0xff345678.toInt())
        assertTrue(ImageIO.write(raster, "png", legacy))
        path.writeBytes(legacy.toByteArray())
        val data = assertNotNull(store.read(project))
        assertEquals(navigator.view, data.view)
        assertEquals("legacy.png", data.images.single().name)
        assertEquals(0xff345678.toInt(), data.images.single().bitmap.pixels().single())
        assertContentEquals(legacy.toByteArray(), path.readBytes())
        store.write(project, data)
        assertEquals(0x52524632, ByteBuffer.wrap(path.readBytes()).int)
        assertEquals(data.name, store.read(project)?.name)
        header("../file.png", 1)
        path.writeBytes(legacy.toByteArray())
        assertFailsWith<IOException> { store.read(project) }
    }

    @Test fun albumKeepsOrderDuplicateLabelsAndPixelsAcrossPanRenameAndRestart() {
        val first = importPreview(root.resolve("one.png"))
        var reads = 0
        val base = ImageBitmap(1, 2)
        val second = object : ImageBitmap by base {
            override fun readPixels(
                buffer: IntArray, startX: Int, startY: Int, width: Int, height: Int, bufferOffset: Int, stride: Int,
            ) {
                reads++
                buffer[0] = -1
                buffer[1] = 0
            }
        }
        val album = first.copy(images = first.images + ReferenceImage(first.name, second))
        store.write(project, album)
        val panned = album.copy(view = album.view.copy(panX = -77f), images = album.images.reversed())
        store.write(project, panned)
        assertEquals(1, reads)
        val target = root.resolve("moved.rvp")
        store.move(project, target)
        assertNull(store.read(project))
        val restored = assertNotNull(DesktopReferenceStore(config).read(target))
        assertEquals(panned.view, restored.view)
        assertEquals(listOf(first.name, first.name), restored.images.map { it.name })
        assertContentEquals(intArrayOf(-1, 0), assertNotNull(restored.image).pixels())
        assertContentEquals(first.images.single().bitmap.pixels(), restored.images.last().bitmap.pixels())
        store.write(target, restored.copy(images = restored.images.drop(1)))
        assertEquals(3, store.read(target)?.images?.single()?.bitmap?.width)
    }

    @Test fun exactCountAcceptedButTooManyOrTooManyDecodedBytesKeepThePreviousRecord() {
        val image = ReferenceImage("image.png", ImageBitmap(1, 1))
        val full = navigator.copy(images = List(ProjectReferences.MAX_IMAGES) { image })
        store.write(project, full)
        val saved = record().readBytes()
        assertEquals(ProjectReferences.MAX_IMAGES, store.read(project)?.images?.size)
        assertFailsWith<IOException> { store.write(project, full.copy(images = full.images + image)) }
        val large = ReferenceImage("large.png", ImageBitmap(2048, 2048))
        val overBudget = List(4) { large } + image
        assertFailsWith<IOException> { store.write(project, navigator.copy(images = overBudget)) }
        assertContentEquals(saved, record().readBytes())
    }

    @Test fun validChecksumDoesNotBypassPathDimensionOrLengthValidation() {
        val data = importPreview(root.resolve("abc.png"))
        store.write(project, data)
        val path = record()
        val valid = path.readBytes()
        // RRF2: magic, five flags and eight floats, then count, UTF name, width, height and length.
        val count = 4 + 5 + 8 * 4
        val label = count + 4 + 2
        val width = label + data.name.length
        fun reject(edit: ByteBuffer.() -> Unit) {
            val bytes = valid.clone()
            val buffer = ByteBuffer.wrap(bytes)
            buffer.edit()
            val crc = CRC32().apply { update(bytes, 0, bytes.size - 4) }
            buffer.putInt(bytes.size - 4, crc.value.toInt())
            path.writeBytes(bytes)
            assertFailsWith<IOException> { store.read(project) }
        }
        reject { putInt(count, ProjectReferences.MAX_IMAGES + 1) }
        reject { put(label, '/'.code.toByte()) }
        reject { putInt(width, 2049) }
        reject { putInt(width, 2) }
        reject { putInt(width + 8, Int.MAX_VALUE) }
    }

    @Test fun corruptSecondFrameCannotBeSilentlyDroppedOrAffectOtherProjects() {
        val other = root.resolve("unrelated.rvp")
        val data = importPreview(root.resolve("two.png"))
        store.write(project, data.copy(images = data.images + data.images))
        val path = record()
        store.write(other, navigator)
        val bytes = path.readBytes()
        // Forge a valid outer CRC around a corrupt IEND chunk of the second PNG.
        bytes[bytes.size - 5] = 0
        val crc = CRC32().apply { update(bytes, 0, bytes.size - 4) }
        ByteBuffer.wrap(bytes).putInt(bytes.size - 4, crc.value.toInt())
        path.writeBytes(bytes)
        assertFailsWith<IOException> { store.read(project) }
        assertContentEquals(bytes, path.readBytes())
        assertEquals(navigator, store.read(other))
    }

    @Test fun defaultsLeaveNoFilesAndCanvasViewNeedsNoImage() {
        assertNull(store.read(project))
        store.write(project, empty)
        store.move(project, root.resolve("other.rvp"))
        store.clear()
        assertEquals(0L, store.cacheBytes())
        assertFalse(config.exists())
        store.write(project, navigator)
        assertEquals(navigator, DesktopReferenceStore(config).read(project))
        store.write(project, empty)
        assertNull(store.read(project))
        assertEquals(0L, store.cacheBytes())
    }

    @Test fun renameAfterMovingTheDocumentPreservesIsolationAndReplacesStaleRecords() {
        val other = root.resolve("subfolder").resolve(project.name)
        val renamed = root.resolve("renamed.rvp")
        val closed = navigator.copy(view = navigator.view.copy(open = false))
        store.write(project, navigator)
        store.write(other, closed)
        store.write(renamed, closed)
        store.move(project, renamed)
        store.move(renamed, renamed)
        assertNull(store.read(project))
        assertEquals(navigator, store.read(renamed))
        assertEquals(closed, store.read(other))
        store.move(project, renamed)
        assertNull(store.read(renamed))
        assertEquals(closed, store.read(other))
        val bytes = record().length()
        val unrelated = directory.resolve("note.ref").apply { writeText("keep") }
        assertEquals(bytes, store.cacheBytes())
        store.clear()
        assertEquals("keep", unrelated.readText())
        assertNull(store.read(other))
        assertEquals(0L, store.cacheBytes())
    }

    @Test fun desktopPathCaseFollowsThePlatform() {
        val upper = root.resolve(project.name.uppercase())
        store.write(project, navigator)
        if (File.separatorChar == '\\') {
            assertEquals(navigator, store.read(upper))
            store.move(project, upper)
            assertEquals(navigator, store.read(project))
        } else {
            assertNull(store.read(upper))
            store.move(project, upper)
            assertNull(store.read(project))
            assertEquals(navigator, store.read(upper))
        }
    }

    @Test fun busyStoreRejectsMutationsWithoutBlockingReaders() {
        store.write(project, navigator)
        val other = DesktopReferenceStore(config)
        withLibraryLock(directory.resolve("store.lock")) {
            assertFailsWith<IOException> { other.write(project, empty) }
            assertFailsWith<IOException> { other.write(project, navigator) }
            assertFailsWith<IOException> { other.move(project, root.resolve("renamed.rvp")) }
            assertFailsWith<IOException> { other.clear() }
            assertEquals(navigator, other.read(project))
        }
        other.write(project, empty)
        assertNull(store.read(project))
    }

    @Test fun malformedEditsCannotReplaceTheLastGoodView() {
        store.write(project, navigator)
        val path = record()
        val saved = path.readBytes()
        val data = importPreview(root.resolve("preview.png"))
        for (bad in listOf(
            data.copy(view = data.view.copy(zoom = Float.NaN)),
            data.copy(view = data.view.copy(canvasZoom = 129f)),
            data.copy(view = data.view.copy(tab = 2)),
            data.copy(images = data.images + ReferenceImage("../preview.png", data.images.first().bitmap)),
            DesktopReference(data.view, "dir\\preview.png", data.image),
            DesktopReference(data.view, data.name, ImageBitmap(2049, 1)),
            DesktopReference(data.view, "", data.image),
        )) {
            assertFailsWith<IOException> { store.write(project, bad) }
            assertContentEquals(saved, path.readBytes())
        }
        assertEquals(navigator, store.read(project))
    }

    @Test fun corruptViewAndPngPayloadAreRejectedButCanBePurged() {
        store.write(project, importPreview(root.resolve("preview.png")))
        val file = record()
        val good = file.readBytes()
        for (bad in listOf(
            good.clone().apply { this[4] = 0 },
            good.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() },
            good.copyOf(good.size - 1),
            good + 1.toByte(),
            byteArrayOf(),
        )) {
            file.writeBytes(bad)
            assertFailsWith<IOException> { store.read(project) }
            assertContentEquals(bad, file.readBytes())
        }
        RandomAccessFile(file, "rw").use { it.setLength(ProjectReferences.MAX_BYTES + 1L) }
        assertFailsWith<IOException> { store.read(project) }
        store.clear()
        assertNull(store.read(project))
    }

    @Test fun symbolicLinksCannotRedirectStorageOrDeletion() {
        val target = root.resolve("original.png").apply { writeText("original") }
        store.write(project, navigator)
        val path = record().toPath()
        Files.delete(path)
        val windows = File.separatorChar == '\\'
        try {
            Files.createSymbolicLink(path, target.toPath())
        } catch (error: IOException) {
            if (!windows) throw error
        }
        if (windows) assumeTrue("Symbolic links unavailable", Files.isSymbolicLink(path))
        assertFailsWith<IOException> { store.read(project) }
        assertFailsWith<IOException> { store.write(project, navigator) }
        assertFailsWith<IOException> { store.move(project, root.resolve("renamed.rvp")) }
        assertFailsWith<IOException> { store.forget(project) }
        assertFailsWith<IOException> { store.clear() }
        assertTrue(Files.isSymbolicLink(path))
        Files.delete(path)
        val lock = directory.resolve("store.lock").toPath()
        Files.delete(lock)
        Files.createSymbolicLink(lock, target.toPath())
        assertFailsWith<IOException> { store.write(project, navigator) }
        Files.delete(lock)
        Files.delete(directory.toPath())
        val external = root.resolve("external").apply { mkdir() }
        Files.createSymbolicLink(directory.toPath(), external.toPath())
        try {
            assertFailsWith<IOException> { store.read(project) }
            assertFailsWith<IOException> { store.write(project, navigator) }
            assertFailsWith<IOException> { store.clear() }
            assertTrue(external.listFiles()!!.isEmpty())
        } finally {
            Files.deleteIfExists(directory.toPath())
        }
        assertEquals("original", target.readText())
    }
}
