// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import com.reverie.paint.desktop.core.desktopRasterLimitsFor
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.studio.Command
import com.reverie.paint.studio.LayerEdit
import com.reverie.paint.studio.PaintingSavedSelection
import com.reverie.paint.studio.SavedSelectionEdit
import com.reverie.paint.studio.StudioDocument
import com.reverie.paint.studio.StudioLayer
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.create.CanvasCreationOptions
import com.reverie.paint.studio.resources.*
import java.awt.EventQueue
import java.io.File
import javax.swing.filechooser.FileNameExtensionFilter
import javax.swing.plaf.basic.BasicFileChooserUI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopControllerFormatTest {
    @Test fun oversizedHomePresetsExplainTheLimitWithoutStartingAProject() {
        val root = createTempDirectory("quick-create-").toFile()
        val state = StudioState()
        lateinit var session: DesktopSession
        try {
            EventQueue.invokeAndWait {
                session = DesktopSession(
                    state, "Layer", "Paper", "Copy", recovery = RecoveryStore(root.resolve("copies")),
                )
                val controller = DesktopController(
                    session, DesktopPreferences(root), WindowState(size = DpSize(1024.dp, 720.dp)),
                    FileLabels("Open", "Save", "Export", "Untitled", "Recovered", "Reference"),
                ) {}
                try {
                    val small = desktopRasterLimitsFor(256L shl 20, null)
                    assertTrue(small.planeLimit(2048, 2048) > 0)
                    controller.createCanvas(2480, 3508, maxLayers = small::planeLimit)
                    assertEquals(Res.string.create_over_budget, session.error?.title)
                    assertEquals(Res.string.create_pixel_error, session.error?.description)
                    session.error = null
                    val tiny = desktopRasterLimitsFor(64L shl 20, null)
                    controller.createCanvas(
                        1920, 1080, CanvasCreationOptions(animation = true), maxLayers = tiny::planeLimit,
                    )
                    assertEquals(Res.string.create_pixel_error, session.error?.description)
                    assertNull(session.pendingCanvas)
                    assertFalse(state.busy)
                    assertEquals(0, state.document.width)
                } finally {
                    controller.dispose()
                    session.close()
                }
            }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun movieChoicesStaySeparateFromSingleImageFormatsAndKeepDotsInTheSuggestedTitle() {
        val state = StudioState()
        val choices = state.pickerExtensions(Command.Animation)
        assertEquals(listOf("gif", "zip", "mp4", "webp"), choices)
        assertFalse("mp4" in state.pickerExtensions(Command.Export))
        assertFalse("zip" in state.pickerExtensions(Command.Export))
        assertTrue("webp" in state.pickerExtensions(Command.Export))
        // Swing normally clears selectedFile before a filter-changed listener can inspect it.
        EventQueue.invokeAndWait {
            val chooser = AnimationFileChooser(null, "Scene.1").apply {
                isAcceptAllFileFilterUsed = false
                choices.forEach { addChoosableFileFilter(FileNameExtensionFilter(it, it)) }
                fileFilter = choosableFileFilters.first()
                suggest(choices.first())
            }
            for ((i, extension) in choices.withIndex()) {
                chooser.fileFilter = chooser.choosableFileFilters[i]
                assertEquals("Scene.1.$extension", chooser.selectedFile?.name)
            }
            val editor = chooser.ui as? BasicFileChooserUI
            if (editor != null) {
                editor.fileName = "custom"
                chooser.fileFilter = chooser.choosableFileFilters.first()
                assertEquals("custom", editor.fileName)
            }
            chooser.selectedFile = File(chooser.currentDirectory, "mine.gif")
            chooser.fileFilter = chooser.choosableFileFilters.last()
            assertNotEquals("Scene.1.webp", chooser.selectedFile?.name)
        }
    }

    private val invert = LayerAdjustment.Invert.encode()

    @Test fun onlyRevpPatternSaveLimitsSuggestAnotherFormat() {
        fun message(issue: FileError) = SessionError(Res.string.file_error, FileFailure(issue, null)).description
        assertEquals(Res.string.tree_revp_limit, message(FileError.REVP_LIMIT))
        assertEquals(Res.string.file_issue_limit, message(FileError.LIMIT))
    }

    @Test fun kraPickerAcceptsLocalSelectionsButNotGlobalOrOrphanedSelections() {
        val state = StudioState()
        val ink = StudioLayer(1L, "Ink", true, false, 255)
        val doc = StudioDocument(128, 80, listOf(ink), 0, false, false, false)
        state.document = doc
        assertEquals(DocumentFiles.exportExtensions, state.pickerExtensions(Command.Export))
        for (row in listOf(ink.copy(node = LayerNode(maskEnabled = true)), ink.copy(colorLabel = 2))) {
            state.document = doc.copy(layers = listOf(row))
            assertEquals(listOf("kra"), state.pickerExtensions(Command.Export, "kra"))
            assertEquals(listOf("psd"), state.pickerExtensions(Command.Export, "psd"))
            assertFalse("kra" in state.pickerExtensions(Command.SaveAs))
        }
        state.document = doc.copy(layers = listOf(ink.copy(isBackground = true)))
        assertEquals(listOf("kra"), state.pickerExtensions(Command.Export, "kra"))
        val local = PaintingSavedSelection("1", "Outline", null, ink.id)
        state.savedSelections.publish(listOf(local), reset = true)
        assertTrue(state.pickerExtensions(Command.Export, "kra").isEmpty())
        state.document = doc
        assertEquals(listOf("kra"), state.pickerExtensions(Command.Export, "kra"))
        assertTrue(state.pickerExtensions(Command.Export, "psd").isEmpty())
        state.savedSelections.publish(listOf(local.copy(hostId = null)), reset = true)
        assertEquals(DocumentFiles.flatExportExtensions, state.pickerExtensions(Command.Export))
        assertTrue(state.pickerExtensions(Command.Export, "kra").isEmpty())
    }

    @Test fun projectPickerKeepsOraFirstAndRejectsOnlyUnsupportedTrees() {
        val state = StudioState()
        val ink = StudioLayer(1L, "Ink", true, false, 255)
        val filter = ink.copy(id = 2L, node = LayerNode(LayerKind.Adjustment, argument = invert))
        val plain = StudioDocument(128, 80, listOf(ink), 0, false, false, false)
        state.document = plain
        assertEquals(listOf("ora", "revp"), state.pickerExtensions(Command.SaveAs))
        assertEquals(listOf("psd"), state.pickerExtensions(Command.Export, "psd"))
        val filtered = plain.copy(layers = listOf(ink, filter))
        state.document = filtered
        assertEquals(listOf("ora", "revp"), state.pickerExtensions(Command.SaveAs))
        assertEquals(listOf("ora"), state.pickerExtensions(Command.Recovery))
        assertEquals(DocumentFiles.flatExportExtensions, state.pickerExtensions(Command.Export))
        assertTrue(state.pickerExtensions(Command.Export, "psd").isEmpty())

        val pattern = LayerNode(LayerKind.Pattern, argument = 65537)
        for (node in listOf(
            LayerNode(LayerKind.Clone), LayerNode(LayerKind.Fill), LayerNode(LayerKind.PaintedFill),
            pattern, pattern.copy(maskEnabled = false), pattern.copy(maskEnabled = true, maskSelected = true),
            LayerNode(maskEnabled = false), LayerNode(LayerKind.Group, maskEnabled = false),
            LayerNode(LayerKind.PaintedFill, maskEnabled = true),
        )) {
            state.document = plain.copy(layers = listOf(ink, ink.copy(id = 2L, node = node)))
            assertEquals(listOf("ora", "revp"), state.pickerExtensions(Command.SaveAs))
        }
        val group = ink.copy(id = 3L, node = LayerNode(LayerKind.Group))
        for (child in listOf(pattern, pattern.copy(maskEnabled = true), filter.node, LayerNode(maskEnabled = true))) {
            state.document = plain.copy(layers = listOf(ink.copy(node = child.copy(depth = 1)), group))
            assertEquals(listOf("ora", "revp"), state.pickerExtensions(Command.SaveAs))
        }
        val unsupported = listOf(
            LayerNode(LayerKind.Clone, maskEnabled = true),
            filter.node.copy(maskEnabled = true),
        )
        for (node in unsupported) {
            state.document = filtered.copy(layers = filtered.layers + ink.copy(id = 3L, node = node))
            assertEquals(listOf("ora"), state.pickerExtensions(Command.SaveAs), node.toString())
            assertEquals(DocumentFiles.openExtensions, state.pickerExtensions(Command.Open))
        }
    }

    @Test fun groupedMaskCloneAndLocalSelectionSaveInPlace() {
        val root = createTempDirectory("controller-format-").toFile()
        val state = StudioState()
        lateinit var session: DesktopSession
        lateinit var controller: DesktopController
        EventQueue.invokeAndWait {
            session = DesktopSession(state, "Layer", "Paper", "Copy", recovery = RecoveryStore(root.resolve("copies")))
            controller = DesktopController(
                session, DesktopPreferences(root), WindowState(size = DpSize(1024.dp, 720.dp)),
                FileLabels("Open", "Save", "Export", "Untitled", "Recovered", "Reference"),
            ) {}
        }
        fun await(action: (() -> Unit) -> Unit) {
            val done = CountDownLatch(1)
            EventQueue.invokeAndWait { action { done.countDown() } }
            assertTrue(done.await(20, TimeUnit.SECONDS), "Controller operation failed: ${session.error}")
            assertNull(session.error)
        }
        fun edit(change: LayerEdit) = await { done ->
            session.layer(change)
            session.settled(done)
        }
        try {
            await { session.create(128, 80, transparent = true, done = it) }
            val kra = root.resolve("mixed.KRA")
            val existingKra = root.resolve("existing.kra").apply { writeText("original") }
            val occupied = FileVersion.observe(existingKra)
            EventQueue.invokeAndWait { controller.saveTo(occupied, export = true) }
            assertEquals(Res.string.kra_new_file, session.error?.description)
            assertEquals("original", existingKra.readText())
            assertNull(controller.modal)
            EventQueue.invokeAndWait { session.error = null }

            val stale = FileVersion.observe(kra)
            edit(LayerEdit.Node(0, NodeAction.AddAdjustment, invert, "Invert"))
            EventQueue.invokeAndWait { controller.saveTo(stale, export = true) }
            assertEquals(Res.string.tree_kra_unsupported, session.error?.description)
            assertFalse(kra.exists())
            assertNull(controller.modal)
            EventQueue.invokeAndWait { session.error = null }
            val project = root.resolve("mixed.REVP")
            val empty = FileVersion.observe(project)
            await { controller.saveTo(empty, export = false, done = it) }
            assertEquals(project, session.target)
            edit(LayerEdit.Rename(0, "Ink"))
            assertTrue(state.document.modified)
            await { controller.save(done = it) }
            assertFalse(state.document.modified)
            await { session.open(project, done = it) }
            assertEquals(project, session.target)
            assertEquals("Ink", state.document.layers.first().name)
            assertEquals(invert, state.document.layers.single { it.node.adjustment }.node.argument)

            val psd = root.resolve("mixed.PSD")
            val destination = FileVersion.observe(psd)
            EventQueue.invokeAndWait { controller.saveTo(destination, export = true) }
            assertEquals(Res.string.tree_psd_unsupported, session.error?.description)
            assertFalse(psd.exists())
            EventQueue.invokeAndWait { session.error = null }

            edit(LayerEdit.Node(0, NodeAction.AddMask))
            await { controller.save(done = it) }
            await { session.open(project, done = it) }
            assertEquals(project, session.target)
            assertTrue(state.document.current!!.node.maskSelected)
            assertEquals(invert, state.document.layers.last().node.argument)

            edit(LayerEdit.Select(0))
            edit(LayerEdit.Node(0, NodeAction.Group, name = "Group"))
            val grouped = state.document.layers.map { it.node }
            await { controller.save(done = it) }
            assertFalse(state.document.modified)
            await { session.open(project, done = it) }
            assertEquals(project, session.target)
            assertEquals(grouped, state.document.layers.map { it.node })
            assertEquals(1, grouped.first().depth)
            assertTrue(grouped.first().hasMask)
            assertTrue(grouped[1].group)

            edit(LayerEdit.Node(0, NodeAction.Clone, name = "Clone"))
            await { controller.save(done = it) }
            assertEquals(Res.string.tree_clone_saved, state.actions.message)
            await { session.open(project, done = it) }
            assertEquals(project, session.target)
            val clone = state.document.layers.single { it.node.kind == LayerKind.Clone }
            assertEquals(0, clone.node.argument)
            assertEquals(1, clone.node.depth)
            assertFalse(state.document.modified)

            edit(LayerEdit.Select(0))
            await { done ->
                session.command(Command.SelectAllCanvas)
                session.settled(done)
            }
            EventQueue.invokeAndWait {
                session.editSavedSelection(SavedSelectionEdit.Save("Outline", state.document.current!!.id))
            }
            state.awaitDocumentIo()
            assertNull(session.error)
            val id = state.savedSelections.items.single().id
            assertEquals(listOf("ora", "revp"), state.pickerExtensions(Command.SaveAs))
            await { controller.save(done = it) }
            assertEquals(Res.string.tree_links_saved, state.actions.message)
            await { session.open(project, done = it) }
            assertEquals(project, session.target)
            assertFalse(state.document.modified)
            val item = state.savedSelections.items.single()
            assertEquals(id, item.id)
            assertEquals(state.document.layers.first().id, item.hostId)
            assertEquals("Outline", item.name)
        } finally {
            EventQueue.invokeAndWait {
                controller.dispose()
                session.close()
            }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
            root.deleteRecursively()
        }
    }
}
