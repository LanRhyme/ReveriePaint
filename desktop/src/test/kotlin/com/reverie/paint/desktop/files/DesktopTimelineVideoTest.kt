// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlin.test.*

class DesktopTimelineVideoTest {
    private val root = Files.createTempDirectory("video import ").toFile()
    private val video = File(root, "画面 01.MP4")

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun clip(count: Int = 3, fps: Int = 3): FileVersion {
        val image = BufferedImage(32, 16, BufferedImage.TYPE_INT_RGB)
        val colors = listOf(Color.RED, Color.GREEN, Color.BLUE)
        writeFrameSequence(FileVersion.observe(video), IntArray(count) { it % 3 }, fps) { i ->
            val graphics = image.createGraphics()
            try {
                graphics.color = colors[i]
                graphics.fillRect(0, 0, 32, 16)
            } finally {
                graphics.dispose()
            }
            image
        }
        return FileVersion.observe(video)
    }

    @Test fun samplesH264AtTheDocumentRateAndCentersTheImageWithoutStretching() {
        val source = clip()
        val colors = mutableListOf<Color>()
        val count = decodeTimelineMedia(listOf(source), 16, 16, 3, 3, TimelineTask()) { pixels ->
            assertEquals(0, pixels[3 * 16 + 12])
            assertEquals(0, pixels[12 * 16 + 12])
            assertEquals(255, pixels[4 * 16 + 12] ushr 24)
            colors += Color(pixels[8 * 16 + 8])
        }
        assertEquals(3, count)
        assertTrue(colors[0].red > 190 && colors[0].green < 60)
        assertTrue(colors[1].green > 190 && colors[1].blue < 60)
        assertTrue(colors[2].blue > 190 && colors[2].red < 60)
        source.checkCurrent()
    }

    @Test fun displayMatrixRotationIsAppliedBeforeFittingToTheCanvas() {
        clip()
        val data = video.readBytes()
        // An MP4 track's display transform is a 3x3 fixed-point matrix in tkhd.
        val marker = "tkhd".encodeToByteArray()
        val track = (4 until data.size - 80).first { i -> marker.indices.all { data[i + it] == marker[it] } }
        val position = track + if (data[track + 4].toInt() == 1) 56 else 44
        ByteBuffer.wrap(data).position(position)
            .putInt(0).putInt(-65536).putInt(0)
            .putInt(65536).putInt(0).putInt(0)
        video.writeBytes(data)
        val count = decodeTimelineMedia(listOf(FileVersion.observe(video)), 16, 16, 3, 3, TimelineTask()) {
            assertEquals(0, it[3])
            assertEquals(255, it[4] ushr 24)
            assertEquals(255, it[11] ushr 24)
            assertEquals(0, it[12])
        }
        assertEquals(3, count)
    }

    @Test fun repeatsOnlySelectedFramesAndCapsVideoSamplingAtSixtyFps() {
        val source = clip()
        val colors = mutableListOf<Color>()
        val count = decodeTimelineMedia(listOf(source), 64, 64, 120, 60, TimelineTask()) {
            colors += Color(it[32 * 64 + 32])
        }
        assertEquals(60, count)
        assertTrue(colors.first().red > 190 && colors.last().blue > 190)
    }

    @Test fun clipOrProjectLimitsRejectInsteadOfTruncating() {
        fun reject(source: FileVersion, fps: Int, max: Int) {
            var emitted = 0
            val issue = assertFailsWith<FileFailure> {
                decodeTimelineMedia(listOf(source), 32, 16, fps, max, TimelineTask()) { emitted++ }
            }
            assertEquals(FileError.LIMIT, issue.issue)
            assertEquals(0, emitted)
        }
        reject(clip(), 12, 11)
        reject(clip(count = 6, fps = 1), 60, 1000)
    }

    @Test fun rejectsMixedInputsAndIncompleteContainers() {
        val source = clip()
        assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> {
            decodeTimelineMedia(listOf(source, source), 16, 16, 10, 300, TimelineTask()) {}
        }.issue)
        video.writeBytes(video.readBytes().copyOf(48))
        assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> {
            decodeTimelineMedia(listOf(FileVersion.observe(video)), 16, 16, 10, 300, TimelineTask()) {}
        }.issue)
    }

    @Test fun cancelledVideoTransferDoesNotBlockTheNextAttempt() {
        val source = clip()
        val task = TimelineTask()
        val failure = assertFailsWith<FileFailure> {
            decodeTimelineMedia(listOf(source), 16, 16, 12, 12, task) { task.cancel() }
        }
        assertIs<TimelineCancelled>(failure.cause)
        assertEquals(3, decodeTimelineMedia(listOf(source), 16, 16, 3, 3, TimelineTask()) {})
    }
}
