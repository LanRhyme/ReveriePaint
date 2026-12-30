// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterAudioClip
import com.reverie.paint.document.RasterAudioSource
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationExportOptions
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AudioClip
import org.jcodec.api.FrameGrab
import org.jcodec.common.io.NIOUtils
import org.jcodec.containers.mp4.demuxer.AbstractMP4DemuxerTrack
import org.jcodec.containers.mp4.demuxer.MP4Demuxer
import org.json.JSONArray
import org.json.JSONObject
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.*

class DesktopTimelineAudioExportTest {
    private val root = Files.createTempDirectory("audio export ").toFile()
    private val wave = File(root, "轨道.WAV")
    private val movie = File(root, "画面.Mov")
    private val once = AnimationPlaybackMode.ONCE
    private val track = RasterTrack(0, listOf(RasterKeyframe(0)))
    private val order = intArrayOf(0, 1, 2)

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    /** A short stereo wave with isolated impulses, including one in the last fractional sample interval. */
    private fun source(frames: Int, vararg impulses: Pair<Int, Int>): RasterAudioSource {
        val out = ByteBuffer.allocate(44 + frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".encodeToByteArray()).putInt(out.capacity() - 8).put("WAVEfmt ".encodeToByteArray())
        out.putInt(16).putShort(1).putShort(2).putInt(44100).putInt(176400).putShort(4).putShort(16)
        out.put("data".encodeToByteArray()).putInt(frames * 4)
        for ((frame, level) in impulses) {
            out.putShort(44 + frame * 4, level.toShort())
            out.putShort(46 + frame * 4, (-level).toShort())
        }
        return RasterAudioSource(out.array())
    }

    private val voice = RasterAudioClip(
        AudioClip("test.wav", 0, 3), source(5513, 0 to 12000, 2000 to -7000, 5512 to 25000),
    )
    private val timeline = RasterTimeline(24, 0, 2, 0, listOf(track), audio = listOf(voice))

    private fun mix() = assertNotNull(timeline.exportMix("mov", once, 24, TimelineTask(), emptyMap()))

    private fun inspectMov(expected: ByteArray, width: Int = 32, checkWhite: Boolean = true) {
        assertEquals("qt  ", movie.inputStream().use { it.readNBytes(12) }.decodeToString(8, 12))
        NIOUtils.readableChannel(movie).use { channel ->
            val reader = FrameGrab.createFrameGrab(channel)
            assertEquals(3, reader.videoTrack.meta.totalFrames)
            assertEquals(3.0 / 24, reader.videoTrack.meta.totalDuration, 0.00001)
            val pic = reader.nativeFrame
            assertEquals(width to 16, pic.width to pic.height)
            if (checkWhite) assertTrue(pic.getPlaneData(0)[0] > 100) // Transparency composites over white.
        }
        MP4Demuxer.createRawMP4Demuxer(NIOUtils.readableChannel(movie)).use { file ->
            val audio = file.audioTracks.single() as AbstractMP4DemuxerTrack
            assertEquals("sowt", audio.fourcc)
            assertEquals(44100L, audio.timescale)
            assertEquals(5513L, audio.box.mediaDuration)
            val data = ByteBuffer.allocate(expected.size)
            while (data.hasRemaining()) {
                val packet = assertNotNull(audio.nextFrame())
                assertTrue(packet.data.hasRemaining())
                data.put(packet.data)
            }
            assertContentEquals(expected, data.array())
        }
    }

    @Test fun quickTimeDoesNotRepeatShortClipsAndHasExactlyTheSamePcmAsTheWave() {
        val mix = mix()
        for (file in listOf(movie, wave)) {
            val rendered = mutableListOf<Int>()
            val progress = mutableListOf<Int>()
            encodeFrames(
                file, null, 33, 9, order, 24, false, mix = mix, progress = { i, _ -> progress.add(i) },
            ) { index, pixels, _, _ ->
                rendered += index
                pixels.fill(if (index == 0) 0 else -65536)
            }
            assertEquals(if (file == movie) order.toList() else emptyList(), rendered)
            assertEquals((0..3).toList(), progress)
        }
        val bytes = wave.readBytes()
        val decoded = decodeTimelineAudio(RasterAudioSource(bytes))
        assertEquals(5513, decoded.frames)
        assertEquals(11999, decoded.samples.first().toInt())
        assertEquals(-24999, decoded.samples.last().toInt())
        inspectMov(bytes.copyOfRange(44, bytes.size))
    }

    @Test fun readOnlyAndroidPreviewReopensUncachedAudioAndDoesNotReplaceTheEditor() {
        val original = root.resolve("before.revp")
        val project = root.resolve("with audio.revp")
        writeAndroidTimeline(original, start = 0, end = 2)
        ZipFile(original).use { archive ->
            ZipOutputStream(project.outputStream()).use { output ->
                for (entry in archive.entries().asSequence()) {
                    output.putNextEntry(ZipEntry(entry.name))
                    archive.getInputStream(entry).use { input ->
                        if (entry.name == "meta.json") {
                            val meta = JSONObject(input.bufferedReader().readText())
                            meta.put("assets", JSONArray().put(voice.clip.name))
                            output.write(meta.toString().encodeToByteArray())
                        } else input.copyTo(output)
                    }
                    output.closeEntry()
                }
                output.putNextEntry(ZipEntry("assets/${voice.clip.name}"))
                output.write(voice.source.copyBytes())
                output.closeEntry()
            }
        }

        assertTrue(Core.newDocument(8, 8))
        try {
            val before = Core.info()
            val opened = assertIs<TimelineSource>(openForDisplay(FileVersion.observe(project)))
            for (target in listOf(wave, movie)) {
                exportTimeline(opened, target, FileVersion.observe(target), once, 24)
                opened.version.checkCurrent()
                assertEquals(before, Core.info())
            }
            val data = wave.readBytes()
            assertEquals(11999, decodeTimelineAudio(RasterAudioSource(data)).samples.first().toInt())
            inspectMov(data.copyOfRange(44, data.size), width = 16, checkWhite = false)

            // One 60 fps source interval played at 24 fps. The impulse at 2000 shifts to sample 1325.
            val segment = root.resolve("one.wav")
            exportTimeline(opened, segment, null, once, 24, options = AnimationExportOptions(range = 2..2))
            val pcm = decodeTimelineAudio(RasterAudioSource(segment.readBytes()))
            assertEquals(1838, pcm.frames)
            assertEquals(-6999, pcm.samples[1325 * 2].toInt())
            assertEquals(before, Core.info())
        } finally {
            Core.closeDocument()
        }
    }

    @Test fun slowerPingPongAppliesTrimAndVolumeAndKeepsTheReturnSilent() {
        val clip = RasterAudioClip(
            AudioClip("trim.wav", 0, 3, 4, 1, volume = .5f), source(1764, 0 to 4000, 441 to 16000, 882 to -8000),
        )
        val script = timeline.copy(fps = 100, audio = listOf(clip))
        val mix = script.exportMix("wav", AnimationPlaybackMode.PING_PONG, 50, TimelineTask(), emptyMap())
        writeFrameSequence(FileVersion.observe(wave), intArrayOf(0, 1, 2, 1), 50, mix = mix)
        val decoded = decodeTimelineAudio(RasterAudioSource(wave.readBytes()))
        assertEquals(3528, decoded.frames)
        assertEquals(7999, decoded.samples[0].toInt())
        assertEquals(-3999, decoded.samples[882 * 2].toInt())
        assertTrue(decoded.samples.drop(3 * 882 * 2).all { it == 0.toShort() })
    }

    @Test fun uncachedSourcesAreDecodedAndUnavailableVoicesCannotBeSilentlyDropped() {
        val cached = mapOf(voice.source to decodeTimelineAudio(voice.source))
        val other = RasterAudioClip(AudioClip("second.wav", 0, 3), source(5513, 0 to 10000))
        val combined = timeline.copy(audio = listOf(voice, other))
        val mix = assertNotNull(combined.exportMix("wav", once, 24, TimelineTask(), cached))
        val pair = ShortArray(2)
        mix.mixInto(0, pair)
        assertContentEquals(shortArrayOf(21999, -21999), pair)

        val unavailable = RasterAudioClip(
            AudioClip("archive.flac", 0, 3), RasterAudioSource("fLaC".encodeToByteArray() + ByteArray(38)),
        )
        val missing = timeline.copy(audio = listOf(voice, unavailable))
        assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> {
            missing.exportMix("mov", once, 24, TimelineTask(), cached)
        }.issue)
        assertNull(missing.exportMix("mp4", once, 24, TimelineTask(), cached))
        val muted = unavailable.copy(clip = unavailable.clip.copy(muted = true))
        val safe = timeline.copy(audio = listOf(voice, muted))
        assertTrue(assertNotNull(safe.exportMix("mov", once, 24, TimelineTask(), cached)).hasAudio)
        assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> {
            timeline.copy(audio = listOf(muted)).exportMix("wav", once, 24, TimelineTask(), cached)
        }.issue)
    }

    @Test fun budgetsAndFormatChecksFailBeforePublicationAndKeepThePreviousDestination() {
        val mix = mix()
        val frame = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
        movie.writeText("old")
        val target = FileVersion.observe(movie)
        assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> {
            writeFrameSequence(target, order, 24) { frame }
        }.issue)
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            writeFrameSequence(target, order, 30, mix = mix) { frame }
        }.issue)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> {
            writeFrameSequence(target, order, 24, maxBytes = 44 + mix.sampleFrames(3) * 4, mix = mix) { frame }
        }.issue)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> {
            encodeFrames(movie, target, 3840, 2160, IntArray(130), 24, false, mix = mix) { _, _, _, _ -> fail() }
        }.issue)
        target.checkCurrent()
        assertEquals("old", movie.readText())
        assertEquals(listOf(movie), root.listFiles()!!.toList())
    }

    @Test fun cancelAndLateArrivalNeverPublishAPartialMovieOrSoundtrack() {
        val mix = mix()
        val frame = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
        for (file in listOf(wave, movie)) {
            lateinit var task: TimelineTask
            task = TimelineTask { done, _ -> if (done == 2) task.cancel() }
            val error = assertFailsWith<FileFailure> {
                writeFrameSequence(FileVersion.observe(file), order, 24, mix = mix, progress = task::report) { frame }
            }
            assertIs<TimelineCancelled>(error.cause)
            assertFalse(file.exists())
            assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
                writeFrameSequence(
                    FileVersion.observe(file), order, 24, mix = mix, beforePublish = { file.writeText("external") },
                ) { frame }
            }.issue)
            assertEquals("external", file.readText())
        }
        assertEquals(setOf(wave, movie), root.listFiles()!!.toSet())
    }
}
