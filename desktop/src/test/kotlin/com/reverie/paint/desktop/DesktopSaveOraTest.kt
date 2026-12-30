// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.importPatternGenerator
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.studio.*
import com.reverie.paint.studio.resources.*
import java.awt.EventQueue
import java.awt.image.BufferedImage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.random.Random
import kotlin.test.*

class DesktopSaveOraTest {
    private val directory = createTempDirectory("save-ora").toFile()
    private val state = StudioState()
    private lateinit var session: DesktopSession
    private lateinit var controller: DesktopController
    private val exited = CountDownLatch(1)

    @BeforeTest fun start() {
        EventQueue.invokeAndWait {
            val recovery = RecoveryStore(directory.resolve("work"))
            session = DesktopSession(state, "Layer", "Paper", "Copy", recovery = recovery)
            controller = DesktopController(
                session, DesktopPreferences(directory), WindowState(size = DpSize(1024.dp, 720.dp)),
                FileLabels("Open", "Save", "Export", "Untitled", "Recovered", "Reference"),
            ) { exited.countDown() }
        }
    }

    @AfterTest fun stop() {
        EventQueue.invokeAndWait {
            controller.dispose()
            session.close()
        }
        assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        directory.deleteRecursively()
    }

    private fun runOnUi(action: () -> Unit) {
        EventQueue.invokeAndWait(action)
        state.awaitDocumentIo()
        assertNull(session.error)
    }

    private fun edit(action: DesktopSession.() -> Unit) = runOnUi {
        session.action()
        session.settled {}
    }

    @Test fun whiteMaskPaintedGraySavesInPlaceAndKeepsItsPaddingAfterReopen() {
        val file = directory.resolve("Ink.revp")
        runOnUi { session.create(64, 64, transparent = true) }
        edit { layer(LayerEdit.Node(0, NodeAction.AddMask)) }
        runOnUi { session.save(file) }
        assertNotEquals(Res.string.tree_mask_defaults_saved, state.actions.message)
        edit {
            state.color = Color.Gray
            state.diameter = 12f
            down(32f, 32f, 1f, StudioTool.Brush)
            up()
        }
        fun maskPreview() = assertNotNull(state.document.current?.maskPreview).toPixelMap()
        val painted = maskPreview()[32, 32]
        assertTrue(painted.red in 0.1f..0.9f)
        assertEquals(Color.White, maskPreview()[1, 1])
        var completed = false
        runOnUi { controller.save { completed = true } }
        assertTrue(completed)
        assertNull(controller.modal)
        assertFalse(state.document.modified)
        assertEquals(Res.string.tree_mask_defaults_saved, state.actions.message)
        runOnUi { session.open(file) }
        assertEquals(file, session.target)
        val node = assertNotNull(state.document.current).node
        assertTrue(node.maskSelected)
        assertFalse(node.maskDefaultBlack)
        assertEquals(painted, maskPreview()[32, 32])
        assertEquals(Color.White, maskPreview()[1, 1])
    }

    @Test fun failedInPlaceSaveKeepsTheOriginalAndOnlyContinuesCloseAfterSavingOra() {
        // Start with an ORA mask whose original color channels cannot be represented by a REVP mask.
        val source = directory.resolve("Colored.ora")
        val masked = LayerInfo(0, "Ink", true, 255, node = LayerNode(maskEnabled = true))
        try {
            assertTrue(Core.replaceDocument(
                2, 1, listOf(masked), arrayOf(intArrayOf(-1, -1)), 0, arrayOf(intArrayOf(-1, 0xffff0000.toInt())),
            ))
            DocumentFiles.save(source)
        } finally {
            Core.closeDocument()
        }
        runOnUi { session.open(source) }
        edit { layer(LayerEdit.Node(0, NodeAction.RemoveMask)) }
        val original = directory.resolve("Sketch.v2.REVP")
        runOnUi { session.save(original) }
        val bytes = original.readBytes()
        edit { command(Command.Undo) }
        assertTrue(state.document.current!!.node.hasMask)
        val edited = state.document
        assertTrue(edited.modified)
        runOnUi { controller.execute(Command.Close) }
        val close = assertIs<Modal.Unsaved>(controller.modal)
        runOnUi {
            controller.modal = null
            controller.save(done = close.proceed)
        }
        val prompt = assertIs<Modal.SaveOra>(controller.modal)
        assertEquals(Res.string.tree_revp_mask, prompt.reason)
        assertEquals("Sketch.v2.ora", prompt.suggestedName)
        assertEquals(listOf("ora"), state.pickerExtensions(Command.SaveAs, "ora"))
        assertEquals(listOf("ora", "revp"), state.pickerExtensions(Command.SaveAs))
        assertEquals(edited, state.document)
        assertEquals(original, session.target)
        assertContentEquals(bytes, original.readBytes())
        assertEquals(1L, exited.count)

        // Cancel, retry and deliver a stale confirmation from the old prompt.
        runOnUi { controller.modal = null }
        runOnUi { controller.save(done = close.proceed) }
        val retry = assertIs<Modal.SaveOra>(controller.modal)
        runOnUi { controller.saveAsOra(prompt) }
        assertSame(retry, controller.modal)
        assertFalse(controller.choosing)
        val copy = directory.resolve(retry.suggestedName)
        val destination = FileVersion.observe(copy)
        EventQueue.invokeAndWait {
            controller.modal = null
            controller.saveTo(destination, export = false, done = retry.done)
        }
        assertTrue(exited.await(20, TimeUnit.SECONDS))
        assertNull(session.error)
        assertEquals(copy, session.target)
        assertTrue(copy.length() > 0)
        assertFalse(state.document.modified)
        assertContentEquals(bytes, original.readBytes())
    }

    @Test fun saveAsOversizedPatternCollectionOffersOraWithoutPublishingAPartialFile() {
        val random = Random(42)
        val image = BufferedImage(800, 800, BufferedImage.TYPE_INT_ARGB).apply {
            setRGB(0, 0, width, height, IntArray(width * height) { random.nextInt() or 0xff000000.toInt() }, 0, width)
        }.toComposeImageBitmap()
        // Only imported generators retain the full tile. A painted fill would clip it to the canvas.
        val source = directory.resolve("Generator.ora")
        val target = directory.resolve("Large.revp")
        try {
            importPatternGenerator(64, 40)
            DocumentFiles.save(source)
            DocumentFiles.save(target)
        } finally {
            Core.closeDocument()
        }
        val original = target.readBytes()
        runOnUi { session.open(source) }
        val id = assertNotNull(state.document.current).id
        runOnUi { session.layer(LayerEdit.Pattern(state.document.active, id, image)) }
        // A single tile fits Android v1. Only their combined Base64 payload exceeds our tree budget.
        repeat(9) {
            val current = assertNotNull(state.document.current)
            edit { layer(LayerEdit.Action(state.document.active, current.id, Command.Duplicate)) }
        }
        val destination = FileVersion.observe(target)
        var completed = false
        runOnUi { controller.saveTo(destination, export = false) { completed = true } }
        val replace = assertIs<Modal.Replace>(controller.modal)
        runOnUi {
            controller.modal = null
            replace.write()
        }
        val prompt = assertIs<Modal.SaveOra>(controller.modal)
        assertEquals(Res.string.tree_revp_limit, prompt.reason)
        assertEquals("Large.ora", prompt.suggestedName)
        assertTrue(state.document.modified)
        assertEquals(source, session.target)
        assertContentEquals(original, target.readBytes())
        assertFalse(completed)
        val copy = directory.resolve(prompt.suggestedName)
        val ora = FileVersion.observe(copy)
        runOnUi {
            controller.modal = null
            controller.saveTo(ora, export = false, done = prompt.done)
        }
        assertTrue(completed)
        assertEquals(copy, session.target)
        assertContentEquals(original, target.readBytes())
        assertFalse(state.document.modified)
    }
}
