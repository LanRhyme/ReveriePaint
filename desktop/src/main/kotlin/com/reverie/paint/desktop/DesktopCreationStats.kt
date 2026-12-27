// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.desktop.files.readRecentPreview
import com.reverie.paint.model.CreationStatistics
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.studio.home.HomeArtwork
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Only completed actions and clock deltas enter this queue. No file or calendar access on the engine thread. */
internal class DesktopCreationStats(
    directory: File,
    previousGallery: List<File>,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Snapshot(val summary: CreationStatsSummary = CreationStatsSummary(), val saved: Boolean = true)

    private val file = directory.resolve("creation_stats.json")
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val work = CoroutineScope(io)
    private var root = JSONObject()
    private var dirty = false
    private var unreadable = false

    init {
        val started = now()
        work.launch {
            try {
                if (!Files.notExists(file.toPath())) {
                    val bytes = file.inputStream().use { it.readNBytes(MAX_BYTES + 1) }
                    require(bytes.size <= MAX_BYTES)
                    val stored = JSONObject(bytes.toString(Charsets.UTF_8))
                    require(stored.optBoolean("backfilled", false))
                    root = stored
                } else {
                    // Only existing gallery entries are eligible. Newly saved projects already report deltas.
                    root.put("backfilled", true)
                    for (project in previousGallery.distinct()) {
                        val modified = project.lastModified()
                        if (modified !in 1L..started || !project.isFile) continue
                        val preview = readRecentPreview(project, metadataOnly = true) ?: continue
                        CreationStatistics.addActivity(root, day(modified), preview.strokes, preview.seconds, 1)
                        dirty = true
                    }
                }
            } catch (_: Exception) {
                // Preserve corrupt, newer or inaccessible history until the user explicitly requests a reset.
                unreadable = true
            }
        }
    }

    private fun day(time: Long): String =
        Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    private fun update(change: (JSONObject) -> Unit) {
        work.launch {
            change(root)
            dirty = true
        }
    }

    fun recordCanvas() {
        val time = now()
        update { CreationStatistics.addActivity(it, day(time), canvases = 1) }
    }

    fun recordSession(time: Long, strokes: Int = 0, seconds: Long = 0) {
        if (strokes <= 0 && seconds <= 0) return
        update { CreationStatistics.addActivity(it, day(time), strokes, seconds) }
    }

    fun recordBrush(name: String) {
        if (name.isNotBlank()) update { CreationStatistics.addBrush(it, name) }
    }

    fun recordExport() = update {
        it.put(EXPORTS, it.optInt(EXPORTS, 0).coerceIn(0, Int.MAX_VALUE - 1) + 1)
    }

    private fun write(contents: JSONObject): Boolean = try {
        val bytes = contents.toString().toByteArray()
        require(bytes.size <= MAX_BYTES)
        Files.createDirectories(file.parentFile.toPath())
        atomicWrite(file) { it.write(bytes) }
        true
    } catch (_: Exception) {
        false
    }

    private fun persist(): Boolean {
        if (unreadable) return false
        if (dirty) dirty = !write(root)
        return !dirty
    }

    fun flush() {
        work.launch { persist() }
    }

    /** Only used on the serial engine worker as the process shuts down. */
    fun finish() {
        runBlocking(io) { persist() }
    }

    suspend fun snapshot(artworks: List<HomeArtwork> = emptyList()): Snapshot = withContext(io) {
        Snapshot(
            CreationStatistics.summary(
                root, day(now()), artworks.map { it.width to it.height }, exports = root.optInt(EXPORTS, 0),
            ),
            saved = persist(),
        )
    }

    /** Keep the lifetime export counter, like Android. Publish cleared activity only after a successful write. */
    suspend fun reset(): Boolean = withContext(io) {
        val next = JSONObject().put("backfilled", true).put(EXPORTS, root.optInt(EXPORTS, 0))
        if (!write(next)) return@withContext false
        root = next
        dirty = false
        unreadable = false
        true
    }

    private companion object {
        const val MAX_BYTES = 4 * 1024 * 1024
        const val EXPORTS = "export_count"
    }
}
