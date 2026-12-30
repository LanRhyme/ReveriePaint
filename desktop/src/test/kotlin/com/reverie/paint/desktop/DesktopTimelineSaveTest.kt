// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.model.LayerPose
import com.reverie.paint.studio.*
import java.awt.EventQueue
import java.awt.datatransfer.Clipboard
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopTimelineSaveTest {
    private val root = createTempDirectory("timeline-save").toFile()
    private val artwork = root.resolve("art.revp")
    private val state = StudioState()
    private lateinit var session: DesktopSession

    @BeforeTest fun start() {
        EventQueue.invokeAndWait {
            session = DesktopSession(
                state, "Paint", "Paper", "Copy", DesktopClipboard { Clipboard("test") },
                RecoveryStore(root.resolve("recovery")),
            )
        }
        edit { create(48, 32, transparent = true) }
    }

    @AfterTest fun stop() {
        EventQueue.invokeAndWait { session.close() }
        assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        root.deleteRecursively()
    }

    private fun edit(action: DesktopSession.() -> Unit) {
        EventQueue.invokeAndWait {
            session.action()
            if (!state.busy) session.settled {}
        }
        state.awaitDocumentIo()
        assertNull(session.error)
    }

    private fun draw(x: Float) = edit {
        state.color = Color.Blue
        state.diameter = 6f
        down(x, 16f, 1f, StudioTool.Brush)
        up()
    }

    private fun pixels(): IntArray {
        val tile = session.frame.single().bitmap.toPixelMap()
        return IntArray(48 * 32) { tile[it % 48, it / 48].toArgb() }
    }

    private fun saveMotion() {
        val layer = assertNotNull(state.document.current).id
        edit { editTimeline(TimelineEdit.Motion(layer, listOf(LayerPose(0, tx = 2f, px = 0f, py = 0f)))) }
        assertNotNull(state.animation.timeline)
        edit { save(artwork) }
        assertFalse(state.document.modified)
    }

    private fun blocked(file: File, issue: FileError) {
        val target = session.target
        val before = file.readBytes()
        val document = state.document
        val destination = FileVersion.observe(file)
        EventQueue.invokeAndWait { session.save(file, destination = destination) }
        state.awaitDocumentIo()
        assertEquals(fileMessage(issue), session.error?.description)
        assertEquals(target, session.target)
        assertSame(document, state.document)
        assertContentEquals(before, file.readBytes())
        EventQueue.invokeAndWait { session.error = null }
    }

    @Test fun undoAndRedoTheOnlyMotionAndSaveEachVersionInPlace() {
        draw(12f)
        val original = pixels()
        assertTrue(original.any { it != 0 })
        saveMotion()
        edit { command(Command.Undo) }
        assertNull(state.animation.timeline)
        assertTrue(state.document.modified)
        edit { save(artwork) }
        assertFalse(state.document.modified)
        assertTrue(state.document.canRedo)
        edit { command(Command.Redo) }
        assertNotNull(state.animation.timeline)
        edit { save(artwork) }
        val layer = assertNotNull(state.document.current).id
        edit { editTimeline(TimelineEdit.Motion(layer, emptyList())) }
        edit { save(artwork) }
        edit { open(artwork) }
        assertNull(state.animation.timeline)
        assertContentEquals(original, pixels())
    }

    @Test fun reopeningAndDeletingTheOnlyTrackPreservesTheOtherDrawingAndNewInk() {
        draw(12f)
        val original = pixels()
        val count = state.document.layers.size
        edit { command(Command.AddLayer) }
        val layer = assertNotNull(state.document.current).id
        edit { editTimeline(TimelineEdit.Key(layer, TimelineAction.Enable, 0)) }
        edit { save(artwork) }
        edit { returnHome() }
        edit { open(artwork) }
        val track = assertNotNull(state.animation.timeline).tracks.single()
        val id = state.document.layers[track.layer].id
        edit { editTimeline(TimelineEdit.DeleteTrack(id)) }
        assertNull(state.animation.timeline)
        assertEquals(count, state.document.layers.size)
        assertContentEquals(original, pixels())
        draw(36f)
        val added = pixels()
        assertFalse(original.contentEquals(added))
        edit { save(artwork) }
        edit { open(artwork) }
        assertNull(state.animation.timeline)
        assertEquals(count, state.document.layers.size)
        assertContentEquals(added, pixels())
    }

    @Test fun refusedSaveAsAndExternalReplacementDoNotConsumeTheOriginalVersion() {
        edit { save(artwork) }
        val replacement = artwork.copyTo(root.resolve("static.revp"))
        saveMotion()
        val other = artwork.copyTo(root.resolve("other.revp"))
        edit { command(Command.Undo) }
        blocked(other, FileError.FEATURES)
        val backup = Files.move(artwork.toPath(), root.resolve("original").toPath())
        Files.move(replacement.toPath(), artwork.toPath())
        blocked(artwork, FileError.CHANGED)
        assertTrue(state.document.modified)
        Files.move(backup, artwork.toPath(), REPLACE_EXISTING)
        edit { save(artwork) }
        assertFalse(state.document.modified)
        edit { open(artwork) }
        assertNull(state.animation.timeline)
    }

    @Test fun saveAsAndSwitchingDocumentsLeaveAnExistingAnimationProtected() {
        saveMotion()
        edit { command(Command.Undo) }
        val copy = root.resolve("copy.revp")
        edit { save(copy) }
        assertEquals(copy, session.target)
        blocked(artwork, FileError.FEATURES)
        edit { open(artwork) }
        edit { create(48, 32, transparent = true) }
        assertNull(session.target)
        blocked(artwork, FileError.FEATURES)
        edit { open(artwork) }
        edit { open(copy) }
        assertEquals(copy, session.target)
        blocked(artwork, FileError.FEATURES)
    }
}
