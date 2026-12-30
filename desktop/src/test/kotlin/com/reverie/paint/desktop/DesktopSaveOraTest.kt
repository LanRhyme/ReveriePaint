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
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.LayerPose
import com.reverie.paint.studio.*
import com.reverie.paint.studio.resources.*
import java.awt.EventQueue
import java.awt.image.BufferedImage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.random.Random
import kotlin.test.*
import org.jetbrains.compose.resources.StringResource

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

    private fun blocked(reason: StringResource, action: DesktopSession.() -> Unit) {
        val before = Core.info()
        val history = state.history.session
        val document = state.document
        val timeline = state.animation.timeline
        EventQueue.invokeAndWait {
            session.action()
            session.settled {}
        }
        state.awaitDocumentIo()
        assertEquals(reason, session.error?.title)
        assertSame(document, state.document)
        assertSame(timeline, state.animation.timeline)
        assertSame(history, state.history.session)
        assertEquals(before, Core.info())
        EventQueue.invokeAndWait { session.error = null }
    }

    @Test fun coloredMaskOnAnotherLayerPreventsEveryFirstAnimationCommandAndLeavesOraEditable() {
        val source = directory.resolve("Color.ora")
        val image = directory.resolve("Frame.png")
        val mask = intArrayOf(-1, 0xffff0000.toInt(), 0x40808080)
        try {
            val ink = LayerInfo(0, "Ink", true, 255)
            val hidden = ink.copy(name = "Hidden", visible = false, node = LayerNode(maskEnabled = false))
            assertTrue(Core.replaceDocument(
                3, 1, listOf(hidden, ink), arrayOf(IntArray(3) { -1 }, IntArray(3)), 1, arrayOf(mask, null),
            ))
            DocumentFiles.save(source)
            DocumentFiles.export(image)
        } finally {
            Core.closeDocument()
        }
        val original = source.readBytes()
        runOnUi { session.open(source) }
        edit { command(Command.AddLayer) }
        edit { command(Command.Undo) }
        assertTrue(state.document.canRedo)
        val id = state.document.layers[1].id
        val reason = Res.string.timeline_mask_incompatible
        blocked(reason) { editTimeline(TimelineEdit.Key(id, TimelineAction.Enable, 0)) }
        for (action in listOf(TimelineBatch.Clear, TimelineBatch.Paste)) {
            blocked(reason) { editTimeline(TimelineEdit.Batch(id, action, listOf(0))) }
        }
        blocked(reason) { editTimeline(TimelineEdit.Motion(id, listOf(LayerPose(0, tx = 1f, px = 0f, py = 0f)))) }
        blocked(reason) { importTimelineMedia(id, 0, 12, listOf(FileVersion.observe(image))) }
        blocked(reason) { importStoryboard("Shots", null, "1\n00:00:00,000 --> 00:00:01,000\nHello\n") }
        assertNull(Core.timeline())
        assertEquals(source, session.target)
        assertContentEquals(original, source.readBytes())
        edit { command(Command.Redo) }
        assertEquals(3, state.document.layers.size)
        val copy = directory.resolve("Retained.ora")
        runOnUi { session.save(copy) }
        runOnUi { session.open(copy) }
        assertContentEquals(mask, IntArray(3).also { assertTrue(Core.readLayer(0, it, mask = true)) })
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
        edit { command(Command.AddLayer) }
        val id = assertNotNull(state.document.current).id
        edit { editTimeline(TimelineEdit.Key(id, TimelineAction.Enable, 0)) }
        assertNotNull(state.animation.timeline)
        runOnUi { session.save(file) }
        runOnUi { session.open(file) }
        assertNotNull(state.animation.timeline)
        assertEquals(painted, assertNotNull(state.document.layers.first().maskPreview).toPixelMap()[32, 32])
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
        val paint = state.document.layers.first()
        blocked(Res.string.timeline_pattern_limit) {
            editTimeline(TimelineEdit.Key(paint.id, TimelineAction.Enable, 0))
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

    @Test fun animationOnlyChargesTheResultingGeneratorTilesIncludingNestedCopies() {
        val source = directory.resolve("Generators.ora")
        try {
            val ink = LayerInfo(0, "Ink", true, 255)
            val tile = ink.copy(node = LayerNode(LayerKind.Pattern, depth = 1, argument = LayerNode.SINGLE_PIXEL_TILE))
            val group = ink.copy(name = "Group", node = LayerNode(LayerKind.Group))
            assertTrue(Core.replaceDocument(
                8, 8, listOf(ink, tile, tile.copy(name = "Solid"), group),
                arrayOf(IntArray(64), intArrayOf(-1), intArrayOf(-1), intArrayOf()), 0,
            ))
            DocumentFiles.save(source)
        } finally {
            Core.closeDocument()
        }
        runOnUi { session.open(source) }
        val layers = state.document.layers
        edit { editTimeline(TimelineEdit.Key(layers[0].id, TimelineAction.Enable, 0)) }
        val random = Random(37)
        val image = BufferedImage(1792, 1792, BufferedImage.TYPE_INT_ARGB).apply {
            setRGB(0, 0, width, height, IntArray(width * height) { random.nextInt() or 0xff000000.toInt() }, 0, width)
        }.toComposeImageBitmap()
        edit { layer(LayerEdit.Select(1)) }
        edit { layer(LayerEdit.Pattern(1, layers[1].id, image)) }
        // Replacing the same tile does not consume two slots.
        edit { layer(LayerEdit.Pattern(1, layers[1].id, image)) }
        edit { layer(LayerEdit.Select(2)) }
        val reason = Res.string.timeline_pattern_limit
        blocked(reason) { layer(LayerEdit.Pattern(2, layers[2].id, image)) }
        blocked(reason) { layer(LayerEdit.Action(3, layers[3].id, Command.Duplicate)) }
        edit { layer(LayerEdit.Select(1)) }
        blocked(reason) { command(Command.Duplicate) }
        assertEquals(-1, Core.fillLayerPattern(2)?.single())
        // A solid generator has no embedded PNG and remains duplicable.
        edit { layer(LayerEdit.Select(2)) }
        edit { command(Command.Duplicate) }
        assertEquals(5, state.document.layers.size)
        assertNotNull(state.animation.timeline)
    }
}
