// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.AnimationExportModel
import com.reverie.paint.studio.TimelapseExportOptions
import com.reverie.paint.studio.TimelapseFormat
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import kotlin.math.abs
import kotlin.math.roundToInt

/** Runs in the recording queue. The selected last frame sets the output aspect ratio, even after a crop. */
internal fun exportTimelapse(
    store: DesktopTimelapseStore,
    destination: FileVersion,
    options: TimelapseExportOptions,
    author: String,
    task: TimelineTask = TimelineTask(),
): Unit = fileIO(FileError.WRITE) {
    if (!destination.path.toFile().extension.equals(options.format.name, ignoreCase = true)) fail(FileError.EXTENSION)
    if (!options.valid(store.stats().count)) fail(FileError.LIMIT)
    destination.checkCurrent()
    val order = options.sampleOrder()
    task.report(0, order.size)
    val (baseW, baseH) = store.dimensions(options.end)
    val (width, height) = AnimationExportModel.exportDimensions(baseW, baseH, options.scale, options.format.name)
    checkCanvas(width, height)
    val frame = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    val stamp = if (options.showWatermark) frame.makeWatermark(author) else null
    var previous = -1
    writeFrameSequence(
        destination, order,
        fps = if (options.format == TimelapseFormat.ZIP) 12 else options.fps,
        beforePublish = {
            task.checkActive()
            store.checkCurrent()
            task.checkActive()
        },
        progress = task::report,
        zipName = { i, digits -> "frame_" + i.toString().padStart(digits, '0') + ".png" },
    ) { index ->
        task.checkActive()
        if (index != previous) {
            val source = store.read(index)
            task.checkActive()
            frame.fitFrame(source, stamp)
            previous = index
        }
        frame
    }
}

/** Validated inclusive range. Keep both endpoints when changing duration, then hold exactly one second. */
internal fun TimelapseExportOptions.sampleOrder(): IntArray {
    val total = outputFrames
    val active = total - if (holdEndFrames) fps else 0
    val span = (active - 1).coerceAtLeast(1)
    return IntArray(total) { step ->
        when {
            step >= active -> end
            durationSec == 0 -> start + step
            else -> start + ((step.toLong() * (end - start) + span / 2) / span).toInt()
        }
    }
}

private fun BufferedImage.fitFrame(source: BufferedImage, stamp: BufferedImage?) {
    val ratio = minOf(width.toDouble() / source.width, height.toDouble() / source.height)
    val sameAspect = abs(source.width.toDouble() / source.height - width.toDouble() / height) < .005
    val w = if (sameAspect) width else (source.width * ratio).roundToInt().coerceIn(1, width)
    val h = if (sameAspect) height else (source.height * ratio).roundToInt().coerceIn(1, height)
    val g = createGraphics()
    try {
        if (w < width || h < height) {
            g.color = Color.BLACK
            g.fillRect(0, 0, width, height)
        }
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(source, (width - w) / 2, (height - h) / 2, w, h, null)
        if (stamp != null) {
            val scale = minOf(1.0, width.toDouble() / stamp.width, height.toDouble() / stamp.height)
            val sw = (stamp.width * scale).roundToInt().coerceAtLeast(1)
            val sh = (stamp.height * scale).roundToInt().coerceAtLeast(1)
            g.drawImage(stamp, width - sw, height - sh, sw, sh, null)
        }
    } finally {
        g.dispose()
    }
}

/** Render only the opted-in display name, never the profile's contact details or a source path. */
private fun BufferedImage.makeWatermark(author: String): BufferedImage {
    val name = author.trim().take(128).filterNot(Char::isISOControl)
    val text = if (name.isEmpty()) "ReveriePaint" else "© $name · ReveriePaint"
    val size = maxOf(11, (minOf(width, height) * .022).roundToInt())
    val font = Font(Font.SANS_SERIF, Font.BOLD, size)
    val measure = createGraphics()
    val metrics = try {
        measure.getFontMetrics(font)
    } finally {
        measure.dispose()
    }
    val inset = (size * .65).roundToInt()
    val margin = (size * .75).roundToInt()
    val w = metrics.stringWidth(text) + 2 * inset
    val h = metrics.height + size / 2
    val stamp = BufferedImage(w + margin, h + margin, BufferedImage.TYPE_INT_ARGB)
    val g = stamp.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(20, 19, 24, 102)
        g.fillRoundRect(0, 0, w, h, inset, inset)
        g.font = font
        val baseline = size / 4 + metrics.ascent
        g.color = Color(0, 0, 0, 153)
        g.drawString(text, inset, baseline + 1)
        g.color = Color(255, 255, 255, 230)
        g.drawString(text, inset, baseline)
    } finally {
        g.dispose()
    }
    return stamp
}
