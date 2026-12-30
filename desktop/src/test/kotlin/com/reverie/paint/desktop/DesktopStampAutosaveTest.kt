// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.snapshots.Snapshot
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
