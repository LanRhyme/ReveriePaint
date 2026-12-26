// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.studio.*
import com.reverie.paint.desktop.files.RecoveryStore
import java.awt.EventQueue
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.*

/** Exercises the real EDT -> serial worker -> JNI -> Skia path. Views never inspect the native singleton. */
class DesktopSessionTest {
    private val state = StudioState()
    private lateinit var session: DesktopSession
    private lateinit var controller: DesktopController
    private val closed = CountDownLatch(1)
    private val exited: Boolean get() = closed.count == 0L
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
            controller = DesktopController(
                session, DesktopPreferences(directory), WindowState(size = DpSize(1024.dp, 720.dp)),
                FileLabels("Open", "Save", "Export", "Untitled", "Recovered", "Reference"),
            ) { closed.countDown() }
            session.create(1050, 580, transparent = true)
        }
        waitForIo()
        assertNull(session.error)
    }

    @AfterTest
    fun stop() {
        event {
            controller.dispose()
            session.close()
        }
        assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        directory.deleteRecursively()
    }

    @Test
    fun closeAndNewAccountForTheLastStrokeEvenBeforeItsSnapshotArrives() {
        event {
            session.down(80f, 45f, 1f, StudioTool.Brush)
            session.move(120f, 45f, 1f)
            controller.execute(Command.Close)
        }
        waitForIo()
        assertTrue(state.document.modified)
        assertEquals(state.ink, pixel(120, 45))
        assertIs<Modal.Unsaved>(controller.modal)
        assertFalse(exited)
        event {
            controller.modal = null // Cancel the close.
            controller.execute(Command.New)
        }
        waitForIo()
        assertIs<Modal.Unsaved>(controller.modal)
        event {
            val discard = (controller.modal as Modal.Unsaved).proceed
            controller.modal = null
            discard()
        }
        assertEquals(Modal.New, controller.modal)
        assertTrue(state.document.modified) // Cancelling the new document dialog is still safe.
    }

    @Test
    fun savingBeforeCloseRunsTheContinuationOnlyOnSuccess() {
        val project = File(directory, "draft.ora")
        event { session.save(project) }
        waitForIo()
        assertNull(session.error)
        event {
            session.down(60f, 50f, 1f, StudioTool.Brush)
            session.up()
            controller.execute(Command.Close)
        }
        waitForIo()
        val proceed = assertIs<Modal.Unsaved>(controller.modal).proceed
        // An externally replaced target must not be overwritten as an empty or damaged project.
        project.writeText("preserve me")
        event {
            controller.modal = null
            controller.save(done = proceed)
        }
        waitForIo()
        assertNotNull(session.error)
        assertEquals("preserve me", project.readText())
        assertTrue(state.document.modified)
        assertFalse(exited)
        assertTrue(project.delete())
        event {
            session.error = null
            controller.save(done = proceed)
        }
        assertTrue(closed.await(10, TimeUnit.SECONDS))
        assertTrue(exited)
        assertFalse(state.document.modified)
        assertTrue(project.length() > 0)
    }

    @Test
    fun undoAndRedoImmediatelyAfterPenUpAreOrderedOnTheWorker() {
        edit {
            down(80f, 65f, 1f, StudioTool.Brush)
            up()
            assertFalse(state.document.canUndo)
            controller.execute(Command.Undo)
        }
        assertFalse(state.document.modified)
        assertEquals(0, pixel(80, 65))
        edit {
            controller.execute(Command.Redo)
            controller.execute(Command.Undo)
            controller.execute(Command.Redo)
            controller.execute(Command.Redo) // A redundant repeat must not open an error dialog.
        }
        assertTrue(state.document.modified)
        assertEquals(state.ink, pixel(80, 65))
    }

    @Test
    fun queuedEditsCannotAffectTheReplacementOfARemovedRow() {
        edit {
            command(Command.AddLayer)
            command(Command.AddLayer)
        }
        val survivor = state.document.layers[1]
        edit {
            layer(LayerEdit.Remove(0))
            layer(LayerEdit.Rename(0, "stale row"))
            layer(LayerEdit.Lock(0, true))
            layer(LayerEdit.Remove(0))
        }
        assertEquals(2, state.document.layers.size)
        assertEquals(survivor.id, state.document.layers.first().id)
        assertEquals(survivor.name, state.document.layers.first().name)
        assertFalse(state.document.layers.first().locked)
    }

    @Test
    fun liquifyUsesOneUndoStepAndDoesNotModifyThePreviousPublishedFrame() {
        edit {
            state.diameter = 14f
            state.color = Color.Red
            down(512f, 230f, 1f, StudioTool.Brush)
            up()
        }
        val before = session.frame
        val original = (470..555).map { pixel(it, 230) }
        edit {
            state.liquify = LiquifyOptions(size = 86f)
            down(512f, 230f, 1f, StudioTool.Liquify)
            move(538f, 230f, 1f)
            up()
        }
        val changed = (470..555).map { pixel(it, 230) }
        assertNotEquals(original, changed)
        assertEquals(Color.Red, before.first().bitmap.toPixelMap()[510, 230])
        edit { command(Command.Undo) }
        assertEquals(original, (470..555).map { pixel(it, 230) })
        edit {
            down(512f, 230f, 1f, StudioTool.Liquify)
            move(496f, 230f, 1f)
            cancel()
        }
        assertEquals(original, (470..555).map { pixel(it, 230) })
        edit { command(Command.Redo) }
        assertEquals(changed, (470..555).map { pixel(it, 230) })
    }

    @Test
    fun gradientFreezesBothColorsAtPressAndCancelsWithoutPainting() {
        edit {
            state.color = Color.Red
            state.previousColor = Color.Blue
            down(200f, 20f, 1f, StudioTool.LinearGradient)
            state.previousColor = Color.Green
            state.fadeToTransparent = true
            move(400f, 20f, 1f)
            assertTrue(state.gradientEnd.isSpecified)
            up()
        }
        assertFalse(state.gradientStart.isSpecified)
        assertFalse(state.gradientEnd.isSpecified)
        assertEquals(Color.Red.toArgb(), pixel(100, 20))
        assertEquals(Color.Blue.toArgb(), pixel(501, 20))
        edit {
            command(Command.Undo)
            down(100f, 100f, 1f, StudioTool.RadialGradient)
            move(220f, 100f, 1f)
            cancel()
        }
        assertFalse(state.gradientStart.isSpecified)
        assertEquals(0, pixel(100, 100))
        assertFalse(state.document.modified)
        edit {
            down(100.5f, 100.5f, 1f, StudioTool.RadialGradient)
            move(220.5f, 100.5f, 1f)
            up()
        }
        assertEquals(Color.Red.toArgb(), pixel(100, 100))
        assertEquals(0, pixel(400, 100))
        assertTrue((pixel(160, 100) ushr 24) in 126..129)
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
    fun clipboardKeepsStraightColorChannelsAtLowAlpha() {
        val image = BufferedImage(3, 1, BufferedImage.TYPE_INT_ARGB)
        val original = intArrayOf(0x01020380, 0x030759e0, 0x7f77abde)
        image.setRGB(0, 0, 3, 1, original, 0, 3)
        val file = File(directory, "alpha.png")
        assertTrue(ImageIO.write(image, "PNG", file))
        event { session.open(file) }
        waitForIo()
        for (command in listOf(Command.Cut, Command.Paste, Command.Copy)) {
            event { session.transfer(command) }
            waitForIo()
            assertNull(session.error)
        }
        val copy = assertIs<BufferedImage>(clipboard.getData(DataFlavor.imageFlavor))
        assertContentEquals(original, copy.getRGB(0, 0, 3, 1, null, 0, 3))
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
        event { session.recoveryCopies { offered = it } }
        waitForIo()
        assertTrue(offered.isEmpty())
        event { session.save(recovery) }
        waitForIo()
        assertNotNull(session.error)
        assertTrue(session.recovered)
        event {
            session.error = null
            session.save(File(directory, "nonexistent/copy.ora"))
        }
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
