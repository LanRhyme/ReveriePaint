// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.snapshots.Snapshot
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StudioState
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

class DesktopBrushAutosaveTest {
    private val root = createTempDirectory("workbench-").toFile()
    private val prefs = DesktopPreferences(root)
    private val state = StudioState()
    private val first = RasterSurface(texture = true, pattern = "paper.png")
    private val second = first.copy(masking = true, maskTip = "mask.png")

    @AfterTest fun cleanUp() {
        root.deleteRecursively()
    }

    private fun capture() = prefs.captureBrush(state)

    private fun change(value: RasterSurface) {
        state.rasterSurface = value
        Snapshot.sendApplyNotifications()
    }

    @Test fun changesAreGroupedAndBackCapturesLastEditBeforeTheNextFrame() = runBlocking {
        val records = Channel<RasterSurface>(Channel.UNLIMITED)
        val saver = DesktopBrushAutosave(this, ::capture, { records.trySend(it.rasterSurface) }, { fail() })
        try {
            saver.enter()
            change(first)
            change(second)
            assertEquals(second, withTimeout(5000) { records.receive() })
            state.rasterSurface = first
            saver.leave()
            assertEquals(first, withTimeout(5000) { records.receive() })
            change(RasterSurface())
            saver.saveOnClose {}
            assertTrue(records.tryReceive().isFailure)
        } finally {
            saver.leave()
        }
    }

    @Test fun eraserOnlyEditsTriggerAutosaveAndBackCapturesTheLastReplacement() = runBlocking {
        val records = Channel<DesktopBrushSnapshot>(Channel.UNLIMITED)
        val saver = DesktopBrushAutosave(this, ::capture, { records.trySend(it) }, { fail() })
        try {
            state.rasterSurface = first
            saver.enter()
            state.eraser.presetId = "eraser.kpp"
            Snapshot.sendApplyNotifications()
            assertEquals("eraser.kpp", withTimeout(5000) { records.receive() }.eraser.presetId)
            state.eraser.presetId = ""
            state.eraser.surface = second
            saver.leave()
            val last = withTimeout(5000) { records.receive() }
            assertEquals("", last.eraser.presetId)
            assertEquals(second, last.eraser.surface)
            assertEquals(first, last.rasterSurface)
        } finally {
            saver.leave()
        }
    }

    @Test fun restoringTheInitialBrushWinsEvenWhenAnEarlierWriteIsInProgress() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val writes = Channel<RasterSurface>(Channel.UNLIMITED)
        val saver = DesktopBrushAutosave(this, ::capture, {
            if (it.rasterSurface == first) {
                started.complete(Unit)
                check(release.await(5, TimeUnit.SECONDS))
            }
            writes.trySend(it.rasterSurface)
        }, { fail() })
        try {
            saver.enter()
            change(first)
            withTimeout(5000) { started.await() }
            change(RasterSurface())
            saver.leave()
            release.countDown()
            assertEquals(first, withTimeout(5000) { writes.receive() })
            assertEquals(RasterSurface(), withTimeout(5000) { writes.receive() })
        } finally {
            release.countDown()
            saver.leave()
        }
    }

    @Test fun finalSaveCancelsDelayedChangesAndACanceledCloseRestartsObservation() = runBlocking {
        val errors = CompletableDeferred<Unit>()
        val writes = Channel<RasterSurface>(Channel.UNLIMITED)
        val saver = DesktopBrushAutosave(this, ::capture, {
            if (it.rasterSurface == second) throw IOException()
            writes.trySend(it.rasterSurface)
        }, { errors.complete(Unit) })
        try {
            saver.enter()
            change(first)
            yield()
            assertFailsWith<IOException> { saver.saveOnClose { throw IOException() } }
            change(second)
            withTimeout(5000) { errors.await() }
            change(first)
            assertEquals(first, withTimeout(5000) { writes.receive() })
            saver.saveOnClose { writes.trySend(RasterSurface()) }
            assertEquals(RasterSurface(), withTimeout(5000) { writes.receive() })
            assertTrue(writes.tryReceive().isFailure)
        } finally {
            saver.leave()
        }
    }
}
