// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.document.NodeAction
import com.reverie.paint.studio.*
import java.awt.EventQueue
import java.awt.datatransfer.Clipboard
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopVectorSessionTest {
    private val directory = createTempDirectory("ink-session").toFile()
    private val state = StudioState()
    private lateinit var session: DesktopSession
    private fun event(block: () -> Unit) = EventQueue.invokeAndWait(block)

    @BeforeTest fun start() {
        event {
            session = DesktopSession(
                state, "Paint", "Paper", "Copy", DesktopClipboard { Clipboard("test") },
                RecoveryStore(directory.resolve("recovery")),
            )
            session.create(96, 64, transparent = true)
        }
        state.awaitDocumentIo()
        edit { layer(LayerEdit.Node(0, NodeAction.AddVector, name = "Vector")) }
        assertTrue(state.document.current?.targetsVector == true)
        edit {
            state.color = Color.Red
            state.diameter = 8f
            down(18f, 26f, 1f, StudioTool.Brush)
            move(65f, 26f, 1f)
            up()
        }
        assertNotEquals(0, pixel(37))
    }

    @AfterTest fun stop() {
        event { session.close() }
        assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        directory.deleteRecursively()
    }

    private fun edit(action: DesktopSession.() -> Unit) {
        event {
            session.action()
            if (!state.busy) session.settled {}
        }
        state.awaitDocumentIo()
        assertNull(session.error)
    }

    private fun pixel(x: Int) = session.frame.single().bitmap.toPixelMap()[x, 26].toArgb()

    private fun selectMiddle() {
        edit { selectLasso(intArrayOf(30, 10, 49, 10, 49, 42, 30, 42), state.document) }
        assertNotNull(state.document.selection)
        assertTrue(state.document.canEraseSelection)
    }

    @Test fun clearAndEraseRespectTheSelectionAndUndoKeepsVectorTarget() {
        for (action in listOf(Command.Clear, Command.EraseSelection)) {
            selectMiddle()
            val before = pixel(22)
            assertNotEquals(0, before)
            edit { command(action) }
            assertEquals(0, pixel(37))
            assertEquals(before, pixel(22))
            edit { command(Command.Undo) }
            assertNotEquals(0, pixel(37))
            assertTrue(state.document.current?.targetsVector == true)
            if (state.document.selection != null) edit { command(Command.Deselect) }
        }
        edit { command(Command.Clear) }
        assertEquals(0, pixel(22))
        assertEquals(0, pixel(37))
    }

    @Test fun transientConnectorAndWidthTrailAreClearedOnReleaseOrCancellation() {
        val before = pixel(37)
        for (mode in listOf(StudioVectorInkMode.Widen, StudioVectorInkMode.Narrow, StudioVectorInkMode.Join)) {
            edit {
                state.vectorInkMode = mode
                down(18f, 26f, 1f, StudioTool.Brush)
                move(43f, 26f, 1f)
                assertTrue(state.vectorGesture.active)
                cancel()
                assertFalse(state.vectorGesture.active)
            }
            assertEquals(before, pixel(37))
        }
        edit {
            state.vectorInkMode = StudioVectorInkMode.Widen
            down(18f, 26f, 1f, StudioTool.Brush)
            assertTrue(state.vectorGesture.active)
            up()
            assertFalse(state.vectorGesture.active)
        }
    }

    @Test fun queuedDeselectCannotTurnDrawerClearIntoAWholeLayerErase() {
        selectMiddle()
        val before = pixel(22)
        val inside = pixel(37)
        val row = state.document.active
        val id = assertNotNull(state.document.current).id
        edit {
            command(Command.Deselect)
            layer(LayerEdit.Action(row, id, Command.Clear))
        }
        assertNull(state.document.selection)
        assertEquals(before, pixel(22))
        assertEquals(inside, pixel(37))
    }

    @Test fun cutIntoEditableLayerPreservesVisiblePixelsAndAddsOneHistoryStep() {
        selectMiddle()
        val source = assertNotNull(state.document.current).id
        val count = state.document.layers.size
        val outside = pixel(22)
        val inside = pixel(37)
        var accepted = false
        edit { selectionToLayer(cut = true, name = "Ink") { accepted = true } }
        assertTrue(accepted)
        assertTrue(state.document.current?.targetsVector == true)
        assertNotEquals(source, state.document.current?.id)
        assertEquals(count + 1, state.document.layers.size)
        assertNull(state.document.selection)
        assertEquals(outside, pixel(22))
        assertEquals(inside, pixel(37))
        edit { command(Command.Undo) }
        assertEquals(count, state.document.layers.size)
        assertEquals(source, state.document.current?.id)
        assertEquals(outside, pixel(22))
        assertEquals(inside, pixel(37))
    }
}
