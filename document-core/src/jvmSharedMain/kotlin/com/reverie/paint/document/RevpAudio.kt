// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AudioClip
import java.nio.charset.CharacterCodingException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** No stream or archive handle escapes the manifest reader. Only load media for a verified timeline. */
internal class RevpAudio(
    private val zip: ZipFile, private val names: List<String>, private val table: ByteArray?,
) {
    init {
        if (names.size > MAX_AUDIO_CLIPS) fail(ProjectIssue.LIMIT)
        names.forEach(::checkAudioName)
        valid(names.map { it.lowercase() }.distinct().size == names.size)
    }

    fun read(fps: Int, desktop: Boolean): List<RasterAudioClip> {
        val clips = if (table == null) {
            // Early Android archives carried only the encoded media. Do not invent a new timing
            // table for a desktop overwrite target that lost its position and trimming data.
            valid(!desktop)
            AnimationAudioClips.reconcile(emptyList(), names, fps)
        } else readClips(table, desktop)
        valid(clips.size == names.size && clips.map { it.name }.toSet() == names.toSet())
        clips.forEach { it.checkFields() }

        // Charge every declared source before inflating the first. Legitimate silent PCM can
        // compress very well. Bound both sizes and verify the actual stream length and CRC.
        var total = 0L
        for (name in names) {
            val entry = zip.getEntry("assets/$name") ?: fail(ProjectIssue.DAMAGED)
            valid(!entry.isDirectory && (entry.method == ZipEntry.STORED || entry.method == ZipEntry.DEFLATED))
            if (entry.size !in 1L..MAX_AUDIO_SOURCE_BYTES.toLong() ||
                entry.compressedSize !in 1L..(entry.size + 1024 * 1024)
            ) fail(ProjectIssue.LIMIT)
            total += entry.size
            if (total > MAX_AUDIO_BYTES) fail(ProjectIssue.LIMIT)
        }
        val unique = mutableMapOf<RasterAudioSource, RasterAudioSource>()
        return clips.map { clip ->
            val source = RasterAudioSource.takeOwnership(zip.readEntry("assets/" + clip.name, MAX_AUDIO_SOURCE_BYTES))
            supported(source.matches(clip.name))
            RasterAudioClip(clip, unique.getOrPut(source) { source })
        }
    }
}

/** Android's tolerant decoder skips malformed rows and clamps edits. An archive reader must not. */
private fun readClips(bytes: ByteArray, desktop: Boolean): List<AudioClip> {
    val text = try {
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (_: CharacterCodingException) {
        fail(ProjectIssue.DAMAGED)
    }
    if (text == "\n") return emptyList()
    val rows = text.split('\n', limit = MAX_AUDIO_CLIPS + 1)
    if (rows.size > MAX_AUDIO_CLIPS) fail(ProjectIssue.LIMIT)
    return rows.map { line ->
        val fields = line.split('\t', limit = 8)
        valid(fields.size == 7 || !desktop && fields.size == 3)
        val start = fields[1].assetInt()
        val duration = fields[2].assetInt(1)
        if (fields.size == 3) return@map AudioClip(fields[0], start, duration)
        valid(fields[5] == "0" || fields[5] == "1")
        AudioClip(
            fields[0], start, duration, fields[3].assetInt(1), fields[4].assetInt(),
            fields[5] == "1", assetFloat(fields[6]),
        )
    }
}

internal fun ZipOutputStream.writeAudioSources(audio: List<RasterAudioClip>) {
    if (audio.isEmpty()) return
    val buffer = ByteArray(64 * 1024)
    for ((clip, source) in audio) {
        putNextEntry(ZipEntry("assets/" + clip.name))
        var offset = 0
        while (offset < source.size) {
            val count = minOf(buffer.size, source.size - offset)
            source.copyTo(buffer, offset, count)
            write(buffer, 0, count)
            offset += count
        }
        closeEntry()
    }
}
