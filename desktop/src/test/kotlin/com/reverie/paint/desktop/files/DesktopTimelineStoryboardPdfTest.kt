// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterStoryboard
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.SrtCue
import java.io.File
import java.nio.file.Files
import java.util.zip.InflaterInputStream
import kotlin.test.*

class DesktopTimelineStoryboardPdfTest {
    private val root = Files.createTempDirectory("storyboard-").toFile()
    private val file = root.resolve("分镜 1.PDF")
    private val red = 0xffaa1122.toInt()
    private val blue = 0x800000ff.toInt()
    private val green = 0xff12ab34.toInt()

    @AfterTest fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun board(frames: List<Int>, vararg captions: String): RasterStoryboard {
        val cues = captions.mapIndexed { i, value -> SrtCue(250L * i, 250L * i + 100, value) }
        return RasterStoryboard(cues, frames, 10, 0, frames.isNotEmpty())
    }

    private fun install(script: RasterStoryboard?, keys: List<Int> = listOf(0, 2)) {
        val track = RasterTrack(0, keys.map { RasterKeyframe(it) })
        val timeline = RasterTimeline(24, 0, 0, 0, listOf(track), customRange = true, storyboard = script)
        fun pixels(time: Int) = IntArray(32) {
            when (time) {
                0 -> red
                2, 5 -> blue
                8 -> green
                else -> 0
            }
        }
        assertTrue(Core.replaceTimeline(
            8, 4, listOf(LayerInfo(0, "Board", true, 255)), arrayOf(pixels(0)),
            0, arrayOfNulls(1), emptyList(), emptyArray(), timeline, { pixels(it.time) },
        ))
        assertEquals(script, Core.timeline()?.storyboard)
    }

    private fun export(
        slots: Int = 4, task: TimelineTask = TimelineTask(), revision: Long = Core.info().revision,
        target: File = file,
    ) = exportStoryboardPdf(
        FileVersion.observe(target), assertNotNull(Core.timeline()), revision, slots, task,
        "分镜表 · 第 %1\$d 页", "分镜 %1\$d",
    )

    @Test fun landscapeIncludesOnlyVisibleShotsAndReusesNeitherCaptionsNorPixelsOnTheLastPage() {
        val times = listOf(0, -1, 2, 4, 6, 8)
        val caption = "序幕 🖌 (A) </Span>"
        val script = board(times, caption, "hidden", "a\nb\nc\ndiscarded", "", "終".repeat(2048), "End")
        install(script, times.filter { it >= 0 })
        val revision = Core.info().revision
        val snapshot = Core.timeline()
        val progress = mutableListOf<Int>()
        export(task = TimelineTask { done, total ->
            assertEquals(5, total)
            progress.add(done)
        })
        assertEquals((0..5).toList(), progress)
        assertEquals(snapshot, Core.timeline())
        assertEquals(revision, Core.info().revision)
        val pdf = Pdf(file, width = 842, height = 595, pageCount = 2)
        val first = listOf("分镜表 · 第 1 页", "分镜 1", caption, "分镜 2", "a", "b", "c")
        assertEquals(first, pdf.lines.take(7))
        assertEquals(listOf("分镜表 · 第 2 页", "分镜 5", "End"), pdf.lines.takeLast(3))
        assertFalse("hidden" in pdf.lines || "discarded" in pdf.lines)
        assertEquals(3, pdf.lines.count { it.startsWith("終") })
        assertFalse(caption in pdf.raw)
        pdf.page(0).run {
            assertEquals(0xaa1122, rgb(219, 191))
            assertEquals(0x7f7fff, rgb(622, 191))
            assertEquals(0xffffff, rgb(219, 471))
            assertTrue((41..56).any { y -> (26..46).any { x -> rgb(x, y) < 0x999999 } })
        }
        pdf.page(1).run {
            assertEquals(0x12ab34, rgb(219, 191))
            assertEquals(0xffffff, rgb(622, 191))
        }
    }

    @Test fun portraitUsesLegacyMillisecondsAndHoldsExposuresBeyondThePlaybackRange() {
        install(board(emptyList(), "A", "B", "C", "🙂", "E", ""), listOf(0, 5))
        export(6)
        val pdf = Pdf(file, width = 595, height = 842, pageCount = 1)
        assertTrue("🙂" in pdf.lines)
        assertEquals("分镜 6", pdf.lines.last())
        pdf.page(0).run {
            assertEquals(0xaa1122, rgb(158, 184))
            assertEquals(0xaa1122, rgb(437, 184)) // 250 ms at the script's 10 fps still holds key 0.
            assertEquals(0x7f7fff, rgb(158, 452))
            assertEquals(0x7f7fff, rgb(437, 721))
            assertEquals(0xffffff, rgb(158, 104)) // Letterbox area above the 2:1 frame.
        }
    }

    @Test fun noBlankPdfAndNoOverwriteOnBadOptionsOrRevision() {
        install(null)
        file.writeText("old")
        assertEquals(FileError.FEATURES, assertFailsWith<FileFailure> { export() }.issue)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { export(5) }.issue)
        assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> { export(target = root.resolve("x.png")) }.issue)
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> { export(revision = -1L) }.issue)
        assertEquals("old", file.readText())
        assertEquals(listOf(file), root.listFiles()!!.toList())
    }

    @Test fun cancellationAndLateChangesDiscardTheUnpublishedPdf() {
        install(board(listOf(0, 2), "One", "Two"))
        file.writeText("old")
        lateinit var task: TimelineTask
        task = TimelineTask { done, _ -> if (done == 1) task.cancel() }
        assertIs<TimelineCancelled>(assertFailsWith<FileFailure> { export(task = task) }.cause)
        assertEquals("old", file.readText())
        val seek = TimelineTask { done, total -> if (done == total) assertTrue(Core.seekTimeline(2)) }
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> { export(task = seek) }.issue)
        assertEquals("old", file.readText())
        val change = TimelineTask { done, total -> if (done == total) file.writeText("external edit") }
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> { export(task = change) }.issue)
        assertEquals("external edit", file.readText())
        assertEquals(listOf(file), root.listFiles()!!.toList())
    }

    /** Read fixture objects by their actual xref positions. Independently inflate the declared image data. */
    private class Pdf(file: File, val width: Int, val height: Int, pageCount: Int) {
        private val bytes = file.readBytes()
        val raw = bytes.toString(Charsets.ISO_8859_1)
        private val xref = raw.substringAfterLast("startxref\n").substringBefore('\n').toInt()
        private val offsets = raw.substring(xref).lines().drop(2).takeWhile { it != "trailer" }.map {
            it.substringBefore(" ").toInt()
        }
        val lines = Regex("/ActualText <FEFF([a-fA-F0-9]+)>").findAll(raw).map {
            it.groupValues[1].hexToByteArray().toString(Charsets.UTF_16BE)
        }.toList()

        init {
            assertTrue(raw.startsWith("%PDF-1.5\n"))
            assertTrue(raw.startsWith("xref\n", xref))
            assertEquals(4 + 4 * pageCount, offsets.size)
            for (i in 1 until offsets.size) assertTrue(raw.startsWith("$i 0 obj\n", offsets[i]))
            assertTrue("/Type /Pages /Count $pageCount " in raw)
            assertEquals(pageCount, raw.split("/MediaBox [0 0 $width $height]").size - 1)
        }

        fun page(index: Int): Bitmap {
            val id = 6 + 4 * index
            val start = raw.indexOf("\nstream\n", offsets[id]) + 8
            val length = raw.substring(offsets[id + 1]).lineSequence().elementAt(1).toInt()
            assertTrue(raw.startsWith("\nendstream\n", start + length))
            val pixels = InflaterInputStream(bytes.inputStream(start, length)).use { input ->
                val expected = width * height * 3 * 3 * 3
                val image = input.readNBytes(expected)
                assertEquals(expected, image.size)
                assertEquals(-1, input.read())
                image
            }
            return Bitmap(width, pixels)
        }
    }

    private class Bitmap(val width: Int, val pixels: ByteArray) {
        fun rgb(x: Int, y: Int): Int {
            val start = (3 * y * 3 * width + 3 * x) * 3
            fun component(offset: Int) = pixels[start + offset].toInt() and 255
            return (component(0) shl 16) or (component(1) shl 8) or component(2)
        }
    }
}
