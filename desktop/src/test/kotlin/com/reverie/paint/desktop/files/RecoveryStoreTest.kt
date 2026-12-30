// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterMetadata
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.FileTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

class RecoveryStoreTest {
    private val directory = Files.createTempDirectory("恢复🌸").toFile()

    @AfterTest
    fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    @Test
    fun onlyTheOwnerCanSaveALiveCheckpointWithoutChangingTheCurrentDocument() {
        val root = directory.resolve("store")
        val output = directory.resolve("Past.ora")
        assertTrue(Core.newDocument(18, 20))
        RecoveryStore(root).use { store ->
            store.checkpoint(RasterMetadata(dpi = 254), maxSnapshots = 2)
            val earlier = store.snapshots().single()
            assertTrue(Core.newDocument(40, 33))
            store.checkpoint(RasterMetadata(dpi = 650), maxSnapshots = 2)
            val (later, original) = store.snapshots()
            assertEquals(earlier, original)
            val target = FileVersion.observe(output)
            RecoveryStore(root).use { other ->
                assertTrue(other.snapshots().isEmpty())
                assertTrue(other.abandoned().isEmpty())
                assertFailsWith<IOException> { other.copySnapshot(earlier, target) }
            }
            val before = Core.info()
            store.copySnapshot(earlier, target)
            assertEquals(before, Core.info())
            assertContentEquals(earlier.path.toFile().readBytes(), output.readBytes())
            assertEquals(listOf(later, earlier), store.snapshots())
            assertFailsWith<IOException> { store.copySnapshot(later, target) }
            assertFailsWith<IOException> { store.copySnapshot(later, FileVersion.observe(output)) }
            store.clear()
            assertTrue(store.snapshots().isEmpty())
            val removed = FileVersion.observe(directory.resolve("a.ora"))
            assertFailsWith<IOException> { store.copySnapshot(earlier, removed) }
        }
        assertEquals(254, DocumentFiles.load(output).metadata.dpi)
        assertEquals(18, Core.info().width)
    }

    @Test
    fun liveCopyRejectsRotatedSlotsAndForeignReplacements() {
        val root = directory.resolve("store")
        assertTrue(Core.newDocument(18, 20))
        RecoveryStore(root).use { store ->
            store.checkpoint()
            val first = store.snapshots().single()
            store.requireSnapshot(first)
            assertFailsWith<IOException> { store.requireSnapshot(FileVersion.recoveryFile(first.path)) }
            assertFailsWith<IOException> { store.requireOffered(first) }
            val output = directory.resolve("old.ora")
            val target = FileVersion.observe(output)
            store.checkpoint()
            val replacement = store.snapshots().single()
            assertEquals(first.path, replacement.path)
            assertFailsWith<IOException> { store.requireSnapshot(first) }
            store.requireSnapshot(replacement)
            assertFailsWith<IOException> { store.copySnapshot(first, target) }
            assertFailsWith<IOException> { store.copySnapshot(replacement, FileVersion.observe(root.resolve("a.ora"))) }
            val extra = directory.resolve("other.revp")
            assertFailsWith<IOException> { store.copySnapshot(replacement, FileVersion.observe(extra)) }
            replacement.path.toFile().writeText("external change")
            assertFailsWith<IOException> { store.requireSnapshot(replacement) }
            assertFailsWith<IOException> { store.copySnapshot(replacement, target) }
            assertFalse(output.exists())
            assertFalse(extra.exists())
            assertEquals("external change", replacement.path.toFile().readText())
        }
    }

    @Test
    fun onlyTheDisplayedDraftCanBeCopiedAndRescanningExpiresEvenAnUnchangedRow() {
        val root = directory.resolve("store")
        val output = directory.resolve("export.ORA")
        assertTrue(Core.newDocument(18, 20))
        RecoveryStore(root).use { it.checkpoint() }
        assertTrue(Core.newDocument(35, 29))
        RecoveryStore(root).use { reader ->
            reader.checkpoint()
            val live = reader.snapshots().single()
            val draft = reader.history().single()
            val target = FileVersion.observe(output)
            val foreign = directory.resolve("external.ora").apply { writeText("other file") }
            fun reject(row: FileVersion) {
                assertFailsWith<IOException> { reader.requireOffered(row) }
                assertFailsWith<IOException> { reader.copySnapshot(row, target) }
                assertFalse(output.exists())
            }
            reject(FileVersion.observe(foreign))
            reject(FileVersion.recoveryFile(draft.path))
            reader.requireOffered(draft)
            assertFailsWith<IOException> { reader.requireSnapshot(draft) }

            val refreshed = reader.history().single()
            reject(draft)
            val restored = refreshed.path.toFile()
            assertTrue(reader.history(restored).isEmpty())
            reader.requireOffered(restored)
            reject(refreshed)

            val row = reader.history().single()
            val before = Core.info()
            reader.copySnapshot(row, target)
            assertEquals(before, Core.info())
            assertContentEquals(Files.readAllBytes(row.path), output.readBytes())
            reader.requireOffered(row)
            reader.requireSnapshot(live)
            assertEquals(listOf(live), reader.snapshots())
        }
        assertTrue(DocumentFiles.open(output))
        assertEquals(18, Core.info().width)
    }

    @Test
    fun aLateArrivalWhileWritingACopyIsNeverReplaced() {
        val output = directory.resolve("late.ora")
        val destination = FileVersion.observe(output)
        assertFailsWith<IOException> {
            writeNewCopy(destination) {
                it.write(77)
                output.writeText("other artwork")
            }
        }
        assertEquals("other artwork", output.readText())
        assertTrue(directory.listFiles().orEmpty().none { it.name.startsWith(".reverie-") })
    }

    @Test
    fun abandonedCopyRejectsLocksReplacementsAndOccupiedDestinations() {
        val root = directory.resolve("store")
        val output = directory.resolve("copy.ora")
        val target = FileVersion.observe(output)
        assertTrue(Core.newDocument(12, 14))
        RecoveryStore(root).use { it.checkpoint() }
        RecoveryStore(root).use { reader ->
            val row = reader.history().single()
            val marker = row.path.resolveSibling("session.lock")
            FileChannel.open(marker, WRITE).use { channel ->
                channel.lock().use {
                    assertFailsWith<IOException> { reader.requireOffered(row) }
                    assertFailsWith<IOException> { reader.copySnapshot(row, target) }
                }
            }
            assertFalse(output.exists())
            reader.requireOffered(row)
            val inside = root.resolve("copy.ora")
            assertFailsWith<IOException> { reader.copySnapshot(row, FileVersion.observe(inside)) }
            assertFalse(inside.exists())
            output.writeText("created while choosing")
            assertFailsWith<IOException> { reader.copySnapshot(row, target) }
            assertFailsWith<IOException> { reader.copySnapshot(row, FileVersion.observe(output)) }
            assertEquals("created while choosing", output.readText())
            assertTrue(output.delete())
            row.path.toFile().writeText("changed")
            assertFailsWith<IOException> { reader.requireOffered(row) }
            assertFailsWith<IOException> { reader.copySnapshot(row, target) }
            assertFalse(output.exists())
            assertEquals("changed", row.path.toFile().readText())
        }
    }

    @Test
    fun draftCopiesDoNotFollowRedirectedSessionsOrWriteThroughAliasesOfRecovery() {
        val root = directory.resolve("store")
        assertTrue(Core.newDocument(7, 3))
        RecoveryStore(root).use { it.checkpoint() }
        RecoveryStore(root).use { reader ->
            val row = reader.history().single()
            val alias = directory.resolve("redirect")
            try {
                Files.createSymbolicLink(alias.toPath(), root.toPath())
            } catch (error: IOException) {
                if (!System.getProperty("os.name").startsWith("Windows")) throw error
                assumeTrue("Symbolic links unavailable", false)
            }
            // Some Windows compatibility layers return success but create no directory entry.
            if (System.getProperty("os.name").startsWith("Windows")) {
                assumeTrue("Directory symlink unavailable", !Files.notExists(alias.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            }
            assertTrue(Files.isSymbolicLink(alias.toPath()))
            assertTrue(Files.isSameFile(alias.toPath(), root.toPath()))
            val inside = alias.resolve("new.ora")
            assertFailsWith<IOException> { reader.copySnapshot(row, FileVersion.observe(inside)) }
            assertFalse(inside.exists())
            Files.delete(alias.toPath())

            // The file stamp alone would still match if the parent link were followed.
            val output = directory.resolve("copy.ora")
            for (path in listOf(row.path, row.path.parent)) {
                val moved = Files.move(path, directory.resolve("outside").toPath())
                Files.createSymbolicLink(path, moved)
                try {
                    assertFailsWith<IOException> { reader.requireOffered(row) }
                    assertFailsWith<IOException> { reader.copySnapshot(row, FileVersion.observe(output)) }
                    assertFalse(output.exists())
                } finally {
                    Files.delete(path)
                    Files.move(moved, path)
                }
            }
            reader.requireOffered(row)
        }
    }

    @Test
    fun retentionChangeOnlyTrimsPublishedVersionsOwnedByThisSession() {
        assertTrue(Core.newDocument(18, 20))
        RecoveryStore(directory).use { it.checkpoint() }
        RecoveryStore(directory).use { owner ->
            val abandoned = owner.history().single()
            val before = abandoned.path.toFile().readBytes()
            repeat(6) { owner.checkpoint(RasterMetadata(strokeCount = it + 1), maxSnapshots = 8) }
            val original = owner.snapshots()
            owner.retainSnapshots(5)
            assertEquals(original.take(5), owner.snapshots())
            assertFalse(Files.exists(original.last().path))
            assertContentEquals(before, Files.readAllBytes(abandoned.path))
            owner.requireOffered(abandoned.path.toFile())
            val changed = owner.snapshots().last().path.toFile()
            changed.writeText("replacement")
            assertFailsWith<IOException> { owner.retainSnapshots(3) }
            assertEquals("replacement", changed.readText())
            assertEquals(original.take(5), owner.snapshots())
            assertContentEquals(before, Files.readAllBytes(abandoned.path))
        }
    }

    @Test
    fun clearingHistoryPreservesTheRestoredCopyOtherWindowsAndLaterArrivals() {
        assertTrue(Core.newDocument(18, 20))
        RecoveryStore(directory).use { writer -> repeat(3) { writer.checkpoint(maxSnapshots = 3) } }
        RecoveryStore(directory).use { it.checkpoint() }
        RecoveryStore(directory).use { other ->
            other.checkpoint()
            val locked = other.snapshots().single()
            RecoveryStore(directory).use { owner ->
                repeat(2) { owner.checkpoint(maxSnapshots = 3) }
                val restored = owner.history().first { it.path.fileName.toString() != "work.ora" }.path.toFile()
                val offered = owner.history(restored)
                assertEquals(3, offered.size)
                val live = owner.snapshots()
                val later = RecoveryStore(directory).use {
                    it.checkpoint()
                    it.snapshots().single()
                }
                val unrelated = restored.resolveSibling("archive.ora").apply { writeText("other file") }
                val preserved = listOf(restored, locked.path.toFile(), later.path.toFile(), unrelated)
                    .associateWith { it.readBytes() }

                owner.clearHistory(offered, live, restored)
                for (row in offered + live) assertFalse(Files.exists(row.path))
                assertTrue(owner.snapshots().isEmpty())
                for ((file, bytes) in preserved) assertContentEquals(bytes, file.readBytes())
                owner.requireOffered(restored)
                assertEquals(listOf(later.path), owner.history(restored).map { it.path })
                owner.requireOffered(restored)
                owner.checkpoint()
                assertTrue(Files.isRegularFile(owner.snapshots().single().path))
            }
        }
    }

    private fun RecoveryStore.assertHistoryRejected(files: List<FileVersion>, live: List<FileVersion>) {
        val current = this.snapshots()
        val before = (files + current).map { it.path.toFile() }.filter { it.isFile }.associateWith { it.readBytes() }
        assertFailsWith<IOException> { clearHistory(files, live) }
        assertEquals(current, this.snapshots())
        for ((file, bytes) in before) assertContentEquals(bytes, file.readBytes())
    }

    @Test
    fun expiredOrReplacedEntriesAbortTheWholeClearBeforeAnyDeletion() {
        assertTrue(Core.newDocument(18, 20))
        for (case in listOf("removed", "replaced", "live-replaced")) {
            val root = directory.resolve(case)
            repeat(2) { RecoveryStore(root).use { it.checkpoint() } }
            RecoveryStore(root).use { owner ->
                repeat(2) { owner.checkpoint(maxSnapshots = 3) }
                val offered = owner.history()
                val live = owner.snapshots()
                when (case) {
                    "removed" -> Files.delete(offered.last().path)
                    "replaced" -> offered.last().path.toFile().writeText("changed since scan")
                    "live-replaced" -> live.last().path.toFile().writeText("external edit")
                }
                owner.assertHistoryRejected(offered, live)
                owner.requireOffered(offered.first().path.toFile())
            }
        }
    }

    @Test
    fun aCheckpointPublishedWhileConfirmingInvalidatesTheEntireRequest() {
        assertTrue(Core.newDocument(18, 20))
        for (keep in listOf(1, 3)) {
            val root = directory.resolve("keep-$keep")
            RecoveryStore(root).use { it.checkpoint() }
            RecoveryStore(root).use { owner ->
                owner.checkpoint(maxSnapshots = keep)
                val offered = owner.history()
                val live = owner.snapshots()
                owner.checkpoint(RasterMetadata(strokeCount = 8), maxSnapshots = keep)
                val updated = owner.snapshots()
                if (keep == 1) assertEquals(live.single().path, updated.single().path)
                else assertEquals(live, updated.drop(1))
                owner.assertHistoryRejected(offered, live)
                owner.clearHistory(owner.history(), updated)
                assertTrue(owner.snapshots().isEmpty())
                assertTrue(owner.history().isEmpty())
            }
        }
    }

    @Test
    fun aSessionLockedAfterTheScanPreventsPartialDeletion() {
        assertTrue(Core.newDocument(18, 20))
        repeat(2) { RecoveryStore(directory).use { it.checkpoint() } }
        RecoveryStore(directory).use { owner ->
            owner.checkpoint()
            val offered = owner.history()
            val marker = offered.last().path.resolveSibling("session.lock")
            FileChannel.open(marker, WRITE).use { channel ->
                channel.lock().use { owner.assertHistoryRejected(offered, owner.snapshots()) }
            }
            owner.clearHistory(owner.history(), owner.snapshots())
            assertTrue(owner.history().isEmpty())
            assertTrue(owner.snapshots().isEmpty())
        }
    }

    @Test
    fun historyPreviewsUseScanVersionsAndNeverFollowARotatedSlot() {
        assertTrue(Core.newDocument(37, 24))
        RecoveryStore(directory).use { writer ->
            writer.checkpoint(RasterMetadata(strokeCount = 4))
            val old = writer.snapshots().single()
            assertEquals(4, readRecoveryPreview(old)?.strokes)
            assertTrue(Core.newDocument(40, 64))
            writer.checkpoint(RasterMetadata(strokeCount = 90))
            assertEquals(null, readRecoveryPreview(old))
            assertEquals(90, readRecoveryPreview(writer.snapshots().single())?.strokes)
        }
        RecoveryStore(directory).use { reader ->
            val row = reader.history().single()
            val preview = checkNotNull(readRecoveryPreview(row))
            assertEquals(90, preview.strokes)
            assertEquals(40, preview.width)
            assertEquals(64, preview.height)
            assertTrue(preview.image != null)
            val file = row.path.toFile()
            file.writeText("different version")
            assertEquals(null, readRecoveryPreview(row))
            assertFailsWith<IOException> { reader.requireOffered(file) }
            assertFailsWith<IOException> { reader.discard(file) }
            assertEquals("different version", file.readText())
        }
    }

    @Test
    fun startupOffersLatestNonemptyAbandonedDraftWithItsOriginalStamp() {
        assertTrue(Core.newDocument(7, 3))
        RecoveryStore(directory).use { reader ->
            assertEquals(null, reader.startupDraft())
            RecoveryStore(directory).use { writer ->
                repeat(3) { writer.checkpoint(maxSnapshots = 3) }
                assertEquals(null, reader.startupDraft())
                val (empty, newest, oldest) = writer.snapshots().map { it.path.toFile() }
                empty.writeBytes(byteArrayOf())
                listOf(oldest, newest, empty).forEachIndexed { index, file ->
                    Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(10_000L * (index + 1)))
                }
            }
            RecoveryStore(directory).use { live ->
                live.checkpoint()
                val draft = checkNotNull(reader.startupDraft())
                assertEquals(20_000L, draft.modifiedMillis)
                assertEquals(draft.file.length(), draft.sizeBytes)
                assertTrue(draft.sizeBytes > 0)
                reader.requireOffered(draft.file)
                // Deferring recovery keeps all copies available from the gallery.
                assertEquals(3, reader.abandoned().size)
                assertEquals(draft, reader.startupDraft())
                draft.file.writeText("replacement")
                assertFailsWith<IOException> { reader.requireOffered(draft.file) }
                assertEquals("replacement", draft.file.readText())
            }
        }
    }

    @Test
    fun rescanningDuringRecoveryNeverAuthorizesDeletionOfAReplacement() {
        assertTrue(Core.newDocument(7, 3))
        RecoveryStore(directory).use { it.checkpoint() }
        RecoveryStore(directory).use { reader ->
            val file = reader.abandoned().single()
            reader.requireOffered(file)
            file.writeText("replaced")
            assertFailsWith<IOException> { reader.requireOffered(file) }
            assertTrue(reader.abandoned(restored = file).isEmpty())
            assertFailsWith<IOException> { reader.discard(file) }
            assertEquals("replaced", file.readText())
        }
    }

    @Test
    fun recoveryDoesNotInheritMetadataFromThePreviousCheckpoint() {
        val expected = RasterMetadata(254, 10000L, 75, 256L)
        assertTrue(Core.newDocument(7, 3))
        RecoveryStore(directory).use { store ->
            store.checkpoint(expected.copy(strokeCount = 50, elapsedSeconds = 120))
            store.checkpoint(expected)
        }
        RecoveryStore(directory).use { next ->
            val copy = next.abandoned().single()
            val result = DocumentFiles.load(copy)
            assertTrue(result.writable)
            assertEquals(expected, result.metadata)
        }
    }

    @Test
    fun `live sessions stay private and a closed store leaves a recoverable drawing`() {
        assertTrue(Core.newDocument(7, 3))
        RecoveryStore(directory).use { reader ->
            RecoveryStore(directory).use { writer ->
                writer.checkpoint()
                val snapshot = snapshots().single()
                assertTrue(reader.abandoned().isEmpty())
                assertTrue(writer.abandoned().isEmpty())
                assertFailsWith<IOException> { reader.discard(snapshot) }
                reader.clear()
                assertTrue(snapshot.exists())
                assertTrue(Core.newDocument(3, 9))
                writer.checkpoint()
                assertEquals(snapshot, snapshots().single())
            }
            val copy = reader.abandoned().single()
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(copy))
            assertEquals(3, Core.info().width)
            assertEquals(9, Core.info().height)
            assertTrue(copy.isFile)
            reader.discard(copy)
        }
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test
    fun `newest recovery comes first and clearing one session never removes another`() {
        assertTrue(Core.newDocument(2, 2))
        RecoveryStore(directory).use { it.checkpoint() }
        val older = snapshots().single()
        Files.setLastModifiedTime(older.toPath(), FileTime.fromMillis(1000))
        RecoveryStore(directory).use { it.checkpoint() }
        val newer = snapshots().single { it != older }
        RecoveryStore(directory).use {
            it.checkpoint()
            assertEquals(listOf(newer, older), it.abandoned())
            it.clear()
            assertEquals(setOf(older, newer), snapshots().toSet())
            it.discard(older)
            it.checkpoint()
            it.clear()
        }
        assertEquals(listOf(newer), snapshots())
    }

    @Test
    fun `startup and checkpoint errors can be retried without losing a good copy`() {
        val root = directory.resolve("state")
        root.writeText("folder unavailable")
        assertTrue(Core.newDocument(2, 1))
        RecoveryStore(root).use {
            assertFailsWith<IOException> { it.checkpoint() }
            assertTrue(root.delete())
            it.checkpoint()
            val previous = snapshots().single()
            val bytes = previous.readBytes()
            Core.closeDocument()
            assertFailsWith<IOException> { it.checkpoint() }
            assertContentEquals(bytes, previous.readBytes())
            assertTrue(Core.newDocument(3, 1))
            it.checkpoint()
            assertTrue(DocumentFiles.open(previous))
            assertEquals(3, Core.info().width)
        }
    }

    @Test
    fun `discard rejects unlisted paths and copies replaced since the recovery prompt`() {
        val outsider = directory.resolve("work.ora")
        outsider.writeText("not a checkpoint")
        assertTrue(Core.newDocument(1, 1))
        RecoveryStore(directory).use { it.checkpoint() }
        RecoveryStore(directory).use {
            val copy = it.abandoned().single()
            assertFailsWith<IOException> { it.discard(outsider) }
            copy.appendText("modified")
            assertFailsWith<IOException> { it.discard(copy) }
            assertTrue(copy.exists())
            assertEquals("not a checkpoint", outsider.readText())
        }
    }

    @Test
    fun `only unpublished temporary files in inactive sessions are cleaned up`() {
        assertTrue(Core.newDocument(1, 1))
        RecoveryStore(directory).use { reader ->
            val temporary = RecoveryStore(directory).use { writer ->
                writer.checkpoint()
                val pending = snapshots().single().resolveSibling(".reverie-123.tmp")
                pending.writeText("still writing")
                assertTrue(reader.abandoned().isEmpty())
                assertTrue(pending.exists())
                pending
            }
            temporary.writeText("interrupted")
            val foreign = temporary.resolveSibling("other.tmp")
            foreign.writeText("keep")
            val copy = reader.abandoned().single()
            assertFalse(temporary.exists())
            assertTrue(foreign.isFile)
            reader.discard(copy)
            assertTrue(foreign.isFile)
        }
    }

    @Test
    fun `rolling checkpoints preserve good copies through failure and recover newest first`() {
        assertTrue(Core.newDocument(4, 3))
        RecoveryStore(directory).use { reader ->
            RecoveryStore(directory).use { writer ->
                repeat(5) { index ->
                    writer.checkpoint(RasterMetadata(strokeCount = index + 1), maxSnapshots = 3)
                }
                assertTrue(reader.abandoned().isEmpty())
                Core.closeDocument()
                assertFailsWith<IOException> { writer.checkpoint(maxSnapshots = 1) }
            }
            val copies = reader.abandoned()
            assertEquals(listOf(5, 4, 3), copies.map { DocumentFiles.load(it).metadata.strokeCount })
            reader.discard(copies[1])
            assertEquals(listOf(copies[0], copies[2]), reader.abandoned())
            reader.discard(copies[0])
            reader.discard(copies[2])
        }
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test
    fun singleCheckpointNeverOverwritesAnotherProjectInAnOccupiedOrReplacedSlot() {
        for (keep in listOf(1, 3)) {
            assertTrue(Core.newDocument(7, 3))
            val root = directory.resolve("keep-$keep")
            RecoveryStore(root).use { writer ->
                writer.checkpoint(maxSnapshots = keep)
                val prior = root.walkTopDown().single { it.extension == "ora" }
                val target = prior.resolveSibling("work.ora")
                val previous = prior.readBytes()
                assertTrue(Core.newDocument(20, 10))
                val other = directory.resolve("external-$keep.ora")
                DocumentFiles.save(other)
                other.copyTo(target, overwrite = true)
                Files.setLastModifiedTime(target.toPath(), FileTime.fromMillis(1000))
                assertTrue(Core.newDocument(3, 4))
                assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
                    writer.checkpoint(maxSnapshots = 1)
                }.issue)
                assertContentEquals(other.readBytes(), target.readBytes())
                if (keep > 1) assertContentEquals(previous, prior.readBytes())
                assertFalse(root.walkTopDown().any { it.extension == "tmp" })
            }
        }
    }

    @Test
    fun `reducing retention prunes only this session after successful publication`() {
        assertTrue(Core.newDocument(4, 3))
        RecoveryStore(directory).use { it.checkpoint() }
        val other = snapshots().single()
        RecoveryStore(directory).use { writer ->
            repeat(6) { writer.checkpoint(maxSnapshots = 8) }
            writer.checkpoint(maxSnapshots = 3)
            assertEquals(4, directory.walkTopDown().count { it.extension == "ora" })
            writer.clear()
        }
        assertEquals(listOf(other), directory.walkTopDown().filter { it.extension == "ora" }.toList())
    }

    @Test
    fun mixedSnapshotsShareOneLeaseAndKeepTheirPublicationOrderAcrossFormats() {
        val root = directory.resolve("mixed")
        assertTrue(Core.newDocument(20, 14))
        RecoveryStore(root).use { reader ->
            val retained = RecoveryStore(root).use { writer ->
                // Select each container explicitly so this test needs no timeline editing commands.
                for (number in 1..6) {
                    writer.checkpoint(
                        RasterMetadata(strokeCount = number), maxSnapshots = 5, animated = number % 2 == 0,
                    )
                }
                assertTrue(reader.history().isEmpty())
                val all = writer.snapshots()
                assertEquals(listOf(6, 5, 4, 3, 2), all.map { readRecoveryPreview(it)?.strokes })
                assertEquals(listOf("revp", "ora", "revp", "ora", "revp"), all.map { it.path.toFile().extension })
                assertEquals(1, all.map { it.path.parent }.distinct().size)
                writer.retainSnapshots(3)
                assertEquals(all.take(3), writer.snapshots())
                for (expired in all.drop(3)) {
                    assertFalse(Files.exists(expired.path))
                    assertFailsWith<IOException> { writer.requireSnapshot(expired) }
                }
                val latest = all.first()
                val wrongType = directory.resolve("wrong.ora")
                assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> {
                    writer.copySnapshot(latest, FileVersion.observe(wrongType))
                }.issue)
                assertFalse(wrongType.exists())
                assertFailsWith<IOException> {
                    writer.copySnapshot(latest, FileVersion.observe(root.resolve("inside.revp")))
                }
                val output = directory.resolve("latest.REVP")
                writer.copySnapshot(latest, FileVersion.observe(output))
                assertContentEquals(Files.readAllBytes(latest.path), output.readBytes())
                writer.snapshots().map { it.path }
            }
            // Force the same timestamp to exercise the cross-format sequence tie-break.
            retained.forEach { Files.setLastModifiedTime(it, FileTime.fromMillis(20_000)) }
            val offered = reader.history()
            assertEquals(retained, offered.map { it.path })
            reader.clearHistory(offered, emptyList())
            assertTrue(reader.history().isEmpty())
        }
    }

    @Test
    fun switchingSingleSlotFormatProtectsTheLastCheckpointUntilPublicationSucceeds() {
        assertTrue(Core.newDocument(7, 5))
        RecoveryStore(directory).use { writer ->
            writer.checkpoint(animated = false)
            for (animated in listOf(true, false)) {
                val before = writer.snapshots().single()
                val content = Files.readAllBytes(before.path)
                val target = before.path.resolveSibling(if (animated) "work.revp" else "work.ora").toFile()
                target.writeText("foreign file")
                assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
                    writer.checkpoint(animated = animated)
                }.issue)
                assertEquals("foreign file", target.readText())
                writer.requireSnapshot(before)
                assertContentEquals(content, Files.readAllBytes(before.path))

                assertTrue(target.delete())
                writer.checkpoint(animated = animated)
                val replacement = writer.snapshots().single()
                assertEquals(target, replacement.path.toFile())
                assertFalse(Files.exists(before.path))
                assertFailsWith<IOException> { writer.requireSnapshot(before) }
                writer.checkpoint(RasterMetadata(strokeCount = 42), animated = animated)
                val latest = writer.snapshots().single()
                assertEquals(replacement.path, latest.path)
                assertFailsWith<IOException> { writer.requireSnapshot(replacement) }
                assertEquals(42, readRecoveryPreview(latest)?.strokes)
            }
        }
    }

    @Test
    fun abandonedAnimatedDraftKeepsEveryKeyOnCopyAndCannotBeConfusedWithAStaticSnapshot() {
        val root = directory.resolve("timeline")
        assertTrue(Core.newDocument(12, 8))
        val paths = RecoveryStore(root).use { writer ->
            writer.checkpoint(animated = true)
            writer.checkpoint(maxSnapshots = 3, animated = false)
            writer.checkpoint(maxSnapshots = 3, animated = true)
            writer.snapshots().map { it.path }
        }
        val (latest, _, single) = paths
        // Exercise a genuine multi-track archive after its producer has released the session.
        writeAndroidTimeline(latest.toFile())
        writeAndroidTimeline(single.toFile(), width = 5)
        val bytes = Files.readAllBytes(latest)
        paths.forEach { Files.setLastModifiedTime(it, FileTime.fromMillis(30_000)) }
        val unrelated = latest.resolveSibling("work-1.revp").toFile().apply { writeText("unrelated") }
        RecoveryStore(root).use { reader ->
            assertEquals(latest.toFile(), reader.startupDraft()?.file)
            val rows = reader.history()
            assertEquals(paths, rows.map { it.path })
            val draft = rows.first()
            val preview = checkNotNull(readRecoveryPreview(draft))
            assertEquals(2, preview.width)
            assertTrue(preview.image != null)
            assertEquals(5, readRecoveryPreview(rows.last())?.width)
            assertFailsWith<IOException> {
                reader.copySnapshot(draft, FileVersion.observe(directory.resolve("wrong.ora")))
            }
            val exported = directory.resolve("recovered.revp")
            reader.copySnapshot(draft, FileVersion.observe(exported))
            assertContentEquals(bytes, exported.readBytes())
            assertEquals(3, archiveCodec.openRevp(exported).use {
                archiveCodec.readRevpProject(it).timeline?.tracks?.size
            })
            checkGalleryDocument(exported)
            assertEquals(12, Core.info().width)

            val restored = latest.toFile()
            val other = reader.history(restored)
            assertEquals(paths.drop(1), other.map { it.path })
            reader.clearHistory(other, emptyList(), restored)
            reader.requireOffered(restored)
            assertContentEquals(bytes, restored.readBytes())
            reader.discard(restored)
            assertFalse(restored.exists())
            assertEquals("unrelated", unrelated.readText())
            assertTrue(reader.history().isEmpty())
        }
    }

    private fun snapshots() = directory.walkTopDown().filter { it.name == "work.ora" }.toList()
}
