// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.files.DesktopTimelapseStore
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.TimelineCancelled
import com.reverie.paint.desktop.files.TimelineTask
import com.reverie.paint.desktop.files.exportTimelapse
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.thumbnail
import com.reverie.paint.studio.TimelapseExportOptions
import com.reverie.paint.studio.TimelapseStats
import com.reverie.paint.studio.home.HomeArtwork
import java.awt.EventQueue
import java.io.File

/** A canvas uses the active draft. A gallery player owns a separate read cursor on a saved project. */
internal class DesktopTimelapseViewer(
    val title: String,
    private val recorder: DesktopTimelapseRecorder,
    private val artwork: HomeArtwork?,
    private val author: String,
    private val changed: (TimelapseStats) -> Unit,
) : AutoCloseable {
    private val gallery = artwork?.let { DesktopTimelapseStore(recorder.root) }
    private var observed: FileVersion? = null // I/O thread only
    @Volatile private var closed = false
    private var task: TimelineTask? = null
    var stats by mutableStateOf(TimelapseStats())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<FileError?>(null)
        private set
    var progress by mutableStateOf<Float?>(null)
        private set

    class Replacement(val file: File, val write: () -> Unit)
    var replace by mutableStateOf<Replacement?>(null)
        private set

    fun open() = operate(FileError.DAMAGED) { store ->
        if (artwork != null) {
            val current = FileVersion.observe(File(artwork.key))
            if (!current.hasData || (artwork.fileSize > 0 && current.sizeBytes != artwork.fileSize) ||
                (artwork.modified > 0 && current.modifiedMillis != artwork.modified)
            ) fail(FileError.CHANGED)
            store.begin(current)
            observed = current
        }
    }

    /** The shared player coalesces slider input and drops outdated reads. Always complete a live request. */
    fun read(index: Int, deliver: (ImageBitmap?) -> Unit) {
        if (closed || busy || index !in 0 until stats.count) return deliver(null)
        if (!recorder.enqueue { active ->
                if (!closed) {
                    val image = try {
                        (gallery ?: active).read(index).thumbnail(PREVIEW_EDGE).toComposeImageBitmap()
                    } catch (_: Exception) {
                        null
                    } catch (_: OutOfMemoryError) {
                        null
                    }
                    post { deliver(image) }
                }
            }
        ) deliver(null)
    }

    fun compact() = operate { it.compress(persist = true) }

    fun clear() = operate { it.clear(persist = true) }

    fun requestExport(target: FileVersion, options: TimelapseExportOptions) {
        if (closed || busy || replace != null || !options.valid(stats.count)) return
        val file = target.path.toFile()
        if (!file.extension.equals(options.format.name, ignoreCase = true)) {
            error = FileError.EXTENSION
            return
        }
        if (target.exists) replace = Replacement(file) { export(target, options) } else export(target, options)
    }

    fun finishReplace(confirm: Boolean) {
        val pending = replace ?: return
        replace = null
        if (confirm && !closed && !busy) pending.write()
    }

    private fun export(target: FileVersion, options: TimelapseExportOptions) {
        val job = TimelineTask(stopRequested = { closed }) { done, count ->
            post { if (task != null) progress = done.toFloat() / count }
        }
        task = job
        progress = 0f
        operate { store -> exportTimelapse(store, target, options, author, job) }
    }

    fun cancel() {
        task?.cancel()
    }

    private fun operate(
        fallback: FileError = FileError.WRITE, block: (DesktopTimelapseStore) -> Unit,
    ) {
        if (closed || busy) return
        busy = true
        error = null
        val queued = recorder.enqueue { active ->
            if (closed) return@enqueue
            val store = gallery ?: active
            val issue = try {
                observed?.checkCurrent()
                block(store)
                null
            } catch (failure: FileFailure) {
                failure.issue.takeUnless { failure.cause is TimelineCancelled }
            } catch (_: TimelineCancelled) {
                null
            } catch (_: Exception) {
                fallback
            } catch (_: OutOfMemoryError) {
                FileError.LIMIT
            }
            val snapshot = store.stats()
            post {
                stats = TimelapseStats(snapshot.count, snapshot.bytes)
                if (gallery == null) changed(stats)
                finish(issue)
            }
        }
        if (!queued) finish(FileError.CHANGED)
    }

    private fun finish(issue: FileError?) {
        task = null
        progress = null
        busy = false
        error = issue
    }

    private fun post(action: () -> Unit) = EventQueue.invokeLater {
        if (!closed) action()
    }

    override fun close() {
        if (closed) return
        closed = true
        cancel()
        replace = null
        if (gallery != null) recorder.enqueue { gallery.close() }
    }

    private companion object {
        const val PREVIEW_EDGE = 960
    }
}
