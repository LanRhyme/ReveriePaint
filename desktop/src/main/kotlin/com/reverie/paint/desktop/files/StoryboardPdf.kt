// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.DesktopTypography
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.model.StoryboardFrame
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.font.LineBreakMeasurer
import java.awt.font.TextAttribute
import java.awt.font.TextLayout
import java.awt.geom.AffineTransform
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.text.AttributedString
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.roundToInt

/** A projection of visible shots, independent of the playhead, playback range, cycles, camera and onion skins. */
internal fun exportStoryboardPdf(
    destination: FileVersion, timeline: RasterTimeline, revision: Long, cellsPerPage: Int, task: TimelineTask,
    pageTitle: String, shotTitle: String,
): Unit = fileIO(FileError.WRITE) {
    fun checkSource() {
        task.checkActive()
        if (Core.info().revision != revision || Core.timeline() != timeline) fail(FileError.CHANGED)
    }
    if (!destination.path.toFile().extension.equals("pdf", ignoreCase = true)) fail(FileError.EXTENSION)
    if (cellsPerPage != 4 && cellsPerPage != 6) fail(FileError.LIMIT)
    checkSource()
    val doc = Core.info()
    val shots = timeline.storyboard?.shots(timeline).orEmpty()
    supported(shots.isNotEmpty())
    if (shots.size > SrtStoryboard.MAX_CUES) fail(FileError.LIMIT)
    val count = (shots.size + cellsPerPage - 1) / cellsPerPage
    atomicWriteChannel(destination, ::checkSource) { channel ->
        val page = StoryboardPage(cellsPerPage, doc.width, doc.height)
        val pdf = StoryboardPdfWriter(channel, count, page.width, page.height)
        repeat(count) { number ->
            val text = page.draw(number, pageTitle, shotTitle, shots, task)
            pdf.page(page.image, text, task)
        }
        pdf.finish()
        task.report(shots.size, shots.size)
    }
}

private fun String.numbered(n: Int) = replace("%1\$d", n.toString())

/** Android A4 dimensions and cell spacing in points. Only one 216 dpi page and one exposure live at a time. */
private class StoryboardPage(private val cells: Int, sourceWidth: Int, sourceHeight: Int) {
    val width = if (cells == 4) 842 else 595
    val height = if (cells == 4) 595 else 842
    private val margin = 26f
    private val gap = 16f
    private val rows = cells / 2
    private val captionHeight = if (cells == 4) 67f else 63f
    private val cellWidth = (width - 2 * margin - gap) / 2
    private val cellHeight = (height - 2 * margin - gap * (rows - 1)) / rows
    private val pictureHeight = cellHeight - captionHeight
    private val fit = minOf((cellWidth - 8f) / sourceWidth, (pictureHeight - 8f) / sourceHeight)
    private val scale = 3
    private val drawWidth = maxOf(1f / scale, sourceWidth * fit)
    private val drawHeight = maxOf(1f / scale, sourceHeight * fit)
    val image = BufferedImage(width * scale, height * scale, BufferedImage.TYPE_INT_RGB)
    private val preview = BufferedImage(
        (drawWidth * scale).roundToInt().coerceIn(1, sourceWidth),
        (drawHeight * scale).roundToInt().coerceIn(1, sourceHeight),
        BufferedImage.TYPE_INT_ARGB,
    )
    private val pixels = (preview.raster.dataBuffer as DataBufferInt).data

    fun draw(
        number: Int, pageTitle: String, shotTitle: String, shots: List<StoryboardFrame>, task: TimelineTask,
    ): String {
        val graphics = image.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, image.width, image.height)
            graphics.scale(scale.toDouble(), scale.toDouble())
            graphics.stroke = BasicStroke(0.8f)
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            val labels = StoryboardLabels(graphics, height)
            labels.header(pageTitle.numbered(number + 1), margin, 17f)
            for (slot in 0 until cells) {
                val index = number * cells + slot
                val shot = shots.getOrNull(index) ?: break
                task.report(index, shots.size)
                cell(graphics, labels, slot, shotTitle.numbered(index + 1), shot)
            }
            return labels.text.toString()
        } finally {
            graphics.dispose()
        }
    }

    private fun cell(graphics: Graphics2D, labels: StoryboardLabels, slot: Int, title: String, shot: StoryboardFrame) {
        val x = margin + slot % 2 * (cellWidth + gap)
        val y = margin + slot / 2 * (cellHeight + gap)
        labels.header(title, x, y + 11f)
        labels.caption(shot.cue.text, x, y + 15f, cellWidth, captionHeight - 15f)

        // renderTimelineAt supplies straight ARGB. Java2D composites it over the page's white background.
        transfer(Core.renderTimelineAt(shot.start, pixels, preview.width, preview.height))
        val left = x + (cellWidth - drawWidth) / 2
        val top = y + captionHeight + (pictureHeight - drawHeight) / 2
        val transform = AffineTransform.getTranslateInstance(left.toDouble(), top.toDouble())
        transform.scale(drawWidth.toDouble() / preview.width, drawHeight.toDouble() / preview.height)
        graphics.drawImage(preview, transform, null)
        graphics.color = Color(205, 205, 205)
        graphics.draw(Rectangle2D.Float(x, y + captionHeight, cellWidth, pictureHeight))
    }
}

private class StoryboardLabels(private val graphics: Graphics2D, private val pageHeight: Int) {
    val text = StringBuilder()
    private val header = DesktopTypography.sans.deriveFont(Font.BOLD, 9f)
    private val body = DesktopTypography.sans.deriveFont(10f)
    private val symbols by lazy {
        listOf("Segoe UI Symbol", "Noto Sans Symbols2", "DejaVu Sans")
            .map { Font(it, Font.PLAIN, body.size) }.filter { it.family != Font.DIALOG }
    }

    fun header(value: String, x: Float, baseline: Float) {
        if (value.isBlank()) return
        graphics.color = Color(70, 70, 70)
        val layout = TextLayout(styled(value, header).iterator, graphics.fontRenderContext)
        draw(layout, value, header.size, x, baseline)
    }

    fun caption(value: String, x: Float, y: Float, width: Float, height: Float) {
        // Three short printed lines must not force the shaper to process an entire long script.
        var limit = minOf(1024, value.length)
        if (limit > 0 && value[limit - 1].isHighSurrogate()) limit--
        val lines = value.substring(0, limit).replace('\t', ' ').lineSequence()
        graphics.color = Color.BLACK
        graphics.clip = Rectangle2D.Float(x, y, width, height)
        try {
            var row = 0
            for (line in lines) {
                if (line.isEmpty()) {
                    if (++row == 3) return
                    continue
                }
                val breaks = LineBreakMeasurer(
                    styled(line, body).iterator, BreakIterator.getLineInstance(Locale.ROOT), graphics.fontRenderContext,
                )
                while (breaks.position < line.length) {
                    val start = breaks.position
                    val layout = breaks.nextLayout(width)
                    val left = if (layout.isLeftToRight) x else x + width - layout.visibleAdvance
                    val baseline = y + row * 14.5f + layout.ascent
                    draw(layout, line.substring(start, breaks.position), body.size, left, baseline)
                    if (++row == 3) return
                }
            }
        } finally {
            graphics.clip = null
        }
    }

    private fun styled(value: String, primary: Font): AttributedString {
        val result = AttributedString(value)
        val fallback by lazy { DesktopTypography.bundled.deriveFont(primary.style, primary.size2D) }
        fun face(point: Int): Font {
            // Java2D may report coverage through a bitmap-only color emoji font but draw a zero-width glyph.
            if (point in 0x1f000..0x1faff) symbols.firstOrNull { it.canDisplay(point) }?.let { return it }
            return if (!primary.canDisplay(point) && fallback.canDisplay(point)) fallback else primary
        }
        // Whole font runs preserve shaping across code points and avoid a span for every CJK character.
        var start = 0
        var offset = 0
        var font = face(value.codePointAt(0))
        while (offset < value.length) {
            val point = value.codePointAt(offset)
            val next = face(point)
            if (font != next) {
                result.addAttribute(TextAttribute.FONT, font, start, offset)
                start = offset
                font = next
            }
            offset += Character.charCount(point)
        }
        result.addAttribute(TextAttribute.FONT, font, start, offset)
        return result
    }

    /** Preserve search and copy without embedding a system font or putting untrusted text in PDF operators. */
    private fun draw(layout: TextLayout, line: String, size: Int, x: Float, baseline: Float) {
        layout.draw(graphics, x, baseline)
        if (line.isBlank()) return
        // The invisible Helvetica 'x' has a width of half an em. Stretch it to this printed line.
        val width = maxOf(1f, 2f * layout.visibleAdvance / size)
        val actual = line.toByteArray(Charsets.UTF_16BE).toHexString()
        text.append("/Span << /ActualText <FEFF$actual> >> BDC BT /F1 $size Tf 3 Tr ")
        text.append("$width 0 0 1 $x ${pageHeight - baseline} Tm (x) Tj ET EMC\n")
    }
}
