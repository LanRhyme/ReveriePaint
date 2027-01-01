// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.DesktopSession
import com.reverie.paint.desktop.awaitDocumentIo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.RevpManifest
import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkDrawing
import com.reverie.paint.document.ink.InkPatch
import com.reverie.paint.document.ink.InkPoint
import com.reverie.paint.document.ink.InkStroke
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.cannot_replace
import com.reverie.paint.studio.resources.tree_infinite_copy
import java.awt.EventQueue
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RevpTileImportTest {
    private val directory = createTempDirectory("revp-sparse-").toFile()
    private val file = directory.resolve("无限.revp")
    private val ink = 0xff123456.toInt()
    private val paper = 0xfff0c080.toInt()

    @AfterTest fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun coverage(x: Int, y: Int, default: Int, value: Int) =
        ByteBuffer.allocate(7 + 8 + 4096).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RVT1".toByteArray()).put(1).put(0).put(default.toByte())
            putInt(x).putInt(y).put(value.toByte())
            put(ByteArray(4095) { default.toByte() })
        }.array()

    private fun archive(
        x: Int = -2, damaged: Boolean = false, vector: ByteArray? = null, pattern: String? = null,
        snapshot: IntArray = intArrayOf(ink, ink),
    ) {
        val type = if (vector != null) 4 else if (pattern != null) 2 else 0
        val tag = if (pattern == null) "paintlayer" else "generatorlayer"
        val attributes = when {
            vector != null -> """ink_id="1""""
            pattern != null -> """color_argb="4294967295" pattern_png="$pattern""""
            else -> ""
        }
        val meta = """
            {"appName":"ReveriePaint","version":2,"infiniteCanvas":true,"width":0,"height":0,
             "canvasWidth":3,"canvasHeight":2,"dpi":400,"selectedLayerIndex":2,"layerCount":4,
             "backgroundArgb":${paper.toUInt()},"layers":[
               {"index":0,"name":"Paper","background":true,"locked":true,"alphaLocked":true},
               {"index":1,"name":"Ink","nodeType":$type},
               {"index":2,"name":"Edge","depth":1,"nodeType":10},
               {"index":3,"name":"Area","depth":1,"nodeType":13}]}
        """.trimIndent()
        val tree = """
            <layers raster="tiles-v1">
              <paintlayer name="Paper" background="1" locked="1" alpha_locked="1" filename="layer_000.tiles"/>
              <$tag name="Ink" filename="layer_001.tiles" $attributes>
                <transparencymask name="Edge" filename="layer_002.tiles"/>
                <selectionmask name="Area" filename="layer_003.tiles"/>
              </$tag>
            </layers>
        """.trimIndent()
        val empty = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RVT1".toByteArray()).put(4).put(0).putInt(0)
        }.array()
        val pixels = ByteBuffer.allocate(10 + 8 + 4096 * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(empty).putInt(x).putInt(-1)
            asIntBuffer().put(snapshot)
        }.array()
        val area = coverage(3, 1, 0, 199)
        if (damaged) area[5] = 1
        ZipOutputStream(file.outputStream()).use { zip ->
            fun add(path: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
            add("meta.json", meta.toByteArray())
            add("layers.xml", tree.toByteArray())
            add("layer_000.tiles", empty)
            add("layer_001.tiles", pixels)
            add("layer_002.tiles", coverage(-2, -1, 255, 0))
            add("layer_003.tiles", area)
            if (vector != null) add("ink/1.bin", vector)
        }
    }

    private fun checkCopy() {
        val info = Core.info()
        assertEquals(6, info.width)
        assertEquals(3, info.height)
        assertEquals(1, info.active)
        assertEquals(2, info.layers.size)
        assertTrue(info.layers[0].isBackground)
        assertEquals(paper, info.backgroundColor)
        assertTrue(info.layers[1].node.maskSelected)
        assertFalse(info.layers[1].node.maskDefaultBlack)
        assertEquals(paper, Core.pick(0, 0))
        assertEquals(ink, Core.pick(1, 0))
        assertContentEquals(IntArray(18) { if (it < 2) ink else 0 }, IntArray(18).also {
            assertTrue(Core.readLayer(1, it))
        })
        assertContentEquals(IntArray(18) { if (it == 0) 0xff000000.toInt() else -1 }, IntArray(18).also {
            assertTrue(Core.readLayer(1, it, mask = true))
        })
        val area = Core.storedSelections().single()
        assertEquals(1, area.hostIndex)
        assertEquals("Area", area.name)
        assertContentEquals(ByteArray(18).apply { this[17] = 199.toByte() }, Core.storedSelectionMask(area.id))
    }

    @Test fun openImportSaveAsAndReopenKeepWorldAlignmentAndProtectTheAndroidArchive() {
        archive()
        val original = file.readBytes()
        val preview = assertNotNull(readRecentPreview(file, metadataOnly = true))
        assertEquals(3, preview.width)
        assertEquals(2, preview.height)
        assertEquals(400, preview.dpi)
        checkGalleryDocument(file)
        val opened = assertIs<OpenedDocument>(openForDisplay(FileVersion.observe(file)))
        assertFalse(opened.writable)
        assertTrue(opened.finiteCopy)
        checkCopy()
        assertFailsWith<FileFailure> { DocumentFiles.save(file) }
        val copy = directory.resolve("Copy.revp")
        DocumentFiles.saveProject(copy, null, opened.metadata)
        ZipFile(copy).use { zip ->
            val manifest = assertNotNull(RevpManifest.read(zip))
            assertFalse(manifest.infiniteCanvas)
            assertEquals(400, manifest.dpi)
            assertEquals(6, manifest.width)
            assertEquals(3, manifest.height)
        }
        assertTrue(Core.newDocument(2, 2))
        assertTrue(DocumentFiles.open(copy))
        checkCopy()
        assertTrue(Core.newDocument(2, 2))
        assertFalse(DocumentFiles.open(file))
        checkCopy()
        assertContentEquals(original, file.readBytes())
    }

    private fun checkRoundTrip(check: () -> Unit) {
        val original = file.readBytes()
        assertFalse(DocumentFiles.open(file))
        check()
        for (extension in listOf("revp", "ora")) {
            val copy = directory.resolve("Layer.$extension")
            DocumentFiles.save(copy)
            assertTrue(Core.newDocument(2, 2))
            assertTrue(DocumentFiles.open(copy))
            check()
        }
        assertContentEquals(original, file.readBytes())
    }

    @Test fun editableInkMovesItsSamplesAndTexturedDabsWithoutRerenderingTheSnapshot() {
        val point = InkPoint(-1.25f, -.75f, 1.5f, .625f, 9f, -13f, 30f, 37f)
        val texture = intArrayOf(-1, 0xff000000.toInt())
        val patch = InkPatch.fromArgb(-2, -1, 2, 1, texture)
        val bytes = InkCodec.encode(InkDrawing(listOf(InkStroke(ink, listOf(point), listOf(patch)))))
        archive(vector = bytes)
        checkRoundTrip {
            assertEquals(LayerKind.Vector, Core.info().layers[1].node.kind)
            val stroke = InkCodec.decode(assertNotNull(Core.readVectorInk(1))).strokes.single()
            assertEquals(point.copy(x = .75f, y = .25f), stroke.points.single())
            val shifted = stroke.patches.single()
            assertEquals(0, shifted.x)
            assertEquals(0, shifted.y)
            assertContentEquals(texture, shifted.argb())
            checkCopy()
        }
        val revision = Core.info().revision
        archive(vector = bytes.copyOf(bytes.size - 1))
        assertFailsWith<FileFailure> { DocumentFiles.open(file) }
        assertEquals(revision, Core.info().revision)
    }

    @Test fun patternOriginMovesWithTheInkAndPreservesTheEntireOffCanvasPeriod() {
        val tile = IntArray(28) { 0xff123400.toInt() + it }
        val bitmap = BufferedImage(7, 4, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, 7, 4, tile, 0, 7) }
        val bytes = ByteArrayOutputStream().also { assertTrue(ImageIO.write(bitmap, "png", it)) }.toByteArray()
        val pattern = Base64.getEncoder().encodeToString(bytes)
        val shifted = IntArray(28) { tile[(it / 7 + 3) % 4 * 7 + (it % 7 + 5) % 7] }
        val projection = IntArray(4096)
        for (row in 0..2) shifted.copyInto(projection, row * 64, row * 7, row * 7 + 6)
        archive(pattern = pattern, snapshot = projection)
        checkRoundTrip {
            assertEquals(LayerKind.Pattern, Core.info().layers[1].node.kind)
            assertContentEquals(shifted, Core.fillLayerPattern(1))
            assertEquals(paper, Core.pick(0, 0))
            assertEquals(shifted[1], Core.pick(1, 0))
        }
        val revision = Core.info().revision
        projection[0] = -1
        archive(pattern = pattern, snapshot = projection)
        assertFailsWith<FileFailure> { DocumentFiles.open(file) }
        assertEquals(revision, Core.info().revision)
    }

    @Test fun sessionExplainsTheConversionAndOnlyBindsSaveToANewDestination() {
        archive()
        val original = file.readBytes()
        val state = StudioState()
        val copy = directory.resolve("Local.revp")
        lateinit var session: DesktopSession
        EventQueue.invokeAndWait {
            session = DesktopSession(state, "Ink", "Paper", "Copy", recovery = RecoveryStore(directory.resolve("r")))
        }
        try {
            EventQueue.invokeAndWait { session.open(file) }
            state.awaitDocumentIo()
            assertNull(session.error)
            assertEquals(Res.string.tree_infinite_copy, state.actions.message)
            assertEquals(file, session.source)
            assertNull(session.target)
            EventQueue.invokeAndWait { session.save(file) }
            state.awaitDocumentIo()
            assertEquals(Res.string.cannot_replace, session.error?.title)
            assertNull(session.target)
            EventQueue.invokeAndWait {
                session.error = null
                session.save(copy)
            }
            state.awaitDocumentIo()
            assertNull(session.error)
            assertEquals(copy, session.target)
            assertContentEquals(original, file.readBytes())
        } finally {
            EventQueue.invokeAndWait { session.close() }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        }
    }

    @Test fun cancelledOversizedOrCorruptImportsLeaveThePreviousDocumentIntact() {
        assertTrue(Core.newDocument(5, 4, ink))
        val before = Core.info()
        archive()
        val task = TimelineTask(stopRequested = { true })
        val cancelled = assertFailsWith<FileFailure> { openForDisplay(FileVersion.observe(file), task) }
        assertIs<TimelineCancelled>(cancelled.cause)
        assertEquals(FileError.RECOVERY, assertFailsWith<FileFailure> {
            openForDisplay(FileVersion.observe(file), recovery = true)
        }.issue)
        archive(x = -100000)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { DocumentFiles.open(file) }.issue)
        archive(damaged = true)
        assertNotNull(readRecentPreview(file))
        assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> { checkGalleryDocument(file) }.issue)
        assertFailsWith<FileFailure> { openForDisplay(FileVersion.observe(file)) }
        assertFailsWith<FileFailure> { DocumentFiles.open(file) }
        assertEquals(before.revision, Core.info().revision)
        assertEquals(ink, Core.pick(4, 3))
    }
}
