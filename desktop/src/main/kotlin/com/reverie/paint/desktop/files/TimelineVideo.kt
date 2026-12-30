// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.files.TimelineVideoWorker as Worker
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import kotlin.math.roundToInt

internal fun decodeTimelineVideo(source: FileVersion, output: TimelineMediaSink) {
    val limit = minOf(output.maxFrames, Worker.MAX_FRAMES)
    output.task.checkActive()
    source.checkCurrent()
    val bytes = source.sizeBytes ?: fail(FileError.CHANGED)
    if (bytes > Worker.MAX_BYTES) fail(FileError.LIMIT)
    val arguments = intArrayOf(bytes.toInt(), minOf(60, output.fps), limit)
    TimelineCodec.VIDEO.decode(arguments, output.task::checkActive, source.path.toFile()) { pipe ->
        val count = pipe.number()
        if (count > limit) fail(FileError.LIMIT)
        output.begin(count)
        val width = pipe.number()
        val height = pipe.number()
        val turns = pipe.number()
        valid(turns in 0..3)
        if (width !in 1..Worker.MAX_SIDE || height !in 1..Worker.MAX_SIDE ||
            width.toLong() * height > Worker.MAX_PIXELS
        ) fail(FileError.LIMIT)
        checkCanvas(width, height)
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val rgb = ByteArray(width * height * 3)
        val pixels = (image.raster.dataBuffer as DataBufferInt).data
        var remaining = count
        while (remaining > 0) {
            val copies = pipe.number()
            valid(copies in 1..remaining)
            pipe.read { readFully(rgb) }
            var i = 0
            for (p in pixels.indices) {
                val red = rgb[i++] + 128
                val green = rgb[i++] + 128
                val blue = rgb[i++] + 128
                pixels[p] = (red shl 16) or (green shl 8) or blue
            }
            output.placeVideo(image, turns)
            repeat(copies) { output.send() }
            remaining -= copies
        }
    }
}

private fun TimelineMediaSink.placeVideo(source: BufferedImage, turns: Int) {
    val swap = turns % 2 != 0
    val w = if (swap) source.height else source.width
    val h = if (swap) source.width else source.height
    val scale = minOf(width.toDouble() / w, height.toDouble() / h)
    val drawW = (w * scale).roundToInt().coerceIn(1, width)
    val drawH = (h * scale).roundToInt().coerceIn(1, height)
    val g = canvas.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.translate((width - drawW) / 2, (height - drawH) / 2)
        when (turns) {
            1 -> g.translate(drawW, 0)
            2 -> g.translate(drawW, drawH)
            3 -> g.translate(0, drawH)
        }
        g.rotate(turns * Math.PI / 2)
        if (swap) g.drawImage(source, 0, 0, drawH, drawW, null)
        else g.drawImage(source, 0, 0, drawW, drawH, null)
    } finally {
        g.dispose()
    }
}
