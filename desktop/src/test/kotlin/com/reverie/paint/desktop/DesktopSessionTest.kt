// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.studio.*
import com.reverie.paint.desktop.files.RecoveryStore
import java.awt.EventQueue
import java.awt.datatransfer.Clipboard
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.*

/** Exercises the real EDT -> serial worker -> JNI -> Skia path. Views never inspect the native singleton. */
class DesktopSessionTest {
    private val state = StudioState()
    private lateinit var session: DesktopSession
    private val directory = createTempDirectory("reverie-studio-").toFile()
    private val recoveryRoot = File(directory, "copies")
    private val clipboard = Clipboard("session-test")

    private fun event(block: () -> Unit) = EventQueue.invokeAndWait(block)

    private fun waitForIo() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < deadline) {
            var busy = true
            event { busy = state.busy }
            if (!busy) return
            Thread.sleep(5)
        }
        fail("Timed out waiting for document I/O")
    }

    private fun edit(block: DesktopSession.() -> Unit) {
        val drained = CountDownLatch(1)
        event {
            session.block()
            session.settled { drained.countDown() }
        }
        waitForIo()
        assertNull(session.error)
        assertTrue(drained.await(2, TimeUnit.SECONDS))
    }

    private fun pixel(x: Int, y: Int): Int {
        val tile = session.frame.single { x >= it.bounds.left && x < it.bounds.right &&
            y >= it.bounds.top && y < it.bounds.bottom }
        return tile.bitmap.toPixelMap()[x - tile.origin.x, y - tile.origin.y].toArgb()
    }

    @BeforeTest
    fun start() {
        event {
            session = DesktopSession(
                state, "Layer", "Paper", "Copy",
                DesktopClipboard { clipboard }, RecoveryStore(recoveryRoot),
            )
            session.create(1050, 580, transparent = true)
        }
        waitForIo()
        assertNull(session.error)
    }

    @AfterTest
    fun stop() {
        event { session.close() }
        directory.deleteRecursively()
    }

    @Test
    fun tailIsPaintedAcrossTilesAndPublishedBitmapsAreNeverOverwritten() {
        val before = session.frame
        val color = Color(0xff18437c)
        edit {
            state.color = color
            down(480f, 40f, 1f, StudioTool.Brush)
            repeat(680) { move(480f + it * .2f, 40f, 1f) }
            move(800f, 40f, 1f)
            up()
        }
        assertTrue(state.document.modified)
        for (x in listOf(480, 511, 512, 513, 800)) assertEquals(color.toArgb(), pixel(x, 40))
        assertEquals(0, before.first().bitmap.toPixelMap()[480, 40].toArgb())
        assertSame(before.last(), session.frame.last())
        edit { command(Command.Undo) }
        assertEquals(0, pixel(512, 40))
        assertFalse(state.document.modified)
        edit { command(Command.Redo) }
        assertEquals(color.toArgb(), pixel(512, 40))
        edit {
            down(40f, 500f, 1f, StudioTool.Line)
            move(800f, 500f, 1f)
            cancel()
        }
        assertEquals(0, pixel(40, 500))
        assertEquals(0, pixel(800, 500))
    }

    @Test
    fun selectionMoveCutAndPasteRoundTripWithAnIsolatedClipboard() {
        val ink = state.ink
        edit {
            down(42f, 28f, 1f, StudioTool.Brush)
            up()
        }
        edit {
            down(28f, 14f, 1f, StudioTool.Select)
            move(55f, 41f, 1f)
            up()
        }
        assertEquals(CanvasArea(28, 14, 28, 28), state.document.selection)
        edit {
            down(35f, 20f, 1f, StudioTool.Move)
            move(135f, 20f, 1f)
            up()
        }
        assertEquals(0, pixel(42, 28))
        assertEquals(ink, pixel(142, 28))
        event { session.transfer(Command.Cut) }
        waitForIo()
        assertNull(session.error)
        assertEquals(0, pixel(142, 28))
        event { session.transfer(Command.Paste) }
        waitForIo()
        assertNull(session.error)
        assertEquals(ink, pixel(142, 28))
        edit { command(Command.Deselect) }
        assertNull(state.document.selection)
    }

    @Test
    fun recoveredWorkMustUseANewDestinationAndOnlyCleansUpAfterSuccess() {
        val file = File(recoveryRoot, "session-1234").apply { mkdirs() }
        val saved = File(directory, "recovered.ora")
        edit {
            down(80f, 65f, 1f, StudioTool.Brush)
            up()
        }
        event { session.save(saved) }
        waitForIo()
        val recovery = File(file, "work.ora")
        File(file, "session.lock").writeBytes(byteArrayOf(1))
        saved.copyTo(recovery)
        var offered = emptyList<File>()
        event { session.recoveryCopies { offered = it } }
        waitForIo()
        assertEquals(listOf(recovery), offered)
        event { session.open(recovery, restore = true) }
        waitForIo()
        assertTrue(state.document.modified)
        assertNull(session.source)
        assertNull(session.target)
        assertEquals(state.ink, pixel(80, 65))
        event { session.save(File(directory, "nonexistent/copy.ora")) }
        waitForIo()
        assertNotNull(session.error)
        assertTrue(recovery.isFile)
        event {
            session.error = null
            session.save(File(directory, "copy.ora"))
        }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.document.modified)
        assertFalse(recovery.exists())
    }

    @Test
    fun savingOnlyMarksTheWrittenRevisionCleanAndFailedOpenPreservesWork() {
        val file = File(directory, "canvas-🎨.ora")
        edit { command(Command.AddLayer) }
        event { session.save(file) }
        waitForIo()
        assertEquals(file, session.target)
        assertFalse(state.document.modified)
        edit {
            down(100f, 100f, 1f, StudioTool.Brush)
            up()
        }
        assertTrue(state.document.modified)
        val edited = state.document
        event { session.open(File(directory, "missing.revp")) }
        waitForIo()
        assertNotNull(session.error)
        assertEquals(file, session.target)
        assertEquals(edited, state.document)
        event { session.error = null }
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        edit { command(Command.Redo) }
        assertTrue(state.document.modified)
        event { session.open(file) }
        waitForIo()
        assertFalse(state.document.modified)
        assertEquals(0, pixel(100, 100))
    }

    @Test
    fun importedImageDoesNotBecomeASaveOrExportDestination() {
        val png = File(directory, "source.png")
        event { session.save(png, export = true) }
        waitForIo()
        val original = png.readBytes()
        event { session.open(png) }
        waitForIo()
        assertNull(session.error)
        assertNull(session.target)
        edit { command(Command.AddLayer) }
        var completed = false
        event { session.save(png, export = true) { completed = true } }
        waitForIo()
        assertNotNull(session.error)
        assertFalse(completed)
        assertTrue(state.document.modified)
        assertContentEquals(original, png.readBytes())
    }
}
