// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.model.AnimationExportOptions
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource

/** The host chooses the file after confirmation. Preserve the local preview speed and mode. */
data class AnimationExportRequest(
    val format: String, val options: AnimationExportOptions, val mode: AnimationPlaybackMode, val fps: Int,
)

internal enum class AnimationOutput(
    override val format: String, val hint: StringResource,
) : PaintingExportFormat {
    Gif("GIF", Res.string.anim_out_gif),
    Mp4("MP4", Res.string.anim_out_mp4),
    Zip("ZIP", Res.string.anim_out_zip),
    Webp("WebP", Res.string.anim_out_webp),
    Mov("MOV", Res.string.anim_out_mov),
    Wav("WAV", Res.string.anim_out_wav);

    override val isLayered get() = false
    val audio get() = this == Mov || this == Wav
    val alpha get() = this == Gif || this == Zip || this == Webp
}

internal enum class ExportRange(val title: StringResource) {
    All(Res.string.export_anim_range_all),
    Playback(Res.string.export_anim_range_playback),
    Custom(Res.string.export_anim_range_custom),
}

internal data class AnimationExportPlan(
    val request: AnimationExportRequest? = null,
    val error: StringResource? = null,
    val frames: Int = 0,
    val seconds: String = "",
)

@Stable
internal class AnimationExportDraft(
    private val width: Int,
    private val height: Int,
    layerCount: Int,
    private val timeline: RasterTimeline?,
    val mode: AnimationPlaybackMode,
    val fps: Int,
) {
    private val playback = timeline?.let { it.first..it.last } ?: (0 until layerCount)
    private val all = 0..maxOf(playback.last, timeline?.automaticRange()?.last ?: 0)
    private val audible = timeline?.audio.orEmpty().filter { !it.clip.muted && it.clip.volume > 0f }
    val formats = AnimationOutput.entries.filter { !it.audio || audible.isNotEmpty() }
    val ranges = ExportRange.entries.filter { it != ExportRange.Playback || timeline != null }
    val scales = listOf(1f, .5f, .25f)
    val lastAllowed = if (timeline == null) all.last else MAX_TIMELINE_TIME

    var format by mutableStateOf(AnimationOutput.Gif)
    var range by mutableStateOf(if (all == playback) ExportRange.All else ExportRange.Playback)
    var first by mutableStateOf((playback.first + 1).toString())
    var last by mutableStateOf((playback.last + 1).toString())
    var scale by mutableIntStateOf(if (width.toLong() * height > 1920 * 1080) 1 else 0)
    var transparent by mutableStateOf(false)
    var background by mutableStateOf<Int?>(null)
    var loop by mutableStateOf(mode != AnimationPlaybackMode.ONCE)
    var repeats by mutableStateOf("0")
    var dither by mutableStateOf(false)
    var lossless by mutableStateOf(true)
    var quality by mutableIntStateOf(80)

    val dimensions get() = AnimationExportOptions(scale = scales[scale]).dimensions(width, height, format.format)
    val selection get() = when (range) {
        ExportRange.All -> all
        ExportRange.Playback -> playback
        ExportRange.Custom -> (first.frameTime() ?: -1)..(last.frameTime() ?: -1)
    }

    fun plan(): AnimationExportPlan {
        val times = selection
        if (times.first < 0 || times.last !in times.first..lastAllowed || range !in ranges) {
            return AnimationExportPlan(error = Res.string.lapse_bad_range)
        }
        val length = AnimationCycleModel.expandedLength(times.first, times.last, timeline?.cycles.orEmpty())
        if (length !in 1L..MAX_TIMELINE_EXPOSURES.toLong()) {
            return AnimationExportPlan(error = Res.string.timeline_cycle_limit)
        }
        // As in playback, local drawing cycles advance the audio clock. The return leg is silent.
        if (format.audio && audible.none { (clip) ->
                clip.startFrame < times.first + length && clip.startFrame.toLong() + clip.durationFrames > times.first
            }
        ) return AnimationExportPlan(error = Res.string.anim_out_audio_range)
        val loops = when {
            format != AnimationOutput.Gif -> null
            !loop -> -1
            else -> repeats.toIntOrNull()?.takeIf { it in 0..99 }
                ?: return AnimationExportPlan(error = Res.string.anim_out_loop_range)
        }
        val alpha = format.alpha && transparent
        val webp = format == AnimationOutput.Webp
        val options = AnimationExportOptions(
            scale = if (format == AnimationOutput.Wav) 1f else scales[scale],
            range = times.takeUnless { range == ExportRange.Playback },
            transparentBg = alpha,
            backgroundColor = background.takeUnless { alpha || format == AnimationOutput.Wav },
            gifRepeatCount = loops, gifDither = format == AnimationOutput.Gif && dither,
            webpLossless = !webp || lossless, webpQuality = if (webp) quality else 80,
        )
        val name = format.format.lowercase()
        val n = length.toInt()
        val exposures = if (mode == AnimationPlaybackMode.PING_PONG && n > 2) n * 2 - 2 else n
        val count = AnimationExportOptions.encodedFrameCount(name, exposures, fps)
        val (w, h) = dimensions
        if (!options.valid() || !AnimationExportOptions.fitsPixelBudget(name, w, h, count)) {
            return AnimationExportPlan(error = Res.string.anim_out_pixel_limit)
        }
        val duration = when (format) {
            AnimationOutput.Gif -> playbackSeconds(((exposures * 100 + fps / 2) / fps).coerceAtLeast(count), 100)
            else -> playbackSeconds(count, fps)
        }
        val request = AnimationExportRequest(name, options, mode, fps)
        return AnimationExportPlan(request, frames = count, seconds = duration)
    }
}
