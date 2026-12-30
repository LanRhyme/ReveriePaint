// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * Skiko on desktop has no PDF document API. Keep the file format small and deterministic:
 * one opaque Flate image and a selectable text layer per page, with a classic cross-reference table.
 */
internal class StoryboardPdfWriter(
    source: FileChannel, count: Int, private val width: Int, private val height: Int,
) {
    private val channel = FrameChannel(source, 384L shl 20)
    private val output = Channels.newOutputStream(channel)
    private val offsets = ArrayList<Long>()
    // After the catalog, page tree and font, each page has four objects: page, content, image and image length.
    private val pages = IntArray(count) { 4 + 4 * it }

    init {
        write("%PDF-1.5\n%\u00e2\u00e3\u00cf\u00d3\n")
        record("/Type /Catalog /Pages 2 0 R")
        val children = pages.joinToString(" ") { "$it 0 R" }
        record("/Type /Pages /Count $count /Kids [$children]")
        record("/Type /Font /Subtype /Type1 /BaseFont /Helvetica")
    }

    private fun write(value: String) {
        output.write(value.toByteArray(Charsets.ISO_8859_1))
    }

    private fun begin() {
        offsets.add(channel.position())
        write("${offsets.size} 0 obj\n")
    }

    private fun record(body: String) {
        begin()
        write("<< $body >>\nendobj\n")
    }

    fun page(image: BufferedImage, text: String, task: TimelineTask) {
        val id = offsets.size + 1
        record(
            "/Type /Page /Parent 2 0 R /MediaBox [0 0 $width $height] " +
                "/Resources << /Font << /F1 3 0 R >> /XObject << /Im ${id + 2} 0 R >> >> /Contents ${id + 1} 0 R",
        )
        begin()
        val content = "q $width 0 0 $height 0 0 cm /Im Do Q\n$text"
        write("<< /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n")
        begin()
        write("<< /Type /XObject /Subtype /Image /Width ${image.width} /Height ${image.height} ")
        write("/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode /Length ${id + 3} 0 R >>\nstream\n")
        val start = channel.position()
        compress(image, task)
        val length = channel.position() - start
        write("\nendstream\nendobj\n")
        begin()
        write("$length\nendobj\n")
    }

    private fun compress(image: BufferedImage, task: TimelineTask) {
        val pixels = (image.raster.dataBuffer as DataBufferInt).data
        val row = ByteArray(image.width * 3)
        val deflater = Deflater(Deflater.BEST_SPEED)
        try {
            val stream = DeflaterOutputStream(output, deflater, 32 * 1024)
            var i = 0
            for (y in 0 until image.height) {
                if (y % 32 == 0) task.checkActive()
                var p = 0
                repeat(image.width) {
                    val color = pixels[i++]
                    row[p++] = (color ushr 16).toByte()
                    row[p++] = (color ushr 8).toByte()
                    row[p++] = color.toByte()
                }
                stream.write(row)
            }
            stream.finish()
        } finally {
            deflater.end()
        }
    }

    fun finish() {
        check(offsets.size == 3 + 4 * pages.size)
        val index = channel.position()
        val count = offsets.size + 1
        write("xref\n0 $count\n0000000000 65535 f \n")
        for (offset in offsets) write("${offset.toString().padStart(10, '0')} 00000 n \n")
        write("trailer\n<< /Size $count /Root 1 0 R >>\nstartxref\n$index\n%%EOF\n")
    }
}
