// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.document.MAX_AUDIO_CLIPS
import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.document.RasterAudioSource
import com.reverie.paint.document.validAudio
import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AudioClip
import java.lang.ref.WeakReference
import java.util.Collections

/** Confined to the engine thread. Native history owns the authoritative assets, including after an undo. */
internal class TimelineAudioBridge(
    private val readManifest: (Long) -> String?,
    private val readSource: (Long, Int) -> ByteArray?,
) {
    // Retain no project bytes after closing. Seeking and painting reuse the immutable
    // list already held by the session and never send media through JNI.
    private val snapshots = LinkedHashMap<Long, WeakReference<List<RasterAudioClip>>>()

    fun remember(stamp: Long, clips: List<RasterAudioClip>) {
        if (clips.isEmpty()) return
        snapshots[stamp] = WeakReference(clips)
        if (snapshots.size > 64) snapshots.remove(snapshots.keys.first())
    }

    fun read(stamp: Long): List<RasterAudioClip> {
        if (stamp == 0L) return emptyList()
        snapshots[stamp]?.get()?.let { return it }
        val metadata = AnimationAudioClips.decode(checkNotNull(readManifest(stamp)))
        check(metadata.size in 1..MAX_AUDIO_CLIPS)
        val items = metadata.mapIndexed { index, clip ->
            RasterAudioClip(clip, RasterAudioSource(checkNotNull(readSource(stamp, index))))
        }
        val clips = checkNotNull(freeze(items))
        remember(stamp, clips)
        return clips
    }

    fun freeze(clips: List<RasterAudioClip>): List<RasterAudioClip>? {
        if (clips.size > MAX_AUDIO_CLIPS) return null
        if (clips.isEmpty()) return emptyList()
        val copy = clips.toList()
        return if (copy.validAudio()) Collections.unmodifiableList(copy) else null
    }

    fun manifest(clips: List<RasterAudioClip>): String? = if (clips.isEmpty()) null else {
        AnimationAudioClips.encode(clips.map { it.clip }).decodeToString()
    }

    /** Editing can trim, move, mix, or remove existing clips. Only import can supply new assets. */
    fun retain(original: List<RasterAudioClip>, edits: List<AudioClip>): Pair<IntArray, List<RasterAudioClip>>? {
        if (edits.size > original.size) return null
        var previous = -1
        val retained = IntArray(edits.size)
        val next = edits.mapIndexed { i, metadata ->
            val index = original.indexOfFirst { it.clip.name == metadata.name }
            if (index <= previous || original[index].clip.sourceDurationFrames != metadata.sourceDurationFrames) {
                return null
            }
            retained[i] = index
            previous = index
            original[index].copy(clip = metadata)
        }
        return retained to (freeze(next) ?: return null)
    }
}
