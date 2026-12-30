// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.MAX_AUDIO_BYTES
import com.reverie.paint.document.MAX_AUDIO_CLIPS
import com.reverie.paint.document.MAX_AUDIO_SOURCE_BYTES
import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.document.RasterAudioSource
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.validAudio
import com.reverie.paint.model.AudioClip

internal data class TimelineAudioImport(val asset: RasterAudioClip, val decoded: DecodedTimelineAudio)

/** Validate and measure the entire new source before committing anything to the document. */
internal fun readTimelineRecording(
    file: FileVersion, timeline: RasterTimeline, task: TimelineTask,
    cached: Map<RasterAudioSource, DecodedTimelineAudio> = emptyMap(),
): TimelineAudioImport = fileIO(FileError.DAMAGED) {
    val original = file.path.toFile()
    val extension = original.extension.lowercase()
    if (extension !in timelineAudioExtensions) fail(FileError.EXTENSION)
    val prior = timeline.audio
    if (prior.size >= MAX_AUDIO_CLIPS) fail(FileError.LIMIT)
    val remaining = MAX_AUDIO_BYTES - prior.sumOf { it.source.size }
    task.report(0, 3)
    val source = RasterAudioSource(file.readTimelineAsset(minOf(remaining, MAX_AUDIO_SOURCE_BYTES)))
    task.report(1, 3)
    val pcm = cached[source] ?: decodeTimelineAudio(source, checkActive = task::checkActive)
    task.report(2, 3)
    val duration = pcm.durationFrames(timeline.fps)
    if (duration <= 0) fail(FileError.DAMAGED)
    // Android places new clips at frame zero. The name is an asset key, never a local path.
    // Keep safe filenames, falling back to a unique portable name for duplicates or reserved keys.
    val names = sequence {
        yield(original.name)
        for (index in 1..MAX_AUDIO_CLIPS) yield("audio_${index}.$extension")
    }
    val asset = names.map { RasterAudioClip(AudioClip(it, 0, duration), source) }
        .firstOrNull { (prior + it).validAudio() } ?: fail(FileError.DAMAGED)
    file.checkCurrent()
    task.report(3, 3)
    TimelineAudioImport(asset, pcm)
}
