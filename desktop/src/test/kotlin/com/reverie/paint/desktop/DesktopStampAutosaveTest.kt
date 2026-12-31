// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.snapshots.Snapshot
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.chooseStamp
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class DesktopStampAutosaveTest {
    private val home = createTempDirectory("workbench-tips-").toFile()
    private val file = home.resolve("tips.dat")
    private val prefs = DesktopPreferences(home)
    private val state = open(prefs)
    private val mask = byteArrayOf(0, 0x7f, -1)
    private val preset = StampPreset(36f, .95f, .8f, .2f, 1f, .3f)

    private fun open(profile: DesktopPreferences = DesktopPreferences(home)) = StudioState().also(profile::restore)

    private fun batch(vararg names: String) = StampImport.prepareBrushes(names.map {
        StampSource(ImportedTip(it, 3, 1, mask, .35f, 25f), preset)
    })

    @BeforeTest fun install() {
        val tips = state.stamps
        assertNotNull(prefs.stampStore.commitImport(tips.items, batch("A", "B"))).invoke(tips)
        state.chooseStamp(tips.selectedId)
        prefs.save(state)
    }

    @AfterTest fun cleanup() { home.deleteRecursively() }

    private fun StudioState.edit(index: Int, change: (StudioStamp) -> StudioStamp) {
        val entries = stamps.items.mapIndexed { i, tip -> if (i == index) change(tip) else tip }
        stamps.restore(entries, stamps.selectedId)
    }

    @Test fun editingOnlyPressureAndScatterAutosavesAndRevertingRestoresTheOriginalSettings() = runBlocking {
        val saved = Channel<Unit>(Channel.UNLIMITED)
        val saver = DesktopBrushAutosave(this, { prefs.captureBrush(state) }, {
            prefs.saveBrush(it)
            saved.trySend(Unit)
        }, { fail("Unexpected save failure") })
        val initial = state.stamps.items
        val varied = preset.copy(sizeMinimum = .42f, variation = StampVariation(
            followDirection = true, scatterCount = 6, sizeJitter = .13f,
        ))
        try {
            saver.enter()
            state.edit(0) { it.copy(preset = varied, scatter = .87f, scatterBothAxes = false) }
            Snapshot.sendApplyNotifications()
            withTimeout(5000) { saved.receive() }
            val next = DesktopPreferences(home)
            val tip = assertNotNull(open(next).stamps.current)
            assertEquals(varied, tip.preset)
            assertEquals(.87f, tip.scatter)
            assertFalse(tip.scatterBothAxes)
            assertContentEquals(mask, next.stampStore.mask(tip.id))
            assertSame(initial.first().preview, state.stamps.current?.preview)

            state.stamps.restore(initial, initial.first().id)
            saver.leave()
            withTimeout(5000) { saved.receive() }
            val restored = assertNotNull(open().stamps.current)
            assertEquals(preset, restored.preset)
            assertEquals(0f, restored.scatter)
            assertTrue(restored.scatterBothAxes)
        } finally {
            saver.saveOnClose {}
        }
    }

    @Test fun snapshotKeepsAllEditedTipsAndCannotOverwriteAnImportAwaitingPublication() {
        state.edit(0) { it.copy(spacing = .64f, angle = -45f) }
        state.edit(1) { it.copy(scatter = .36f) }
        val captured = prefs.captureBrush(state)
        state.edit(0) { it.copy(spacing = .81f, angle = 87f) }
        prefs.saveBrush(captured)
        val saved = open().stamps.items
        assertEquals(.64f, saved.first().spacing)
        assertEquals(-45f, saved.first().angle)
        assertEquals(.36f, saved.last().scatter)

        val publish = assertNotNull(prefs.stampStore.commitImport(state.stamps.items, batch("C")))
        val committed = file.readBytes()
        prefs.saveBrush(captured)
        assertContentEquals(committed, file.readBytes())
        publish(state.stamps)
        state.chooseStamp(state.stamps.selectedId)
        prefs.saveBrush(prefs.captureBrush(state))
        prefs.saveBrush(captured)
        val after = open().stamps
        assertEquals(listOf("A", "B", "C"), after.items.map { it.name })
        assertEquals("C", after.current?.name)
        assertEquals(.81f, after.items.first().spacing)
        assertEquals(87f, after.items.first().angle)
    }

    @Test fun independentWindowsKeepBothEditsAndAConflictWaitsForTheFullMerge() {
        val other = DesktopPreferences(home)
        val right = open(other)
        state.edit(0) { it.copy(scatter = .25f) }
        right.edit(1) { it.copy(scatter = .75f) }
        prefs.saveBrush(prefs.captureBrush(state))
        other.saveBrush(other.captureBrush(right))
        val unchanged = file.readBytes()
        assertEquals(listOf(.25f, .75f), open().stamps.items.map { it.scatter })

        right.edit(0) { it.copy(scatter = .64f) }
        assertFailsWith<IOException> { other.saveBrush(other.captureBrush(right)) }
        assertContentEquals(unchanged, file.readBytes())
        other.save(right)
        val merged = open().stamps
        assertEquals(listOf("A" to .25f, "A" to .64f, "B" to .75f), merged.items.map { it.name to it.scatter })
        assertEquals(3, merged.items.map { it.id }.distinct().size)
        assertEquals(.64f, merged.current?.scatter)
    }

    @Test fun deletionInAnotherWindowWaitsForTheFullMergeWithoutResurrectingAnUneditedBrush() {
        val other = DesktopPreferences(home)
        val right = open(other)
        right.stamps.restore(emptyList(), null)
        other.stampStore.save(right.stamps)
        val disk = file.readBytes()
        state.edit(0) { it.copy(scatter = .57f) }
        assertFailsWith<IOException> { prefs.saveBrush(prefs.captureBrush(state)) }
        assertContentEquals(disk, file.readBytes())
        prefs.save(state)
        val restored = open().stamps
        assertEquals("A", restored.items.single().name)
        assertEquals(.57f, restored.current?.scatter)
    }

    @Test fun confirmedRemovalCommitsBeforePublicationAndStaleAutosavesCannotResurrectTips() {
        val tips = state.stamps
        val store = prefs.stampStore
        val selected = assertNotNull(tips.selectedId)
        val removed = tips.items.last()
        state.edit(0) { it.copy(scatter = .28f) }
        val snapshot = prefs.captureBrush(state)
        val publish = store.commitRemoval(tips.items, setOf(removed.id), selected)
        assertEquals(2, tips.items.size)
        assertContentEquals(mask, store.mask(removed.id))
        prefs.saveBrush(snapshot)
        assertEquals(selected, open().stamps.items.single().id)
        publish(tips)
        assertNull(store.mask(removed.id))
        assertContentEquals(mask, store.mask(selected))
        assertEquals(.28f, tips.current?.scatter)
        assertEquals(selected, tips.selectedId)
        prefs.saveBrush(snapshot)
        assertEquals(.28f, open().stamps.items.single().scatter)
    }

    @Test fun removingTheActiveTipAndItsNamesakeKeepsConcurrentAdditionsAndReleasesSlots() {
        val store = prefs.stampStore
        val tips = state.stamps
        val remove = tips.items.mapTo(mutableSetOf()) { it.id }
        state.edit(1) { it.copy(name = "A") }
        val other = DesktopPreferences(home)
        val remote = open(other).stamps
        val extra = batch("A")
        assertNotNull(other.stampStore.commitImport(remote.items, extra)).invoke(remote)
        store.commitRemoval(tips.items, remove, tips.selectedId).invoke(tips)
        assertNull(tips.current)
        assertEquals(extra.entries.single().id, tips.items.single().id)
        for (id in remove) assertNull(store.mask(id))
        assertEquals(tips.items.single().id, open().stamps.items.single().id)
        val replacement = batch("Replacement")
        assertNotNull(store.commitImport(tips.items, replacement)).invoke(tips)
        assertEquals("Replacement", tips.current?.name)
    }

    @Test fun aChangedTipOrAnUnavailableLockCannotPartiallyDeleteTheRest() {
        val store = prefs.stampStore
        val tips = state.stamps
        val all = tips.items.mapTo(mutableSetOf()) { it.id }
        fun remove() = store.commitRemoval(tips.items, all, tips.selectedId)
        val initial = file.readBytes()
        withLibraryLock(home.resolve("tips.lock")) {
            assertFailsWith<IOException> { remove() }
        }
        assertContentEquals(initial, file.readBytes())
        val other = DesktopPreferences(home)
        val right = open(other)
        right.edit(1) { it.copy(angle = 78f) }
        other.saveBrush(other.captureBrush(right))
        val disk = file.readBytes()
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> { remove() }.issue)
        assertContentEquals(disk, file.readBytes())
        assertEquals(2, tips.items.size)
        assertEquals(78f, open().stamps.items.last().angle)
        for (id in all) assertContentEquals(mask, store.mask(id))
    }

    @Test fun removingAllLeavesAReadableEmptyLibraryAndNeverAcceptsUnknownIds() {
        val tips = state.stamps
        val store = prefs.stampStore
        val all = tips.items.mapTo(mutableSetOf()) { it.id }
        val disk = file.readBytes()
        for (invalid in listOf(emptySet(), all + "other")) {
            assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
                store.commitRemoval(tips.items, invalid, tips.selectedId)
            }.issue)
            assertContentEquals(disk, file.readBytes())
        }
        store.commitRemoval(tips.items, all, tips.selectedId).invoke(tips)
        assertNull(tips.current)
        assertTrue(tips.items.isEmpty())
        assertTrue(open().stamps.items.isEmpty())
        val next = DesktopPreferences(home)
        val restored = open(next).stamps
        assertNotNull(next.stampStore.commitImport(restored.items, batch("Again"))).invoke(restored)
        assertEquals("Again", open().stamps.items.single().name)
    }

    @Test fun damagedLibraryCannotBeReplacedByAQueuedEdit() {
        val previous = file.readBytes()
        val corrupt = previous.copyOf(previous.size - 1)
        file.writeBytes(corrupt)
        state.edit(0) { it.copy(scatter = .44f) }
        val snapshot = prefs.captureBrush(state)
        assertFailsWith<IOException> { prefs.saveBrush(snapshot) }
        assertContentEquals(corrupt, file.readBytes())
        file.writeBytes(previous)
        prefs.saveBrush(snapshot)
        assertEquals(.44f, open().stamps.current?.scatter)
    }

    @Test fun unchangedTipsNeedNoLockAndABusyWriterCanBeRetried() {
        val original = file.readBytes()
        withLibraryLock(home.resolve("tips.lock")) {
            state.brushOpacity = .55f
            prefs.saveBrush(prefs.captureBrush(state))
            assertEquals(.55f, open().brushOpacity)
            state.edit(1) { it.copy(scatter = .64f) }
            assertFailsWith<IOException> { prefs.saveBrush(prefs.captureBrush(state)) }
            assertContentEquals(original, file.readBytes())
        }
        prefs.saveBrush(prefs.captureBrush(state))
        assertEquals(.64f, open().stamps.items.last().scatter)
    }
}
