// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.DesktopSession
import com.reverie.paint.desktop.awaitDocumentIo
import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.importPatternGenerator
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.document.RasterSelection
import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkDrawing
import com.reverie.paint.document.ink.InkPatch
import com.reverie.paint.document.ink.InkPoint
import com.reverie.paint.document.ink.InkStroke
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.StudioTool
import java.awt.EventQueue
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RevpTileExportTest {
    private val directory = createTempDirectory("revp-tiles-").toFile()
    private val file = directory.resolve("Infinite.revp")
    private val properties = RasterMetadata(dpi = 450, createdTime = 123456789)

    @AfterTest fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun export() = exportInfiniteCopy(file, properties, FileVersion.observe(file))

    @Test fun `synthesized paper keeps editable ink and a pattern larger than the frame on their own rows`() {
        val blue = 0xff1178be.toInt()
        val texture = intArrayOf(-1, 0, 0x80ff0000.toInt(), -2, -3, -4)
        importPatternGenerator(2, 1)
        assertTrue(Core.setFillLayerPattern(1, 3, 2, texture))
        assertContentEquals(texture, Core.fillLayerPattern(1))
        assertTrue(Core.editNode(1, NodeAction.AddVector, name = "Lines"))
        val info = Core.info()
        val point = InkPoint(.5f, .3f, 1.5f, .625f, 9f, -13f, 30f, 37f)
        val raw = intArrayOf(blue, 0)
        val patch = InkPatch.fromArgb(0, 0, 2, 1, raw)
        val lines = InkDrawing(listOf(InkStroke(blue, listOf(point), listOf(patch))))
        assertTrue(Core.replaceVectorDrawing(info.revision, info.layers[info.active].id, raw, lines))
        export()
        assertTrue(Core.newDocument(17, 13))
        assertFalse(DocumentFiles.open(file))
        assertTrue(Core.info().layers.first().isBackground)
        assertEquals(3, Core.info().active)
        assertContentEquals(texture, Core.fillLayerPattern(2))
        assertContentEquals(InkCodec.encode(lines), Core.readVectorInk(3))
        assertContentEquals(raw, IntArray(2).also { assertTrue(Core.readLayer(3, it)) })
    }

    @Test fun `a painted fill retains edited pixels instead of becoming a repeating generator`() {
        assertTrue(Core.newDocument(4, 2, 0))
        assertTrue(Core.editNode(0, NodeAction.AddFill, -1, "Fill"))
        assertTrue(Core.setFillLayerPattern(1, 2, 1, intArrayOf(-1, 0)))
        assertTrue(Core.fill(1, 0, 0xff111234.toInt()))
        val pixels = IntArray(8)
        assertTrue(Core.readLayer(1, pixels))
        assertEquals(0xff111234.toInt(), pixels[1])
        assertNull(Core.fillLayerPattern(1))
        export()
        assertFalse(DocumentFiles.open(file))
        assertEquals(LayerKind.PaintedFill, Core.info().layers[2].node.kind)
        assertNull(Core.fillLayerPattern(2))
        assertContentEquals(pixels, IntArray(8).also { assertTrue(Core.readLayer(2, it)) })
    }

    @Test fun `native masks and selection do not pass through a color profile and preview is present`() {
        val width = 67
        val height = 71
        val pixels = IntArray(width * height) { 0x78003456 + it }
        val mask = IntArray(pixels.size) { 0xff000000.toInt() or (it % 256 * 0x010101) }
        val area = ByteArray(pixels.size) { (it * 37).toByte() }
        val selection = RasterSelection("saved", "Arch")
        val node = LayerNode(maskEnabled = true, maskName = "Edge", maskOpacity = 103)
        val layer = LayerInfo(0, "Ink", true, 255, node = node, colorLabel = 4)
        assertTrue(Core.replaceDocument(
            width, height, listOf(layer), arrayOf(pixels), 0, arrayOf(mask), listOf(selection), arrayOf(area),
        ))
        val projection = IntArray(pixels.size)
        assertTrue(Core.render(projection))
        val before = Core.info()
        export()
        assertEquals(before, Core.info())
        ZipFile(file).use { zip ->
            assertNotNull(zip.getEntry("preview.png"))
            assertNotNull(zip.getEntry("thumbnail.png"))
            assertNotNull(zip.getEntry("layer_002.tiles"))
            assertNotNull(zip.getEntry("selections/selection_000.tiles"))
        }
        val imported = DocumentFiles.load(file)
        assertFalse(imported.writable)
        assertEquals(properties.dpi, imported.metadata.dpi)
        val result = Core.info()
        assertEquals(1, result.active)
        assertEquals(node, result.layers[1].node.copy(maskUuid = null))
        assertEquals(4, result.layers[1].colorLabel)
        assertContentEquals(pixels, IntArray(pixels.size).also { assertTrue(Core.readLayer(1, it)) })
        assertContentEquals(mask, IntArray(mask.size).also { assertTrue(Core.readLayer(1, it, true)) })
        assertContentEquals(area, Core.storedSelectionMask(selection.id))
        assertContentEquals(projection, IntArray(mask.size).also { assertTrue(Core.render(it)) })
    }

    @Test fun `existing files raced destinations and interrupted transfers never receive a partial tree`() {
        assertTrue(Core.newDocument(24, 20))
        val absent = FileVersion.observe(file)
        file.writeText("Already here")
        assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { export() }.issue)
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            exportInfiniteCopy(file, properties, absent)
        }.issue)
        assertEquals("Already here", file.readText())
        val interrupted = directory.resolve("Interrupted.revp")
        assertEquals(FileError.TRANSFER, assertFailsWith<FileFailure> {
            publishInfiniteCopy(FileVersion.observe(interrupted)) { fail(FileError.TRANSFER) }
        }.issue)
        assertFalse(interrupted.exists())
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            publishInfiniteCopy(FileVersion.observe(interrupted)) { interrupted.writeText("Raced") }
        }.issue)
        assertEquals("Raced", interrupted.readText())
        assertEquals(setOf(file, interrupted), directory.listFiles()!!.toSet())
    }

    @Test fun `session export leaves normal save target history and dirty marker untouched`() {
        val state = StudioState()
        val normal = directory.resolve("Working.revp")
        lateinit var session: DesktopSession
        EventQueue.invokeAndWait {
            session = DesktopSession(state, "Ink", "Paper", "Copy", recovery = RecoveryStore(directory.resolve("r")))
        }
        fun waitFor(block: DesktopSession.() -> Unit) {
            EventQueue.invokeAndWait { session.block() }
            state.awaitDocumentIo()
            assertNull(session.error)
        }
        try {
            waitFor { create(160, 120) }
            waitFor { save(normal) }
            val original = normal.readBytes()
            waitFor {
                down(23f, 57f, 1f, StudioTool.Brush)
                up()
                settled {}
            }
            val changed = state.document
            assertTrue(changed.modified)
            assertTrue(changed.canUndo)
            waitFor { save(file, export = true, destination = FileVersion.observe(file)) }
            assertTrue(file.isFile)
            assertEquals(changed, state.document)
            assertEquals(normal, session.source)
            assertEquals(normal, session.target)
            assertContentEquals(original, normal.readBytes())
            waitFor { save(normal) }
            assertFalse(state.document.modified)
            waitFor { open(file) }
            assertEquals(file, session.source)
            assertNull(session.target)
        } finally {
            EventQueue.invokeAndWait { session.close() }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        }
    }
}
