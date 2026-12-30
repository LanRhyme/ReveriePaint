/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** 时间轴上的一段音频: 资源名 + 起始帧 + 时长(帧) + 裁切/静音/音量元数据 */
data class AudioClip(
    val name: String,
    val startFrame: Int,
    val durationFrames: Int,
    val sourceDurationFrames: Int = durationFrames,
    val trimOffsetFrames: Int = 0,
    val muted: Boolean = false,
    val volume: Float = 1.0f,
)

/**
 * 音频片段的位置与裁切元数据。
 *
 * 音频原文件按资源名存进 .revp 的 assets/。
 * 此处记录位置、裁切偏移、静音与音量。
 * 资源键带 `reverie.anim.` 前缀, 会被 Android 的 AnimationLayerOps.isMarkerAsset 过滤, 不会被当成
 * 音频资源本身。
 */
object AnimationAudioClips {
    const val ASSET = "reverie.anim.audio_clips"

    /** 载入时缺少时长信息 (旧工程只有音频字节) 的兜底秒数。 */
    const val FALLBACK_SECONDS = 4
    const val MAX_TIMELINE_FRAMES = 24 * 60 * 60 * 240

    fun encode(clips: List<AudioClip>): ByteArray {
        if (clips.isEmpty()) return "\n".encodeToByteArray()
        return clips.joinToString("\n") {
            val mutedFlag = if (it.muted) 1 else 0
            val safeVolume = if (it.volume.isNaN()) 1.0f else it.volume.coerceIn(0f, 1f)
            "${it.name}\t${it.startFrame}\t${it.durationFrames}\t" +
                "${it.sourceDurationFrames}\t${it.trimOffsetFrames}\t$mutedFlag\t$safeVolume"
        }.encodeToByteArray()
    }

    fun decode(text: String): List<AudioClip> = text.lineSequence().mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size < 3) return@mapNotNull null
        val name = parts[0].takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val start = parts[1].toIntOrNull()?.takeIf { it in 0..MAX_TIMELINE_FRAMES } ?: return@mapNotNull null
        val duration = parts[2].toIntOrNull()?.takeIf { it in 1..MAX_TIMELINE_FRAMES } ?: return@mapNotNull null
        val parsedSource = parts.getOrNull(3)?.toIntOrNull()?.takeIf { it in 1..MAX_TIMELINE_FRAMES }
        val trimOffset = parts.getOrNull(4)?.toIntOrNull()?.takeIf { it in 0..MAX_TIMELINE_FRAMES } ?: 0
        val minSource = (trimOffset.toLong() + duration.toLong()).coerceAtMost(MAX_TIMELINE_FRAMES.toLong()).toInt()
        val sourceDuration = maxOf(parsedSource ?: minSource, minSource)
        val muted = parts.getOrNull(5)?.trim()?.let { it == "1" || it.equals("true", ignoreCase = true) } ?: false
        val volume = (parts.getOrNull(6)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 1.0f).coerceIn(0f, 1f)
        AudioClip(
            name = name,
            startFrame = start,
            durationFrames = duration,
            sourceDurationFrames = sourceDuration,
            trimOffsetFrames = trimOffset,
            muted = muted,
            volume = volume,
        )
    }.toList()

    /**
     * 用资源表里的音频名对齐片段列表: 保留已有位置, 新资源按第 0 帧补齐,
     * 文件已被删掉的片段丢弃。顺序跟随资源表, 保证 UI 稳定。
     */
    fun reconcile(clips: List<AudioClip>, names: List<String>, fps: Int): List<AudioClip> {
        val byName = clips.associateBy { it.name }
        val fallback = (fps.coerceIn(1, 240) * FALLBACK_SECONDS).coerceAtLeast(1)
        return names.map { name -> byName[name] ?: AudioClip(name, 0, fallback) }
    }

    fun withStart(clips: List<AudioClip>, name: String, startFrame: Int): List<AudioClip> =
        clips.map {
            if (it.name == name) it.copy(startFrame = startFrame.coerceIn(0, MAX_TIMELINE_FRAMES)) else it
        }

    fun without(clips: List<AudioClip>, name: String): List<AudioClip> = clips.filterNot { it.name == name }

    fun withTrimLeft(clips: List<AudioClip>, name: String, deltaFrames: Int): List<AudioClip> =
        clips.map { clip ->
            if (clip.name != name) return@map clip
            val minDelta = maxOf(-clip.startFrame, -clip.trimOffsetFrames)
            val maxDelta = (clip.durationFrames - 1).coerceAtLeast(0)
            val clampedDelta = deltaFrames.coerceIn(minDelta, maxDelta)
            clip.copy(
                startFrame = clip.startFrame + clampedDelta,
                durationFrames = clip.durationFrames - clampedDelta,
                trimOffsetFrames = clip.trimOffsetFrames + clampedDelta,
            )
        }

    fun withTrimRight(clips: List<AudioClip>, name: String, newDurationFrames: Int): List<AudioClip> =
        clips.map { clip ->
            if (clip.name != name) return@map clip
            val maxDuration = (clip.sourceDurationFrames - clip.trimOffsetFrames).coerceAtLeast(1)
            clip.copy(durationFrames = newDurationFrames.coerceIn(1, maxDuration))
        }

    fun withMuted(clips: List<AudioClip>, name: String, muted: Boolean): List<AudioClip> =
        clips.map { if (it.name == name) it.copy(muted = muted) else it }

    fun withVolume(clips: List<AudioClip>, name: String, volume: Float): List<AudioClip> =
        clips.map { clip ->
            if (clip.name != name) return@map clip
            val clamped = if (volume.isNaN()) clip.volume else volume.coerceIn(0f, 1f)
            clip.copy(volume = clamped)
        }
}
