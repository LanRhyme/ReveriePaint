// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.studio.TimelapseSettings
import com.reverie.paint.studio.TimelapseStats
import java.awt.EventQueue
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopTimelapseRecorderTest {
    private val folder = createTempDirectory("timelapse-clock-").toFile()
    private val root = File(folder, "recordings")
    private val engine = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    private val settings = TimelapseSettings(true, 5000L, resolution = 720)
    private var penDown = false
    private var refused = false
    private val updates = mutableListOf<Pair<TimelapseStats, FileError?>>()
    private val captured = mutableListOf<Pair<Int, Int>>()
    private val sampled = CountDownLatch(1)
    private val recorder = DesktopTimelapseRecorder(
        root, engine, settings, drawing = { penDown },
        updated = { stats, error ->
            check(EventQueue.isDispatchThread())
            updates.add(stats to error)
        },
        capture = { width, height ->
            captured.add(width to height)
            sampled.countDown()
            if (refused) null else BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        },
    )

    private fun work(block: DesktopTimelapseRecorder.() -> Unit) {
        engine.submit { recorder.block() }.get(10, TimeUnit.SECONDS)
        EventQueue.invokeAndWait {}
    }

    @AfterTest fun stop() {
        work { close() }
        engine.shutdownNow()
        folder.deleteRecursively()
    }

    @Test fun smallStrokesAreCoalescedAndTheLastPendingCaptureFlushesOnceBeforeSave() {
        work {
            begin(null)
            repeat(8) { changed(90, 61) }
        }
        assertTrue(sampled.await(5, TimeUnit.SECONDS))
        work {
            changed(1800, 1000)
            changed(3600, 2000)
            flush()
            flush()
        }
        assertEquals(listOf(90 to 61, 720 to 400), captured)
        assertEquals(2, updates.last().first.count)
        assertTrue(updates.last().first.bytes > 0)
    }

    @Test fun penDownIsNeverCapturedAndDisablingCancelsOutstandingWork() {
        work {
            begin(null)
            penDown = true
            changed(60, 90)
            flush()
            penDown = false
            configure(settings.copy(enabled = false))
            changed(50, 70)
            flush()
        }
        assertTrue(captured.isEmpty())
        assertFalse(root.exists())
        work {
            configure(settings)
            changed(1, 3840)
            flush()
        }
        assertEquals(listOf(1 to 720), captured)
    }

    @Test fun failedCaptureStopsUntilASeparateDocumentBeginsAndDoesNotRetryForever() {
        work {
            begin(null)
            refused = true
            changed(24, 24)
            flush()
            changed(28, 29)
            flush()
        }
        assertEquals(listOf(24 to 24), captured)
        assertEquals(FileError.TRANSFER, updates.last().second)
        assertTrue(engine.queue.isEmpty())
        work {
            refused = false
            begin(null)
            changed(13, 20)
            flush()
        }
        assertNull(updates.last().second)
        assertEquals(1, updates.last().first.count)
        assertEquals(13 to 20, captured.last())
    }

    @Test fun aDamagedLocationNeverFailsTheProjectSaveAndOpeningAgainCanRecover() {
        root.writeText("unrelated data")
        val version = FileVersion.observe(File(folder, "sample.ora").apply { writeText("saved") })
        work {
            begin(null)
            changed(17, 17)
            flush()
            saved(version)
        }
        assertNotNull(updates.last().second)
        assertEquals("unrelated data", root.readText())
        assertTrue(root.renameTo(File(folder, "kept.txt")))
        work {
            begin(version)
            changed(20, 28)
            flush()
            saved(version)
        }
        assertEquals(1, updates.last().first.count)
        assertNull(updates.last().second)
    }

    @Test fun closeAndDiscardCancelPendingRecordingAndIgnoreLaterRequests() {
        work {
            begin(null)
            changed(19, 24)
            discard()
            flush()
        }
        assertEquals(TimelapseStats(), updates.last().first)
        assertTrue(captured.isEmpty())
        work { close() }
        assertFalse(recorder.enqueue { fail("No work after disposal") })
        assertFalse(root.exists())
    }
}
