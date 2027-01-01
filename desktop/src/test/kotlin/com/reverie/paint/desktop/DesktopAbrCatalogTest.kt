// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import com.reverie.paint.desktop.DesktopAbrFixture.Tip
import com.reverie.paint.desktop.DesktopAbrFixture.computed
import com.reverie.paint.desktop.DesktopAbrFixture.material
import com.reverie.paint.desktop.DesktopAbrFixture.modern
import com.reverie.paint.desktop.DesktopAbrFixture.paper
import com.reverie.paint.desktop.DesktopAbrFixture.sampled
import com.reverie.paint.desktop.DesktopAbrFixture.split
import com.reverie.paint.desktop.DesktopAbrFixture.unsupported
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.studio.StudioBrushPackKind
import com.reverie.paint.studio.StudioStamps
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import java.awt.EventQueue
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.*

class DesktopAbrCatalogTest {
    private val root = Files.createTempDirectory("abr-picker-").toFile()
    private val limit = StudioStamps.MAX_STAMPS
    private val nib = Tip("nib", 3, byteArrayOf(-1, 20, 0))
    private val empty = Tip("empty", 3, ByteArray(3))

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun file(name: String, bytes: ByteArray) = root.resolve(name).apply { writeBytes(bytes) }

    private fun rejected(error: FileError, block: () -> Unit) {
        assertEquals(error, assertFailsWith<FileFailure>(block = block).issue)
    }

    @Test fun mixedPacksKeepSourceSlotsAndIgnoreUnselectedEmptyTipsAndMaterials() {
        val first = file("Wool.ABR", modern(
            computed(), unsupported(), sampled("Ink", nib.id, 700), sampled("Blank", empty.id),
            tips = listOf(empty, nib),
        ))
        val second = file("Fall.abr", modern(
            material(), sampled("Ink", nib.id), tips = listOf(split, nib), patterns = listOf(paper),
        ))
        val existing = List(limit - 2) { if (it == 0) "ink" else "Brush $it" }
        val catalog = DesktopAbrCatalog.inspect(listOf(first, second), existing)
        assertTrue(catalog.needsPicker)
        assertEquals(2, catalog.capacity)
        assertEquals(listOf("Slanted Ink", "Ink", "Blank", "Woven", "Ink"), catalog.choices.map { it.name })
        assertEquals(listOf(1, 2, 3, 1, 2), catalog.choices.map { it.ordinal })
        val round = StudioBrushPackKind.Round
        val sampled = StudioBrushPackKind.Sampled
        assertEquals(listOf(round, sampled, sampled, round, sampled), catalog.choices.map { it.kind })
        assertEquals(700, catalog.choices[1].diameter)
        assertEquals("Fall.abr", catalog.choices.last().pack)
        rejected(FileError.LIMIT) { catalog.prepare() }
        rejected(FileError.LIMIT) { catalog.prepare(emptySet()) }
        rejected(FileError.LIMIT) { catalog.prepare(setOf(1, 3, 4)) }
        rejected(FileError.DAMAGED) { catalog.prepare(setOf(-1)) }
        rejected(FileError.DAMAGED) { catalog.prepare(setOf(0, 5)) }
        rejected(FileError.FEATURES) { catalog.prepare(setOf(3, 2)) }
        val staged = catalog.prepare(linkedSetOf(4, 1))
        assertEquals(1, staged.skipped)
        assertEquals(listOf("Ink (2)", "Ink (3)"), staged.batch.entries.map { it.name })
        assertEquals(listOf(700f, 48f), staged.batch.entries.map { it.preset?.diameter })
        staged.batch.entries.forEach { assertContentEquals(nib.pixels, staged.batch.masks[it.id]) }
        assertEquals(setOf(first, second), root.listFiles()?.toSet())
    }

    @Test fun changingAMatchingDescriptorEvenWithTheSameSizeAndTimestampCannotSwapTheChoice() {
        val source = file("A.abr", modern(sampled("Blue", nib.id), tips = listOf(nib)))
        val other = file("B.abr", modern(computed()))
        val names = List(limit - 1) { "Previous $it" }
        val catalog = DesktopAbrCatalog.inspect(listOf(source, other), names)
        val stamp = Files.getLastModifiedTime(source.toPath())
        val length = source.length()
        source.writeBytes(modern(sampled("Gold", nib.id), tips = listOf(nib)))
        Files.setLastModifiedTime(source.toPath(), stamp)
        assertEquals(length, source.length())
        rejected(FileError.CHANGED) { catalog.prepare(setOf(0)) }
        assertEquals("Slanted Ink", catalog.prepare(setOf(1)).batch.entries.single().name)
        assertTrue(other.renameTo(root.resolve("moved.abr")))
        rejected(FileError.CHANGED) { catalog.prepare(setOf(1)) }
        rejected(FileError.LIMIT) { DesktopAbrCatalog.inspect(listOf(source), names + "Full") }
        rejected(FileError.LIMIT) { DesktopAbrCatalog.inspect(emptyList(), emptyList()) }
        rejected(FileError.EXTENSION) { DesktopAbrCatalog.inspect(listOf(file("bad.bin", byteArrayOf(1))), names) }
    }

    @Test fun oversizeSelectionReadsOnlyTheChosenTipsAndRestoresItsTextures() {
        val tips = List(90) { Tip("tip$it", 2, byteArrayOf(-1, it.toByte())) }
        val source = file("Big.abr", modern(
            *Array(tips.size) { sampled("Brush $it", tips[it].id) }, material(),
            tips = tips + split, patterns = listOf(paper),
        ))
        val catalog = DesktopAbrCatalog.inspect(listOf(source), emptyList())
        assertTrue(catalog.needsPicker)
        assertEquals(91, catalog.choices.size)
        val abr = catalog.prepare(setOf(90, 89, 3))
        assertEquals(listOf("Brush 3", "Brush 89", "Woven"), abr.batch.entries.map { it.name })
        assertEquals(0, abr.skipped)
        val state = StudioState()
        val store = DesktopStampStore(root)
        abr.commit(DesktopBrushAssets(root), store, emptyList())(state)
        assertEquals(1, state.presets.customMaskTips.size)
        assertEquals(1, state.presets.customPatterns.size)
        assertEquals(state.stamps.items.first().id, state.stamps.selectedId)
        val restored = StudioStamps()
        val reopened = DesktopStampStore(root)
        reopened.restore(restored)
        val first = assertNotNull(reopened.export(restored.items.first()))
        val next = assertNotNull(reopened.export(restored.items[1]))
        assertContentEquals(tips[3].pixels, first.mask)
        assertContentEquals(tips[89].pixels, next.mask)
        assertNotNull(restored.items.last().preset?.surface)
    }

    @Test fun galleryDropCanCancelOrRetryTheChooserAndStillImportsASmallPackDirectly() {
        val source = file("Sets.abr", modern(
            *Array(limit + 1) { sampled("Pen $it", nib.id) }, tips = listOf(nib),
        ))
        val prefs = DesktopPreferences(root)
        val state = StudioState()
        lateinit var controller: DesktopController
        lateinit var session: DesktopSession
        EventQueue.invokeAndWait {
            session = DesktopSession(
                state, "Layer", "Paper", "Copy", recovery = RecoveryStore(root.resolve("copies")),
            )
            controller = DesktopController(
                session, prefs, WindowState(size = DpSize(1024.dp, 720.dp)),
                FileLabels("Open", "Save", "Export", "Untitled", "Recovered", "Reference"),
            ) {}
            controller.completeSetup(true, 1f, 1f, state.style, true)
        }
        fun drop() {
            EventQueue.invokeAndWait { controller.importAbrStamps("Import", listOf(source)) }
            state.awaitDocumentIo()
        }
        try {
            drop()
            val old = assertIs<Modal.StampPicker>(controller.modal)
            EventQueue.invokeAndWait { controller.finishStampImport(old, null) }
            assertNull(controller.modal)
            assertTrue(state.stamps.items.isEmpty())
            drop()
            val retry = assertIs<Modal.StampPicker>(controller.modal)
            source.appendBytes(byteArrayOf(1))
            EventQueue.invokeAndWait {
                controller.finishStampImport(old, setOf(0))
                assertSame(retry, controller.modal)
                controller.finishStampImport(retry, setOf(1))
            }
            state.awaitDocumentIo()
            assertEquals(Res.string.abr_picker_changed, session.error?.description)
            assertTrue(state.stamps.items.isEmpty())
            EventQueue.invokeAndWait { session.error = null }
            source.writeBytes(modern(*Array(limit + 1) { sampled("Pen $it", nib.id) }, tips = listOf(nib)))
            drop()
            val third = assertIs<Modal.StampPicker>(controller.modal)
            EventQueue.invokeAndWait { controller.finishStampImport(third, linkedSetOf(limit, 1)) }
            state.awaitDocumentIo()
            assertEquals(Modal.BrushReport(2, 2, 0, true), controller.modal)
            assertEquals(listOf("Pen 1", "Pen $limit"), state.stamps.items.map { it.name })
            EventQueue.invokeAndWait { controller.modal = null }
            source.writeBytes(modern(computed()))
            drop()
            assertEquals(Modal.BrushReport(1, 1, 0, true), controller.modal)
            assertEquals("Slanted Ink", state.stamps.items.single { it.id == state.stamps.selectedId }.name)
            EventQueue.invokeAndWait { controller.modal = null }
            val before = state.stamps.items
            source.writeBytes(modern(sampled("Fine", nib.id), sampled("Broad", nib.id), tips = listOf(nib)))
            val show = controller.stageStampImport(before, offerSubset = true) {
                DesktopAbrCatalog.inspect(listOf(source), before.map { it.name })
            }
            EventQueue.invokeAndWait { show() }
            val small = assertIs<Modal.StampPicker>(controller.modal)
            assertFalse(small.catalog.needsPicker)
            assertEquals(before, state.stamps.items)
            EventQueue.invokeAndWait { controller.finishStampImport(small, setOf(1)) }
            state.awaitDocumentIo()
            assertEquals(Modal.BrushReport(1, 1, 0, true), controller.modal)
            assertEquals(before.size + 1, state.stamps.items.size)
            assertEquals("Broad", state.stamps.current?.name)
        } finally {
            EventQueue.invokeAndWait {
                controller.dispose()
                session.close()
            }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        }
    }
}
