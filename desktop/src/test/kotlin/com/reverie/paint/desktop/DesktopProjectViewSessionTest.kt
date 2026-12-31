// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RevpManifest
import com.reverie.paint.studio.*
import java.awt.EventQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopProjectViewSessionTest {
    private val root = createTempDirectory("project-view-").toFile()
    private val file = root.resolve("view.revp")
    private val state = StudioState()
    private val time = AtomicLong()
    private lateinit var session: DesktopSession

    @BeforeTest fun start() {
        EventQueue.invokeAndWait {
            session = DesktopSession(
                state, "Ink", "Paper", "Copy", recovery = RecoveryStore(root.resolve("recovery")),
                autoSave = DesktopAutoSave(time::get),
            )
        }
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

    private fun createGroup(): Long {
        edit { create(48, 32, transparent = true) }
        edit { command(Command.AddLayer) }
        edit { layer(LayerEdit.Node(state.document.active, NodeAction.Group, name = "Folder")) }
        return state.document.layers.single { it.node.group }.id
    }

    @Test fun collapsedGroupsFollowUndoAndRenameAndReopenWithTheSelectedChildStillFolded() {
        val group = createGroup()
        val row = state.document.active
        edit { state.toggleGroupCollapsed(group) }
        edit { layer(LayerEdit.Remove(row)) }
        assertTrue(state.document.layers.none { it.node.group })
        edit { command(Command.Undo) }
        assertEquals(group, state.document.layers[row].id)
        assertEquals(setOf(group), state.collapsedGroupIds)
        edit { layer(LayerEdit.Rename(row, "Ink & 草稿")) }
        edit { layer(LayerEdit.Select(row - 1)) }
        assertTrue(state.collapsedGroupIds.isEmpty())
        edit {
            state.toggleGroupCollapsed(group)
            state.viewport.rotateQuarter(false)
            save(file)
        }
        ZipFile(file).use { zip ->
            val meta = assertNotNull(RevpManifest.read(zip)).json
            assertEquals("portrait", meta.getString("canvasOrientation"))
            assertEquals("Ink & 草稿", meta.getJSONArray("collapsedGroups").getString(0))
        }
        edit { open(file) }
        assertEquals(row - 1, state.document.active)
        assertEquals(setOf(state.document.layers[row].id), state.collapsedGroupIds)
        assertEquals(90f, state.viewport.view.rotation)
        val before = state.document
        edit {
            state.toggleGroupCollapsed(state.document.layers[row].id)
            state.viewport.resetRotation()
        }
        assertSame(before, state.document)
        assertFalse(state.document.canUndo || state.document.modified)
        edit { save(file) }
        edit { open(file) }
        assertTrue(state.collapsedGroupIds.isEmpty())
        assertEquals(0f, state.viewport.view.rotation)
    }

    @Test fun aPageRotationMovesPixelsOnlyOnceAndViewMirrorsNeverReachTheArchive() {
        edit { create(48, 32, transparent = true) }
        edit {
            state.color = Color.Red
            state.diameter = 6f
            down(10f, 8f, 1f, StudioTool.Brush)
            up()
        }
        fun pixel(x: Int, y: Int) = session.frame.single().bitmap.toPixelMap()[x, y].toArgb()
        val ink = pixel(10, 8)
        assertNotEquals(0, ink)
        edit { command(Command.CanvasCW) }
        assertEquals(ink, pixel(23, 10))
        edit {
            state.viewport.rotateQuarter(true)
            state.viewport.mirror()
            state.viewport.mirror(vertical = true)
        }
        repeat(2) {
            edit { save(file) }
            edit { open(file) }
            assertEquals(32, state.document.width)
            assertEquals(48, state.document.height)
            assertEquals(ink, pixel(23, 10))
            assertEquals(90f, state.viewport.view.rotation)
            assertFalse(state.viewport.mirrored || state.viewport.flippedY)
        }
    }

    @Test fun rejectedOpenKeepsTheLiveOrientationAndFolds() {
        val group = createGroup()
        edit {
            state.toggleGroupCollapsed(group)
            state.viewport.rotateQuarter(false)
            state.viewport.mirror()
        }
        val before = state.document
        val damaged = root.resolve("damaged.revp").apply { writeText("invalid") }
        EventQueue.invokeAndWait { session.open(damaged) }
        state.awaitDocumentIo()
        assertNotNull(session.error)
        assertSame(before, state.document)
        assertEquals(270f, state.viewport.view.rotation)
        assertTrue(state.viewport.mirrored)
        assertEquals(setOf(group), state.collapsedGroupIds)
    }

    @Test fun staticRecoveryRestoresTheViewAndBothNewAndLegacyCanvasesResetIt() {
        val legacy = root.resolve("plain.ora")
        try {
            assertTrue(Core.newDocument(20, 12))
            DocumentFiles.save(legacy)
        } finally {
            Core.closeDocument()
        }
        val group = createGroup()
        edit {
            state.toggleGroupCollapsed(group)
            state.viewport.rotateQuarter(true)
            state.autoSaveEnabled = true
            state.autoSaveIntervalMinutes = 1
            time.addAndGet(60_000)
            autoSaveTick()
        }
        var snapshot: FileVersion? = null
        edit { recoveryCopies { _, versions -> snapshot = versions.singleOrNull() } }
        val draft = assertNotNull(snapshot)
        assertEquals("ora", draft.path.toFile().extension)
        edit {
            state.toggleGroupCollapsed(group)
            state.viewport.resetRotation()
            restoreSnapshot(draft) {}
        }
        assertEquals(90f, state.viewport.view.rotation)
        assertEquals(setOf(state.document.layers.single { it.node.group }.id), state.collapsedGroupIds)
        edit { save(file) }
        edit { open(legacy) }
        assertEquals(0f, state.viewport.view.rotation)
        assertTrue(state.collapsedGroupIds.isEmpty())
        edit { open(file) }
        assertEquals(90f, state.viewport.view.rotation)
        assertTrue(state.collapsedGroupIds.isNotEmpty())
        edit { create(48, 32, transparent = true) }
        assertEquals(0f, state.viewport.view.rotation)
        assertTrue(state.collapsedGroupIds.isEmpty())
    }
}
