// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.TimelineCancelled
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.home.ArtworkBackupActions
import com.reverie.paint.studio.home.ArtworkBackupDialog
import com.reverie.paint.studio.home.ArtworkBackupStep
import com.reverie.paint.studio.resources.*
import java.util.concurrent.CancellationException
import java.util.concurrent.Executor
import kotlin.test.*

class DesktopArtworkBackupWorkerTest {
    private val engine = ArrayDeque<Runnable>()
    private val ui = ArrayDeque<() -> Unit>()
    private val actions = ArtworkBackupActions { fail("Unexpected file picker") }
    private val state = StudioState()
    private var available = true
    private val worker = DesktopArtworkBackupWorker(
        state, Executor { engine.addLast(it) }, { ui.addLast(it) }, { available },
    )

    @Test fun aCancelledInspectionCannotOpenTheNextPickerOrStartAnotherTransfer() {
        val document = state.document
        var opened = false
        worker.run(actions, ArtworkBackupStep.Inspect, { task ->
            task.report(1, 2)
            true
        }) { opened = true }
        val progress = assertIs<ArtworkBackupDialog.Progress>(actions.dialog)
        assertTrue(state.busy)
        worker.run(actions, ArtworkBackupStep.Extract, { true }) { fail() }
        assertEquals(1, engine.size)
        engine.removeFirst().run()
        assertNull(progress.fraction)
        ui.removeFirst().invoke()
        assertEquals(.5f, progress.fraction)
        actions.dismiss()
        actions.dismiss()
        assertTrue(progress.cancelling)
        assertTrue(state.busy)
        ui.removeFirst().invoke()
        assertFalse(state.busy)
        assertNull(actions.dialog)
        assertFalse(opened)
        assertSame(document, state.document)
    }

    @Test fun queuedAndWrappedCancellationsReturnToSettingsWithoutAnError() {
        worker.run<Unit>(actions, ArtworkBackupStep.Export, { fail("Cancelled task must not start") }) { fail() }
        worker.cancel()
        engine.removeFirst().run()
        ui.removeFirst().invoke()
        assertFalse(state.busy)
        assertNull(actions.dialog)

        for (reason in listOf(TimelineCancelled(), CancellationException())) {
            worker.run<Unit>(actions, ArtworkBackupStep.Extract, {
                throw FileFailure(FileError.WRITE, FileFailure(FileError.DAMAGED, reason))
            }) { fail() }
            engine.removeFirst().run()
            ui.removeFirst().invoke()
            assertFalse(state.busy)
            assertNull(actions.dialog)
        }
    }

    @Test fun aLateCancelCannotHideTheDestinationAfterSuccessfulPublication() {
        var saved: String? = null
        worker.run(actions, ArtworkBackupStep.Export, { "new.revpbak" }) { saved = it }
        engine.removeFirst().run()
        actions.dismiss()
        ui.removeFirst().invoke()
        assertFalse(state.busy)
        assertEquals("new.revpbak", saved)
    }

    @Test fun decoderMemoryExhaustionReleasesTheDocumentAndAllowsAnotherBackup() {
        worker.run<Unit>(actions, ArtworkBackupStep.Inspect, { throw OutOfMemoryError() }) { fail() }
        engine.removeFirst().run()
        ui.removeFirst().invoke()
        assertFalse(state.busy)
        assertEquals(Res.string.artwork_backup_too_large, assertIs<ArtworkBackupDialog.Failure>(actions.dialog).message)
        actions.dismiss()
        var done = false
        worker.run(actions, ArtworkBackupStep.Inspect, { true }) { done = it }
        engine.removeFirst().run()
        ui.removeFirst().invoke()
        assertTrue(done)
        assertFalse(state.busy)
    }

    @Test fun aBusyDocumentBlocksTheJobAndFailuresHaveSpecificLocalMessages() {
        available = false
        worker.run(actions, ArtworkBackupStep.Inspect, { true }) { fail() }
        assertTrue(engine.isEmpty())
        assertNull(actions.dialog)
        available = true
        for ((error, message) in listOf(
            FileError.WRITE to Res.string.artwork_backup_write_error,
            FileError.LIMIT to Res.string.artwork_backup_too_large,
            FileError.DAMAGED to Res.string.artwork_backup_invalid,
            FileError.CHANGED to Res.string.artwork_backup_changed,
        )) {
            worker.run<Unit>(actions, ArtworkBackupStep.Extract, { throw FileFailure(error, null) }) { fail() }
            engine.removeFirst().run()
            ui.removeFirst().invoke()
            assertFalse(state.busy)
            assertEquals(message, assertIs<ArtworkBackupDialog.Failure>(actions.dialog).message)
            actions.dismiss()
            assertNull(actions.dialog)
        }
    }
}
