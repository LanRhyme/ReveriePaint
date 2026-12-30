// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.TIMELINE_AUDIO_RATE
import com.reverie.paint.desktop.files.TimelineAudioMix
import com.reverie.paint.model.AnimationCycleModel
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Future
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/** One device writer. A separate clock can release a line even while write() or drain() is blocked. */
internal class DesktopAudioPlayer(
    private val nanoTime: () -> Long = System::nanoTime,
    private val newLine: (AudioFormat) -> SourceDataLine = { AudioSystem.getSourceDataLine(it) },
) : AutoCloseable {
    enum class Event { Playing, Silent, Unavailable, Finished }

    private val writer = queue("writer")
    private val clock = queue("clock")
    @Volatile private var current: Stream? = null
    private var closed = false

    /** Stereo sample frames consumed since play(), excluding the queued tail. Never call a driver on the UI thread. */
    val elapsedSamples: Long? get() = current?.elapsed

    /**
     * [mix] already carries the initial direction and cursor. For ONCE pass the number of forward
     * exposures remaining, including the cursor. Events run on the writer. Stopping cancels the job.
     */
    @Synchronized
    fun play(mix: TimelineAudioMix, onceExposures: Int? = null, onEvent: (Event) -> Unit = {}) {
        if (closed) return
        require(onceExposures == null || onceExposures in 1..AnimationCycleModel.MAX_EXPOSURES)
        stop()
        val stream = Stream()
        current = stream
        stream.job = writer.submit {
            val result = try {
                if (mix.hasAudio) {
                    stream.play(mix, onceExposures?.let(mix::sampleFrames) ?: Long.MAX_VALUE, onEvent)
                    Event.Finished
                } else Event.Silent
            } catch (_: Exception) {
                Event.Unavailable
            } catch (_: LinkageError) {
                Event.Unavailable
            } finally {
                stream.release()
            }
            synchronized(this) {
                if (current !== stream) return@submit
                current = null
            }
            onEvent(result)
        }
    }

    @Synchronized
    fun stop() {
        val stream = current ?: return
        current = null
        stream.job.cancel(true)
        if (stream.hasDevice) clock.execute(stream::release)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        stop()
        writer.shutdown()
        clock.shutdown()
    }

    private inner class Stream {
        lateinit var job: Future<*>
        private val room = Semaphore(0)
        @Volatile private var line: SourceDataLine? = null
        @Volatile private var submitted = 0L
        @Volatile var elapsed: Long? = null
            private set
        val hasDevice get() = line != null

        fun play(mix: TimelineAudioMix, total: Long, onEvent: (Event) -> Unit) {
            if (current !== this) return
            val output = newLine(format)
            line = output
            try {
                if (current === this) output.open(format, BUFFER * FRAME_BYTES)
            } finally {
                // A slow open() can finish after a concurrent close(). Reclaim that late device.
                synchronized(this) {
                    if (!hasDevice && output.isOpen) line = output
                }
            }
            if (current !== this) return
            val origin = output.longFramePosition
            output.start()
            if (current !== this) return
            elapsed = 0L
            val monitor = monitor(output, origin)
            try {
                if (current !== this) return
                onEvent(Event.Playing)
                write(mix, output, total)
                if (current === this && hasDevice) output.drain()
                check(hasDevice)
            } finally {
                monitor.cancel(false)
            }
        }

        private fun write(mix: TimelineAudioMix, output: SourceDataLine, total: Long) {
            val samples = ShortArray(BLOCK * 2)
            val bytes = ByteBuffer.allocate(BLOCK * FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            val shorts = bytes.asShortBuffer()
            while (current === this && hasDevice && submitted < total) {
                // Some mixers ignore the requested buffer size. Never queue more than 40 ms ahead.
                val free = BUFFER - (submitted - (elapsed ?: return))
                if (free <= 0) {
                    room.acquire()
                    continue
                }
                val frames = minOf(BLOCK.toLong(), free, total - submitted).toInt()
                mix.mixInto(submitted, samples, frames)
                shorts.clear()
                shorts.put(samples, 0, frames * 2)
                val length = frames * FRAME_BYTES
                var offset = 0
                while (offset < length && current === this && hasDevice) {
                    val size = output.write(bytes.array(), offset, length - offset)
                    check(size in 1..(length - offset) && size % FRAME_BYTES == 0)
                    offset += size
                    submitted += size / FRAME_BYTES
                }
            }
        }

        /** A failed or stalled clock must not leave the video host waiting on a frozen timestamp. */
        private fun monitor(output: SourceDataLine, origin: Long): Future<*> {
            var lastMove = nanoTime()
            return clock.scheduleWithFixedDelay({
                val previous = elapsed ?: return@scheduleWithFixedDelay
                if (current !== this || !hasDevice) return@scheduleWithFixedDelay
                try {
                    val position = minOf(submitted, output.longFramePosition - origin)
                    if (position > previous) {
                        elapsed = position
                        lastMove = nanoTime()
                        if (room.availablePermits() == 0) room.release()
                    } else if (nanoTime() - lastMove > TimeUnit.SECONDS.toNanos(2)) release()
                } catch (_: Exception) {
                    release()
                } catch (_: LinkageError) {
                    release()
                }
            }, 5, 5, TimeUnit.MILLISECONDS)
        }

        /** Serialize concurrent cancellation and writer cleanup before the next line can open. */
        @Synchronized
        fun release() {
            elapsed = null
            val output = line ?: return
            line = null
            room.release()
            runCatching { output.stop() }
            runCatching { output.flush() }
            runCatching { output.close() }
        }
    }

    private companion object {
        const val FRAME_BYTES = 4
        const val BLOCK = TIMELINE_AUDIO_RATE / 100
        const val BUFFER = BLOCK * 4
        val format = AudioFormat(TIMELINE_AUDIO_RATE.toFloat(), 16, 2, true, false)

        fun queue(name: String) = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "ReveriePaint-audio-$name").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}
