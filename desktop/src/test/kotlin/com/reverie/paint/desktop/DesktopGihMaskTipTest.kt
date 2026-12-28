// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.model.BrushPipe
import com.reverie.paint.model.MAX_BRUSH_PIPE_BYTES
import java.io.DataOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class DesktopGihMaskTipTest {
    private val root = createTempDirectory("gih-mask-").toFile()
    private val source = root.resolve("Two_nibs.v1.GIH")
    private val tips = DesktopBrushAssetStore(root, "brushes", false) { null }

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun pipe(first: ByteArray = byteArrayOf(0, -1)): ByteArray {
        DataOutputStream(source.outputStream()).use { out ->
            out.writeBytes("Two nibs\n2 ncells:2 cellwidth:2 cellheight:1 dim:1 rank0:2 sel0:incremental\n")
            for (pixels in listOf(first, byteArrayOf(80, 0))) {
                for (word in listOf(30, 2, 2, 1, 1, 0x47494d50, 25)) out.writeInt(word)
                out.write(byteArrayOf(65, 0))
                out.write(pixels)
            }
        }
        return source.readBytes()
    }

    private fun digest(bytes: ByteArray) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    @Test fun emptyFirstFrameIsSkippedOnlyInThePicker() {
        pipe(first = byteArrayOf(0, 0))
        val name = tips.install(source).filename
        assertEquals(80, tips.image(name).getRGB(0, 0) ushr 24)
        assertContentEquals(byteArrayOf(0, 0, 80, 0), tips.pipe(name).mask)
    }

    @Test fun originalLabelsAndFramesSurviveImportRestoreRuntimeStagingAndArchive() {
        val bytes = pipe()
        val asset = tips.install(source)
        assertEquals("rp_b_${digest(bytes)}.gih", asset.filename)
        assertEquals("Two_nibs.v1", asset.label)
        assertEquals(asset, tips.install(source.copyTo(root.resolve("renamed.gih"))))
        assertTrue(source.delete())
        val runtime = root.resolve("runtime").also { it.mkdir() }
        val restored = DesktopBrushAssetStore(root, "brushes", false) { runtime.toPath() }
        assertEquals(mapOf(asset.filename to asset.label), restored.restore())
        assertContentEquals(bytes, runtime.resolve(asset.filename).readBytes())
        for (store in listOf(tips, restored)) {
            val frames = store.pipe(asset.filename)
            assertEquals(2, frames.frames)
            assertEquals(BrushPipe.INCREMENTAL, frames.mode)
            assertContentEquals(byteArrayOf(0, -1, 80, 0), frames.mask)
            val thumbnail = runBlocking { assertNotNull(store.thumbnail(asset.filename)) }
            assertEquals(2 to 1, thumbnail.width to thumbnail.height)
        }
        val other = DesktopBrushAssetStore(root.resolve("other"), "brushes", false) { null }
        val payload = restored.archive(asset.filename)
        val pending = other.prepare(asset.filename, payload)
        assertTrue(other.restore().isEmpty())
        payload.fill(0)
        assertEquals(asset, pending.install(asset.label))
        assertContentEquals(bytes, other.archive(asset.filename))
    }

    @Test fun invalidLaterFramesTamperingAndWrongNamespacesNeverInstallOrReplaceAssets() {
        val bytes = pipe()
        val patterns = DesktopBrushAssetStore(root, "patterns", true) { null }
        assertTrue("gih" in tips.extensions)
        assertTrue("gih" !in patterns.extensions)
        assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> { patterns.install(source) }.issue)
        assertFailsWith<FileFailure> { patterns.prepare("rp_p_${digest(bytes)}.gih", bytes) }
        val validName = "rp_b_${digest(bytes)}.gih"
        assertFailsWith<FileFailure> { patterns.prepare(validName, bytes) }
        assertFailsWith<FileFailure> { tips.pipe("../${source.name}") }
        assertFailsWith<FileFailure> { tips.prepare(validName.replace(".gih", ".png"), bytes) }
        val bad = bytes.copyOf(bytes.size - 1)
        source.writeBytes(bad)
        assertFailsWith<FileFailure> { tips.install(source) }
        assertFailsWith<FileFailure> { tips.prepare("rp_b_${digest(bad)}.gih", bad) }
        assertTrue(tips.restore().isEmpty())
        RandomAccessFile(source, "rw").use { it.setLength(MAX_BRUSH_PIPE_BYTES + 1L) }
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { tips.install(source) }.issue)
        source.writeBytes(bytes)
        val asset = tips.install(source)
        val saved = root.resolve("brushes").listFiles()!!.single()
        saved.writeBytes(bad)
        assertTrue(tips.restore().isEmpty())
        assertFailsWith<IOException> { tips.pipe(asset.filename) }
        assertFailsWith<IOException> { tips.install(source) }
        runBlocking { assertNull(tips.thumbnail(asset.filename)) }
        assertContentEquals(bad, saved.readBytes())
    }
}
