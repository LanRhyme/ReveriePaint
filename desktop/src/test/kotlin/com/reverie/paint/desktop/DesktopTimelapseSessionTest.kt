// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import com.reverie.paint.desktop.files.DesktopTimelapseStore
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.StudioTool
import com.reverie.paint.studio.TimelapseExportOptions
import com.reverie.paint.studio.TimelapseFormat
import com.reverie.paint.studio.TimelapseSettings
import com.reverie.paint.studio.home.HomeArtwork
import java.awt.EventQueue
import java.awt.datatransfer.Clipboard
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.test.*

/** Real drawing input through the native capture path, save, return to gallery and reload. */
class DesktopTimelapseSessionTest {
    private val folder = createTempDirectory("recording-session-").toFile()
    private val prefs = DesktopPreferences(folder)
    private val state = StudioState()
    private lateinit var session: DesktopSession
    private lateinit var controller: DesktopController
    private val file = File(folder, "work.revp")

    private fun event(block: () -> Unit) = EventQueue.invokeAndWait(block)

    @BeforeTest fun start() {
        event {
            session = DesktopSession(
                state, "Paint", "Paper", "Copy", DesktopClipboard { Clipboard("test") },
                RecoveryStore(File(folder, "recovery")), recordingDirectory = prefs.recordingDirectory,
            )
            controller = DesktopController(
                session, prefs, WindowState(size = DpSize(1024.dp, 720.dp)),
                FileLabels("Open", "Save", "Export", "Untitled", "Recovered", "Reference"),
            ) {}
            session.create(144, 80, transparent = true)
        }
        state.awaitDocumentIo()
    }

    @AfterTest fun stop() {
        event {
            controller.dispose()
            session.close()
        }
        assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        folder.deleteRecursively()
    }

    private fun record(enabled: Boolean = true) = event {
        state.timelapse.onSettings!!(TimelapseSettings(enabled = enabled, intervalMillis = 5000L))
    }

    private fun draw(x: Float = 35f, ink: Color = Color.Red) {
        val drawn = CountDownLatch(1)
        event {
            state.color = ink
            session.down(x, 41f, 1f, StudioTool.Brush)
            session.up()
            session.settled { drawn.countDown() }
        }
        assertTrue(drawn.await(10, TimeUnit.SECONDS))
        assertNull(session.error)
    }

    private fun save(target: File = file) {
        event { session.save(target) }
        state.awaitDocumentIo()
        assertNull(session.error)
    }

    private fun frames(target: File = file) = DesktopTimelapseStore(prefs.recordingDirectory).use {
        it.begin(FileVersion.observe(target))
        List(it.stats().count) { index -> it.read(index) }
    }

    private fun waitForViewer(viewer: DesktopTimelapseViewer) {
        val barrier = CountDownLatch(1)
        assertTrue(session.timelapseRecorder!!.enqueue { barrier.countDown() })
        assertTrue(barrier.await(10, TimeUnit.SECONDS))
        event { assertFalse(viewer.busy) }
    }

    private fun review(item: HomeArtwork? = null): DesktopTimelapseViewer {
        event { state.timelapse.onOpen!!(item) }
        state.awaitDocumentIo()
        val viewer = assertIs<Modal.Timelapse>(controller.modal).viewer
        waitForViewer(viewer)
        return viewer
    }

    @Test fun disabledDrawingCreatesNoFolderAndOptingOutKeepsOnlyCommittedSamples() {
        draw()
        save()
        assertFalse(prefs.recordingDirectory.exists())
        record()
        draw(75f, Color.Blue)
        save()
        assertEquals(1, state.timelapse.stats.count)
        record(false)
        draw(114f, Color.Black)
        save()
        val image = frames().single()
        assertEquals(144, image.width)
        assertEquals(80, image.height)
        assertTrue(image.getRGB(75, 41) and 255 > 170)
        assertTrue(image.getRGB(75, 41) shr 16 and 255 < 100)
        assertTrue(image.getRGB(114, 41) and 255 > 220)
    }

    @Test fun saveAsKeepsTheOriginalAndDiscardDropsOnlyUnpublishedEdits() {
        record()
        draw()
        save()
        draw(75f, Color.Blue)
        val copy = File(folder, "copy.ora")
        save(copy)
        assertEquals(2, frames(copy).size)
        assertEquals(1, frames().size)
        draw(115f)
        val draft = review()
        assertEquals(3, draft.stats.count)
        assertNull(draft.error)
        assertEquals(2, frames(copy).size)
        event {
            controller.modal = null
            session.returnHome()
        }
        state.awaitDocumentIo()
        val replay = review(HomeArtwork(copy.path, "Copy", copy.lastModified(), fileSize = copy.length()))
        assertNull(replay.error)
        assertEquals(2, replay.stats.count)
        val frame = CountDownLatch(1)
        var image: ImageBitmap? = null
        event {
            replay.read(1) {
                image = it
                frame.countDown()
            }
        }
        assertTrue(frame.await(10, TimeUnit.SECONDS))
        assertEquals(144, assertNotNull(image).width)
        event { replay.clear() }
        waitForViewer(replay)
        assertNull(replay.error)
        assertTrue(frames(copy).isEmpty())
        assertEquals(1, frames().size)
        assertEquals(0, state.timelapse.stats.count)
        event {
            controller.modal = null
            session.open(file)
        }
        state.awaitDocumentIo()
        assertEquals(1, review().stats.count)
    }

    @Test fun replayExportsAreVersionCheckedAndClearingTheActiveDrawingDoesNotClearPaint() {
        record()
        draw()
        save()
        draw(70f, Color.Yellow)
        val viewer = review()
        assertEquals(2, viewer.stats.count)
        val options = TimelapseExportOptions(TimelapseFormat.ZIP, end = 1)
        val zip = File(folder, "frame.zip").apply { writeText("before") }
        event {
            viewer.requestExport(FileVersion.observe(zip), options)
            assertNotNull(viewer.replace)
            viewer.finishReplace(false)
        }
        assertEquals("before", zip.readText())
        event { viewer.requestExport(FileVersion.observe(zip), options) }
        zip.writeText("external edit")
        event { viewer.finishReplace(true) }
        waitForViewer(viewer)
        assertEquals(FileError.CHANGED, viewer.error)
        assertEquals("external edit", zip.readText())
        event {
            viewer.requestExport(FileVersion.observe(zip), options)
            viewer.finishReplace(true)
        }
        waitForViewer(viewer)
        assertNull(viewer.error)
        assertEquals(2, ZipFile(zip).use { it.size() })
        val document = state.document
        event { viewer.clear() }
        waitForViewer(viewer)
        assertNull(viewer.error)
        assertEquals(0, state.timelapse.stats.count)
        assertTrue(frames().isEmpty())
        assertSame(document, state.document)
        event { controller.modal = null }
        save()
        assertTrue(frames().isEmpty())
        draw(115f)
        save()
        assertEquals(1, frames().size)
    }
}
