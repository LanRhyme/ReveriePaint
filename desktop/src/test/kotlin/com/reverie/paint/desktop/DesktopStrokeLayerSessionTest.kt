// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.document.LayerStroke
import com.reverie.paint.document.NodeAction
import com.reverie.paint.studio.*
import java.awt.EventQueue
import java.awt.datatransfer.Clipboard
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopStrokeLayerSessionTest {
    private val directory = createTempDirectory("stroke-session").toFile()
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

    private fun pixels(): IntArray {
        val tile = session.frame.single().bitmap.toPixelMap()
        return IntArray(96 * 64) { tile[it % 96, it / 96].toArgb() }
    }

    @Test fun saveFlushesTheFinalStyleBeforeWritingBothLayeredFormatsWithoutBakingTheOutlineIntoInk() {
        edit { layer(LayerEdit.Node(0, NodeAction.AddStroke, name = "Stroke")) }
        val row = state.document.active
        val host = assertNotNull(state.document.current)
        assertEquals(LayerStroke(), host.node.stroke)
        edit {
            state.color = Color.Red
            state.diameter = 8f
            down(40f, 32f, 1f, StudioTool.Brush)
            up()
        }
        val next = LayerStroke(4, Color.Blue.toArgb(), 0, 80)
        edit { layer(LayerEdit.Stroke(row, host.id, next)) }
        val initial = pixels()
        val revp = directory.resolve("Drawing.revp")
        edit {
            val drag = assertNotNull(state.layerSliders.beginStroke(row, host.id, StrokeParameter.Size))
            drag.change(13, 0)
            drag.change(21, 12)
            save(revp)
        }
        val final = next.copy(size = 21)
        assertEquals(final, state.document.current?.node?.stroke)
        assertFalse(state.document.modified)
        assertFalse(state.layerSliders.dragging)
        val styled = pixels()
        assertFalse(initial.contentEquals(styled))
        edit { command(Command.Undo) }
        assertEquals(next, state.document.current?.node?.stroke)
        assertContentEquals(initial, pixels())
        edit { open(revp) }
        assertEquals(final, state.document.current?.node?.stroke)
        assertContentEquals(styled, pixels())
        val ora = directory.resolve("Drawing.ora")
        edit { save(ora) }
        edit { open(ora) }
        assertEquals(final, state.document.current?.node?.stroke)
        assertContentEquals(styled, pixels())
        edit { layer(LayerEdit.Stroke(row, host.id, next)) }
        assertEquals(final, state.document.current?.node?.stroke)
        val restored = assertNotNull(state.document.current)
        edit { layer(LayerEdit.Stroke(row, restored.id, next)) }
        assertContentEquals(initial, pixels())
    }
}
