// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DesktopTimelapseStore
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.studio.TimelapseSettings
import com.reverie.paint.studio.TimelapseStats
import java.awt.EventQueue
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** Engine-owned capture clock. JPEG encoding and all recording files belong to the one I/O queue. */
internal class DesktopTimelapseRecorder(
    val root: File,
    private val engine: ScheduledExecutorService,
    initial: TimelapseSettings,
    private val drawing: () -> Boolean,
    private val updated: (TimelapseStats, FileError?) -> Unit,
    private val capture: (Int, Int) -> BufferedImage? = ::captureFrame,
) : AutoCloseable {
    private val io = Executors.newSingleThreadExecutor { task ->
        Thread(task, "ReveriePaint-timelapse").apply { isDaemon = true }
    }
    private val store = DesktopTimelapseStore(root)
    private var settings = initial.normalized()
    private var scheduled: ScheduledFuture<*>? = null
    private var width = 0
    private var height = 0
    private var dirty = false
    private var lastCapture: Long? = null
    private val encoding = AtomicBoolean()
    @Volatile private var generation = 0L
    @Volatile private var failedGeneration = -1L
    private val blocked get() = failedGeneration == generation
    @Volatile private var closed = false

    fun begin(version: FileVersion?) {
        reset()
        val token = generation
        enqueue { record ->
            try {
                val stats = record.begin(version)
                report(token, stats)
            } catch (e: Exception) {
                failure(token, e)
            }
        }
    }

    fun discard() {
        reset()
        val token = generation
        enqueue { record ->
            record.discard()
            report(token, record.stats())
        }
    }

    private fun reset() {
        generation++
        lastCapture = null
        dirty = false
        cancelTimer()
    }

    fun configure(options: TimelapseSettings) {
        settings = options.normalized()
        cancelTimer()
        if (!settings.enabled) dirty = false
        schedule()
    }

    fun changed(width: Int, height: Int) {
        if (!settings.enabled || blocked || closed || width <= 0 || height <= 0) return
        this.width = width
        this.height = height
        dirty = true
        schedule()
    }

    private fun cancelTimer() {
        scheduled?.cancel(false)
        scheduled = null
    }

    private fun schedule() {
        if (!dirty || blocked || closed || scheduled != null) return
        val delay = lastCapture?.let { settings.intervalMillis - (now() - it) } ?: 0L
        // Coalesce changes while a pen is down or the previous JPEG is still being written.
        scheduled = engine.schedule({
            scheduled = null
            if (!drawing() && !encoding.get()) takeFrame()
            schedule()
        }, delay.coerceAtLeast(48L), TimeUnit.MILLISECONDS)
    }

    private fun now() = System.nanoTime() / 1_000_000L

    private fun takeFrame() {
        if (!dirty || blocked || closed) return
        val token = generation
        val options = settings
        val scale = minOf(1.0, options.resolution.toDouble() / maxOf(width, height))
        val w = (width * scale).roundToInt().coerceIn(1, width)
        val h = (height * scale).roundToInt().coerceIn(1, height)
        val image = try {
            capture(w, h)
        } catch (e: Exception) {
            failure(token, e)
            null
        } catch (_: OutOfMemoryError) {
            failure(token, FileFailure(FileError.LIMIT, null))
            null
        }
        if (image == null) {
            if (!blocked) failure(token, FileFailure(FileError.TRANSFER, null))
            return
        }
        dirty = false
        lastCapture = now()
        encoding.set(true)
        enqueue { record ->
            try {
                if (generation == token && !blocked) {
                    report(token, record.append(image, options.quality, options.maxFrames))
                }
            } catch (e: Exception) {
                failure(token, e)
            } catch (_: OutOfMemoryError) {
                failure(token, FileFailure(FileError.LIMIT, null))
            } finally {
                encoding.set(false)
            }
        }
    }

    /** Explicit save and replay synchronize here. An ordinary stroke never waits for a JPEG. */
    fun flush() {
        cancelTimer()
        drain()
        if (!blocked && dirty && !drawing()) {
            takeFrame()
            drain()
        }
    }

    fun saved(version: FileVersion) {
        val token = generation
        enqueue { record ->
            if (!blocked) {
                try {
                    val stats = if (record.stats().count > 0) record.publish(version) else record.begin(version)
                    report(token, stats)
                } catch (e: Exception) {
                    failure(token, e)
                }
            }
        }
        drain()
    }

    /** Replay requests share ordering with writes. No image cache is kept here. */
    fun enqueue(task: (DesktopTimelapseStore) -> Unit): Boolean {
        if (closed) return false
        return try {
            io.execute { task(store) }
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    private fun drain() {
        if (!closed) io.submit {}.get()
    }

    private fun failure(token: Long, error: Exception) {
        if (token != generation) return
        failedGeneration = token
        val issue = (error as? FileFailure)?.issue ?: FileError.WRITE
        EventQueue.invokeLater { if (!closed && generation == token) updated(TimelapseStats(), issue) }
    }

    private fun report(token: Long, stats: DesktopTimelapseStore.Stats) {
        EventQueue.invokeLater {
            if (!closed && generation == token) updated(TimelapseStats(stats.count, stats.bytes), null)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        cancelTimer()
        io.execute { store.close() }
        io.shutdown()
        io.awaitTermination(5, TimeUnit.SECONDS)
    }
}

private fun captureFrame(width: Int, height: Int): BufferedImage? {
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val pixels = (image.raster.dataBuffer as DataBufferInt).data
    return image.takeIf { Core.captureDocument(pixels, width, height) }
}
