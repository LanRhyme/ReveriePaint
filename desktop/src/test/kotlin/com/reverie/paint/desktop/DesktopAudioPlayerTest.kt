// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.DesktopAudioPlayer.Event
import com.reverie.paint.desktop.files.DecodedTimelineAudio
import com.reverie.paint.desktop.files.TimelineAudioMix
import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.document.RasterAudioSource
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AudioClip
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.Control
import javax.sound.sampled.Line
import javax.sound.sampled.LineListener
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import kotlin.test.*

class DesktopAudioPlayerTest {
    private val events = LinkedBlockingQueue<Event>()
    private fun next() = assertNotNull(events.poll(5, TimeUnit.SECONDS))

    /** Each of the four 10 ms exposures starts with one isolated stereo test impulse. */
    private fun mix(
        start: Int = 0, mode: AnimationPlaybackMode = AnimationPlaybackMode.ONCE,
        direction: Int = 1, silent: Boolean = false,
    ): TimelineAudioMix {
        val source = RasterAudioSource(byteArrayOf(1))
        val audio = RasterAudioClip(AudioClip("test.wav", 0, 4, muted = silent), source)
        val pcm = ShortArray(441 * 4 * 2)
        repeat(4) {
            val pulse = (it + 1) * 1000
            pcm[it * 882] = pulse.toShort()
            pcm[it * 882 + 1] = (-pulse).toShort()
        }
        return TimelineAudioMix(
            listOf(audio), mapOf(source to DecodedTimelineAudio(pcm, emptyList())),
            100, 100, intArrayOf(0, 1, 2, 3), mode, start, direction,
        )
    }

    @Test fun onceResumesAtTheCursorAndDrainsTheExactLittleEndianPcmDespitePartialWrites() {
        val line = ProbeLine(maxWrite = 92)
        DesktopAudioPlayer { line }.use { player ->
            player.play(mix(start = 2), 2, events::add)
            assertEquals(Event.Playing, next())
            assertEquals(Event.Finished, next())
            assertNull(player.elapsedSamples)
            assertEquals(44100f, line.format.sampleRate)
            assertEquals(AudioFormat.Encoding.PCM_SIGNED, line.format.encoding)
            assertEquals(2, line.format.channels)
            assertEquals(16, line.format.sampleSizeInBits)
            assertFalse(line.format.isBigEndian)
            assertEquals(1764 * 4, line.bufferSize)
            val expected = ShortArray(882 * 2)
            expected[0] = 2999
            expected[1] = -2999
            expected[882] = 3999
            expected[883] = -3999
            assertContentEquals(expected, line.samples())
            assertEquals(listOf("open", "start", "drain", "stop", "flush", "close"), line.calls)
        }
    }

    @Test fun clockCountsOnlyPlayedPairsAcrossSilentReturnsAndRejectsDeviceRegressions() {
        val line = ProbeLine()
        DesktopAudioPlayer { line }.use { player ->
            player.play(mix(2, AnimationPlaybackMode.PING_PONG, -1), onEvent = events::add)
            assertEquals(Event.Playing, next())
            eventually { line.frames == 1764 }
            assertEquals(0L, player.elapsedSamples)
            val first = line.samples()
            assertTrue(first.take(3 * 882).all { it == 0.toShort() })
            assertEquals(1999, first[3 * 882].toInt())

            line.position.set(137)
            eventually { player.elapsedSamples == 137L && line.frames == 1764 + 137 }
            line.position.set(4)
            val reads = line.reads.get()
            eventually { line.reads.get() > reads + 1 }
            assertEquals(137L, player.elapsedSamples)
            line.position.set(1764)
            eventually { player.elapsedSamples == 1764L && line.frames == 2 * 1764 }
            player.stop()
            assertNull(player.elapsedSamples)
            assertTrue(line.closed.await(5, TimeUnit.SECONDS))
            assertFalse("drain" in line.calls)
            assertTrue(events.isEmpty())
        }
    }

    @Test fun replacingAnUninterruptibleOpenWriteOrDrainClosesBeforeTheNextDevice() {
        for (stage in listOf("open", "write", "drain")) {
            val first = ProbeLine(block = stage)
            val second = ProbeLine()
            val count = AtomicInteger()
            DesktopAudioPlayer {
                if (count.incrementAndGet() == 1) first else {
                    check(first.closed.count == 0L)
                    second
                }
            }.use { player ->
                player.play(mix(), 4, events::add)
                assertTrue(first.blocked.await(5, TimeUnit.SECONDS), stage)
                if (stage == "open") assertNull(player.elapsedSamples) else assertEquals(Event.Playing, next())
                player.play(mix(start = 3), 1, events::add)
                assertEquals(Event.Playing, next())
                assertEquals(Event.Finished, next())
                assertEquals(listOf("stop", "flush", "close"), first.calls.takeLast(3))
                assertEquals(441, second.frames)
                assertTrue(events.isEmpty())
            }
        }
    }

    @Test fun scrubbingDuringSlowAcquisitionDropsSupersededJobsBeforeTheyOpen() {
        val acquiring = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val attempts = AtomicInteger()
        val first = ProbeLine()
        val last = ProbeLine()
        DesktopAudioPlayer {
            if (attempts.incrementAndGet() == 1) {
                acquiring.countDown()
                waitForRelease(resume)
                first
            } else last
        }.use { player ->
            player.play(mix(), 4, events::add)
            try {
                assertTrue(acquiring.await(5, TimeUnit.SECONDS))
                repeat(32) { player.play(mix(), 4, events::add) }
                player.play(mix(start = 3), 1, events::add)
                assertNull(player.elapsedSamples)
            } finally {
                resume.countDown()
            }
            assertEquals(Event.Playing, next())
            assertEquals(Event.Finished, next())
            assertEquals(2, attempts.get())
            assertFalse("open" in first.calls)
            assertEquals("close", first.calls.last())
            assertEquals(441, last.frames)
            assertTrue(events.isEmpty())
        }
    }

    @Test fun silentAndMissingDevicesReportSeparatelyAndDoNotPreventRetry() {
        val attempts = AtomicInteger()
        DesktopAudioPlayer {
            when (attempts.incrementAndGet()) {
                1 -> throw LineUnavailableException()
                else -> ProbeLine()
            }
        }.use { player ->
            player.play(mix(silent = true), 4, events::add)
            assertEquals(Event.Silent, next())
            assertEquals(0, attempts.get())
            player.play(mix(), 4, events::add)
            assertEquals(Event.Unavailable, next())
            assertNull(player.elapsedSamples)
            player.play(mix(), 4, events::add)
            assertEquals(Event.Playing, next())
            assertEquals(Event.Finished, next())
        }
    }

    @Test fun stoppedDeviceClockUnblocksDrainAndNeverReportsSuccessfulCompletion() {
        val time = AtomicLong()
        val line = ProbeLine(block = "drain")
        DesktopAudioPlayer(time::get) { line }.use { player ->
            player.play(mix(), 4, events::add)
            assertEquals(Event.Playing, next())
            assertTrue(line.blocked.await(5, TimeUnit.SECONDS))
            time.set(TimeUnit.SECONDS.toNanos(3))
            assertEquals(Event.Unavailable, next())
            assertNull(player.elapsedSamples)
            assertEquals(listOf("stop", "flush", "close"), line.calls.takeLast(3))
        }
    }

    @Test fun badWritesFailAndClosingWhileBlockedIsIdempotent() {
        for (limit in listOf(0, 3)) {
            val line = ProbeLine(maxWrite = limit)
            DesktopAudioPlayer { line }.use { player ->
                player.play(mix(), 4, events::add)
                assertEquals(Event.Playing, next())
                assertEquals(Event.Unavailable, next())
                assertEquals("close", line.calls.last())
                assertNull(player.elapsedSamples)
            }
        }
        val line = ProbeLine(block = "write")
        val player = DesktopAudioPlayer { line }
        player.play(mix(), 4, events::add)
        assertEquals(Event.Playing, next())
        assertTrue(line.blocked.await(5, TimeUnit.SECONDS))
        player.close()
        player.close()
        player.play(mix(), 4, events::add)
        assertTrue(line.closed.await(5, TimeUnit.SECONDS))
        assertNull(player.elapsedSamples)
        assertEquals(1, line.calls.count { it == "close" })
        assertTrue(events.isEmpty())
    }

    private fun eventually(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            assertTrue(System.nanoTime() - deadline < 0, "timed out waiting for the audio worker")
            Thread.sleep(2)
        }
    }

    private companion object {
        fun waitForRelease(latch: CountDownLatch) {
            while (latch.count != 0L) {
                try {
                    check(latch.await(5, TimeUnit.SECONDS))
                } catch (_: InterruptedException) {
                    // An interrupt alone must not be enough to pass the cancellation tests.
                }
            }
        }
    }

    /** Simulate a native line that only returns from a blocked call after close(), ignoring interrupts. */
    private class ProbeLine(
        private val maxWrite: Int = Int.MAX_VALUE, private val block: String = "",
    ) : SourceDataLine {
        val calls = CopyOnWriteArrayList<String>()
        val blocked = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val reads = AtomicInteger()
        val position = AtomicLong()
        private val bytes = ByteArrayOutputStream()
        private lateinit var requested: AudioFormat
        private var capacity = 0
        val frames get() = bytes.size() / 4

        fun samples(): ShortArray {
            val data = ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            return ShortArray(data.remaining()).also { data.get(it) }
        }

        private fun pause(stage: String) {
            if (block != stage) return
            blocked.countDown()
            waitForRelease(closed)
        }

        override fun open(format: AudioFormat, bufferSize: Int) {
            calls.add("open")
            requested = format
            capacity = bufferSize
            pause("open")
        }

        override fun write(data: ByteArray, offset: Int, length: Int): Int {
            pause("write")
            if (!isOpen) return 0
            val size = minOf(maxWrite, length)
            bytes.write(data, offset, size)
            return size
        }

        override fun getLongFramePosition(): Long {
            reads.incrementAndGet()
            return (1L shl 35) + position.get()
        }

        override fun drain() {
            calls.add("drain")
            pause("drain")
        }

        override fun close() {
            calls.add("close")
            closed.countDown()
        }

        override fun start() { calls.add("start") }
        override fun stop() { calls.add("stop") }
        override fun flush() { calls.add("flush") }
        override fun getFormat() = requested
        override fun getBufferSize() = capacity
        override fun isOpen() = closed.count != 0L
        override fun isRunning() = isOpen
        override fun isActive() = isOpen
        override fun available() = capacity
        override fun getFramePosition() = position.get().toInt()
        override fun getMicrosecondPosition() = 0L
        override fun getLevel() = 0f
        override fun open() = error("expected an explicit buffer")
        override fun open(format: AudioFormat) = error("expected an explicit buffer")
        override fun getLineInfo() = Line.Info(SourceDataLine::class.java)
        override fun getControls() = emptyArray<Control>()
        override fun isControlSupported(type: Control.Type) = false
        override fun getControl(type: Control.Type) = error("no controls")
        override fun addLineListener(listener: LineListener) = Unit
        override fun removeLineListener(listener: LineListener) = Unit
    }
}
