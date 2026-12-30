// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.document.RasterAudioSource
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.TimelinePreviewAudio
import java.awt.EventQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.Future
import java.util.concurrent.ScheduledThreadPoolExecutor

private typealias AudioBank = Map<RasterAudioSource, DecodedTimelineAudio>

/** One asset decoder per session, separate from drawing, playback and the UI thread. */
internal class DesktopTimelineAudio(
    private val state: StudioState,
    private val player: DesktopAudioPlayer = DesktopAudioPlayer(),
    private val decode: (RasterAudioSource, Int, () -> Unit) -> DecodedTimelineAudio = ::decodeTimelineAudio,
) : AutoCloseable {
    private val decoder = ScheduledThreadPoolExecutor(1) { work ->
        Thread(work, "ReveriePaint-audio-assets").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }

    @Volatile private var bank: AudioBank = emptyMap()
    @Volatile private var generation = Any()
    private var documentJob: Future<*>? = null
    private var assets = emptyList<RasterAudioClip>()
    private var active: Preview? = null
    private var closed = false

    fun snapshot(): Map<RasterAudioSource, DecodedTimelineAudio> = bank

    /** Called on the UI thread only after the corresponding document has been published. */
    fun update(clips: List<RasterAudioClip>, imported: TimelineAudioImport? = null) {
        if (closed || clips === assets) return
        val unchanged = clips.size == assets.size && clips.indices.all { i ->
            clips[i].source === assets[i].source && clips[i].clip.name == assets[i].clip.name
        }
        assets = clips
        if (unchanged) return
        val token = Any()
        generation = token
        documentJob?.cancel(false)
        state.animation.audioWaveforms = emptyMap()
        state.animation.unsupportedAudioNames = emptySet()
        if (clips.isEmpty()) {
            bank = emptyMap()
            return
        }
        documentJob = decoder.submit {
            val resolved = load(clips, imported) { generation === token }
            EventQueue.invokeLater {
                if (generation !== token) return@invokeLater
                bank = resolved.samples
                state.animation.audioWaveforms = resolved.waveforms
                state.animation.unsupportedAudioNames = resolved.missing
            }
        }
    }

    private class Decoded(
        val samples: AudioBank, val waveforms: Map<String, List<Float>>, val missing: Set<String>,
    )

    private fun load(
        clips: List<RasterAudioClip>, imported: TimelineAudioImport? = null, current: () -> Boolean,
    ): Decoded {
        val prior = bank
        val samples = mutableMapOf<RasterAudioSource, DecodedTimelineAudio>()
        val waveforms = mutableMapOf<String, List<Float>>()
        val missing = mutableSetOf<String>()
        var remaining = MAX_DECODED_AUDIO_BYTES
        fun checkActive() {
            if (!current()) throw CancellationException()
        }
        for ((clip, source) in clips) {
            checkActive()
            val pcm = samples[source] ?: prior[source] ?: imported?.takeIf { it.asset.source == source }?.decoded
                ?: try {
                    decode(source, remaining, ::checkActive)
                } catch (_: FileFailure) {
                    checkActive()
                    null
                }
            if (pcm == null || source !in samples && pcm.sizeBytes > remaining) {
                missing += clip.name
                continue
            }
            if (samples.put(source, pcm) == null) remaining -= pcm.sizeBytes
            waveforms[clip.name] = pcm.waveform
        }
        checkActive()
        return Decoded(samples, waveforms, missing)
    }

    fun preview(timeline: RasterTimeline): TimelinePreviewAudio? =
        if (timeline.audio.none { !it.clip.muted && it.clip.volume > 0f }) null else Preview(timeline)

    /** A read-only gallery preview never replaces the editor's waveform cache. */
    private inner class Preview(private val timeline: RasterTimeline) : TimelinePreviewAudio {
        override var missingSource by mutableStateOf(false)
            private set
        override var deviceUnavailable by mutableStateOf(false)
            private set
        @Volatile private var ticket: Any? = null
        private var task: Future<*>? = null
        private var preparing = false
        private var opening: Long? = null
        private var local: Decoded? = null

        override fun play(startIndex: Int, direction: Int, fps: Int, mode: AnimationPlaybackMode) {
            if (closed) return
            active?.stop()
            active = this
            preparing = true
            deviceUnavailable = false
            val request = Any()
            ticket = request
            val previous = local
            task = decoder.submit {
                val data = previous ?: load(timeline.audio) { ticket === request }
                val order = timeline.playbackTimes()
                val mix = TimelineAudioMix(
                    timeline.audio, data.samples, timeline.fps, fps, order, mode, startIndex, direction,
                )
                val once = if (mode == AnimationPlaybackMode.ONCE) order.size - startIndex else null
                EventQueue.invokeLater {
                    if (ticket !== request) return@invokeLater
                    local = data
                    missingSource = timeline.audio.any {
                        !it.clip.muted && it.clip.volume > 0f && it.clip.name in data.missing
                    }
                    opening = System.nanoTime()
                    player.play(mix, once) { event ->
                        EventQueue.invokeLater {
                            if (ticket === request) {
                                preparing = false
                                opening = null
                                deviceUnavailable = event == DesktopAudioPlayer.Event.Unavailable
                            }
                        }
                    }
                }
            }
        }

        override fun elapsedNanos(): Long? {
            if (ticket == null) return null
            if (preparing) {
                // A driver can hang in getLine or open, before any device clock is available.
                if (opening?.let { System.nanoTime() - it > 2_000_000_000L } == true) {
                    stop()
                    deviceUnavailable = true
                    return null
                }
                return 0
            }
            val samples = player.elapsedSamples ?: return null
            val seconds = samples / TIMELINE_AUDIO_RATE
            return seconds * 1_000_000_000L + samples % TIMELINE_AUDIO_RATE * 1_000_000_000L / TIMELINE_AUDIO_RATE
        }

        override fun stop() {
            ticket = null
            task?.cancel(false)
            task = null
            opening = null
            preparing = false
            if (active === this) {
                active = null
                player.stop()
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        active?.stop()
        generation = Any()
        documentJob?.cancel(false)
        decoder.shutdownNow()
        player.close()
        bank = emptyMap()
        assets = emptyList()
    }
}
