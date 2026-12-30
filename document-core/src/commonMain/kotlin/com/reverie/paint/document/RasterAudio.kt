// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AudioClip

const val MAX_AUDIO_CLIPS = 16
const val MAX_AUDIO_SOURCE_BYTES = 32 * 1024 * 1024
const val MAX_AUDIO_BYTES = 64 * 1024 * 1024
const val MAX_AUDIO_NAME_BYTES = 180

/** Immutable original media, shared by timeline and undo snapshots. A hash never replaces byte equality. */
class RasterAudioSource private constructor(bytes: ByteArray, owned: Boolean) {
    constructor(bytes: ByteArray) : this(bytes, false)

    init {
        if (bytes.size !in 1..MAX_AUDIO_SOURCE_BYTES) fail(ProjectIssue.LIMIT)
    }

    private val data = if (owned) bytes else bytes.copyOf()
    private val hash = data.contentHashCode()
    private val format = data.audioContainer()
    val size: Int get() = data.size

    fun copyBytes(): ByteArray = data.copyOf()
    override fun hashCode(): Int = hash
    override fun equals(other: Any?): Boolean = this === other ||
        other is RasterAudioSource && size == other.size && hash == other.hash && data.contentEquals(other.data)

    internal fun matches(name: String): Boolean = format?.matches(name) == true

    /** The ZIP writer owns the small transfer buffer. Never expose the original array to its stream. */
    internal fun copyTo(buffer: ByteArray, offset: Int, count: Int) {
        data.copyInto(buffer, startIndex = offset, endIndex = offset + count)
    }

    internal companion object {
        /** Only for a fresh archive entry with no other owners. */
        fun takeOwnership(bytes: ByteArray): RasterAudioSource = RasterAudioSource(bytes, true)
    }
}

data class RasterAudioClip(val clip: AudioClip, val source: RasterAudioSource)

private val windowsDevice = Regex("""(?i)(CON|CONIN[$]|CONOUT[$]|PRN|AUX|NUL|(COM|LPT)[1-9¹²³])""")

/** An Android audio name is a single asset key, never a path or a marker in the animation namespace. */
internal fun checkAudioName(name: String) {
    if (name.length > MAX_AUDIO_NAME_BYTES) fail(ProjectIssue.LIMIT)
    if (name.encodeToByteArray().size > MAX_AUDIO_NAME_BYTES) fail(ProjectIssue.LIMIT)
    valid(isSelectionLabel(name, MAX_AUDIO_NAME_BYTES) && name.trim() == name)
    valid(!name.startsWith('.') && !name.endsWith('.') && !windowsDevice.matches(name.substringBefore('.').trimEnd()))
    valid(name.none {
        it in "/\\:*?\"<>|" || it in '\u2028'..'\u202e' ||
            it in '\u2066'..'\u2069' || it == '\uFEFF' || it == '\uFFFD'
    })
    supported(!name.startsWith("reverie.anim.", ignoreCase = true))
    supported(AudioContainer.entries.any { it.matches(name) })
}

internal fun AudioClip.checkFields() {
    checkAudioName(name)
    val max = AnimationAudioClips.MAX_TIMELINE_FRAMES
    if (startFrame > max || durationFrames > max || sourceDurationFrames > max || trimOffsetFrames > max) {
        fail(ProjectIssue.LIMIT)
    }
    valid(startFrame >= 0 && durationFrames > 0 && sourceDurationFrames > 0 && trimOffsetFrames >= 0)
    valid(trimOffsetFrames <= sourceDurationFrames - durationFrames)
    valid(volume.isFinite() && volume in 0f..1f)
}

internal fun List<RasterAudioClip>.checkAudio() {
    if (size > MAX_AUDIO_CLIPS) fail(ProjectIssue.LIMIT)
    if (isEmpty()) return
    var total = 0L
    val names = mutableSetOf<String>()
    for ((clip, source) in this) {
        clip.checkFields()
        valid(names.add(clip.name.lowercase()))
        total += source.size
        if (total > MAX_AUDIO_BYTES) fail(ProjectIssue.LIMIT)
        supported(source.matches(clip.name))
    }
}

/** Validate the complete list before committing an editor change or submitting it to the engine. */
fun List<RasterAudioClip>.validAudio(): Boolean = try {
    checkAudio()
    true
} catch (_: ProjectFormatException) {
    false
}
