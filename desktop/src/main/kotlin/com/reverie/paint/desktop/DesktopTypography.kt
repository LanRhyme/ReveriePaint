// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.unit.IntSize
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.desktopRasterLimits
import com.reverie.paint.document.MAX_LAYER_TEXT_ITEMS
import com.reverie.paint.document.MAX_TEXT_ITEM_LENGTH
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.layoutVerticalText
import com.reverie.paint.model.plugin.parseHexColor
import com.reverie.paint.model.textFontId
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.font.FontRenderContext
import java.awt.font.LineBreakMeasurer
import java.awt.font.TextAttribute
import java.awt.font.TextLayout
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.text.AttributedString
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/** Temporary straight-ARGB transfer plane for both off-screen draft projection and atomic layer replacement. */
internal object DesktopTypography {
    private val context = FontRenderContext(null, true, true)
    internal val bundled by lazy {
        val stream = checkNotNull(javaClass.getResourceAsStream("/fonts/LXGWWenKaiLite-Regular.ttf"))
        stream.use { Font.createFont(Font.TRUETYPE_FONT, it) }
    }
    private val available by lazy {
        GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames(Locale.ROOT).toSet()
    }

    // Some compact Windows runtimes enumerate physical fonts but their logical aliases lack even Latin glyphs.
    private fun logical(name: String, vararg alternatives: String): Font {
        val font = Font(name, Font.PLAIN, 1)
        if (font.canDisplayUpTo("Aa09") < 0) return font
        return alternatives.firstNotNullOfOrNull { family ->
            if (family in available) Font(family, Font.PLAIN, 1).takeIf { it.canDisplayUpTo("Aa09") < 0 } else null
        } ?: bundled
    }

    private val system by lazy { logical(Font.DIALOG, "Segoe UI", "Arial", "DejaVu Sans", "Liberation Sans") }
    internal val sans by lazy { logical(Font.SANS_SERIF, "Arial", "DejaVu Sans", "Liberation Sans") }
    private val serif by lazy { logical(Font.SERIF, "Times New Roman", "DejaVu Serif", "Liberation Serif") }
    internal val monospace by lazy {
        logical(Font.MONOSPACED, "Consolas", "Courier New", "DejaVu Sans Mono", "Liberation Mono")
    }
    private val cursive by lazy {
        val face = listOf("Segoe Script", "URW Chancery L", "Z003", "Comic Sans MS").firstOrNull { it in available }
        if (face != null) Font(face, Font.PLAIN, 1) else bundled
    }

    private fun family(name: String, imported: (String) -> Font?): Font = when (textFontId(name)) {
        "bundled:lxgw_wenkai" -> bundled
        "system:serif" -> serif
        "system:monospace" -> monospace
        "system:cursive" -> cursive
        "system:sans" -> sans
        "system:default" -> system
        // The host may look up a family ID in its own local catalog. Never open a project's fontPath.
        else -> imported(name) ?: system
    }

    fun measure(config: TypographyConfig): IntSize = measure(config) { null }

    fun measure(config: TypographyConfig, imported: (String) -> Font?): IntSize =
        layout(config, imported).size

    fun render(items: List<TypographyConfig>, width: Int, height: Int, opacity: Double): IntArray =
        render(items, width, height, opacity) { null }

    fun render(
        items: List<TypographyConfig>, width: Int, height: Int, opacity: Double, imported: (String) -> Font?,
    ): IntArray = (rasterize(items, width, height, opacity, imported).raster.dataBuffer as DataBufferInt).data

    fun rasterize(
        items: List<TypographyConfig>, width: Int, height: Int, opacity: Double, imported: (String) -> Font?,
    ): BufferedImage {
        require(desktopRasterLimits.fits(width, height, 1))
        require(items.size <= MAX_LAYER_TEXT_ITEMS && opacity.isFinite())
        // Android overrides the text color's alpha with the brush opacity, truncating to an eight-bit value.
        val alpha = (opacity.coerceIn(0.0, 1.0) * 255).toInt()
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        var remaining = Core.MAX_TEXT_PIXELS
        for (item in items) {
            require(item.text.length <= MAX_TEXT_ITEM_LENGTH)
            if (item.text.isBlank()) continue
            val box = layout(item, imported)
            remaining -= box.size.width * box.size.height
            require(remaining >= 0)
            val graphics = image.createGraphics()
            try {
                graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                graphics.setRenderingHint(
                    RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON,
                )
                val rgb = parseHexColor(item.textColor) ?: namedColor(item.textColor)
                graphics.color = Color((alpha shl 24) or (rgb and 0xffffff), true)
                // Same unrotated box and center as Android. Rotate glyphs directly into the clipped
                // destination, without allocating a second document-sized or rotated bitmap.
                val pad = 16
                if (abs(item.rotationDeg) < 0.05f) {
                    graphics.translate((item.posX - pad).toInt() + pad, (item.posY - pad).toInt() + pad)
                } else {
                    graphics.translate(item.posX.toDouble(), item.posY.toDouble())
                    val angle = Math.toRadians(item.rotationDeg.toDouble())
                    graphics.rotate(angle, box.size.width / 2.0, box.size.height / 2.0)
                }
                graphics.clipRect(-pad, -pad, box.size.width + 2 * pad, box.size.height + 2 * pad)
                for (run in box.runs) run.layout.draw(graphics, run.x, run.baseline)
            } finally {
                graphics.dispose()
            }
        }
        return image
    }

    private data class Run(val layout: TextLayout, val x: Float, val baseline: Float)
    private data class Box(val size: IntSize, val runs: List<Run>)

    private fun layout(config: TypographyConfig, imported: (String) -> Font?): Box {
        require(config.text.length <= MAX_TEXT_ITEM_LENGTH)
        require(config.fontSize in 8f..1024f && config.lineHeightMultiplier in 0.8f..3f)
        require(config.boxWidth in 24f..8192f && config.boxHeight in 0f..8192f)
        require(config.letterSpacingSp in -205f..1024f && config.alignment in 0..2)
        require(config.posX in -8192f..16384f && config.posY in -8192f..16384f)
        require(config.rotationDeg in -360f..360f)
        val font = Typesetter(config, family(config.fontFamilyName, imported))
        val box = if (config.isVertical) font.vertical() else font.horizontal()
        val (w, h) = box.size
        require(w in 1..Core.MAX_SIDE && h in 1..Core.MAX_SIDE && w * h <= Core.MAX_TEXT_PIXELS)
        return box
    }

    private class Typesetter(private val config: TypographyConfig, base: Font) {
        private val style = (if (config.isBold) Font.BOLD else 0) or (if (config.isItalic) Font.ITALIC else 0)
        private val tracking = (config.letterSpacingSp / config.fontSize).coerceIn(-0.2f, 1f)
        private fun styled(font: Font) = font.deriveFont(style, config.fontSize).deriveFont(
            mapOf(TextAttribute.KERNING to TextAttribute.KERNING_ON, TextAttribute.TRACKING to tracking),
        )

        private val primary = styled(base)
        private val fallback by lazy { styled(bundled) }
        private val logical by lazy { styled(system) }
        private val metrics = primary.getLineMetrics("Mg", context)

        private fun face(codePoint: Int) = when {
            primary.canDisplay(codePoint) -> primary
            fallback.canDisplay(codePoint) -> fallback
            else -> logical
        }

        /** Assign whole font runs so shaping can keep ligatures, combining marks and bidirectional text together. */
        private fun styledText(text: String): AttributedString {
            val result = AttributedString(text)
            var start = 0
            var offset = 0
            var font = face(text.codePointAt(0))
            while (offset < text.length) {
                val point = text.codePointAt(offset)
                val next = face(point)
                if (next != font) {
                    result.addAttribute(TextAttribute.FONT, font, start, offset)
                    start = offset
                    font = next
                }
                offset += Character.charCount(point)
            }
            result.addAttribute(TextAttribute.FONT, font, start, offset)
            if (config.isUnderline) result.addAttribute(TextAttribute.UNDERLINE, TextAttribute.UNDERLINE_ON)
            return result
        }

        fun vertical(): Box {
            val cache = mutableMapOf<String, TextLayout>()
            val layout = layoutVerticalText(config, -metrics.ascent, metrics.descent) { glyph ->
                cache.getOrPut(glyph) { TextLayout(styledText(glyph).iterator, context) }.advance
            }
            return Box(
                IntSize(layout.width, layout.height),
                layout.glyphs.map { Run(cache.getValue(it.text), it.x, it.baseline) },
            )
        }

        fun horizontal(): Box {
            val text = if (config.isAllCaps) config.text.uppercase() else config.text
            val width = config.boxWidth.toInt().coerceAtLeast(maxOf(24, config.fontSize.toInt()))
            val runs = mutableListOf<Run>()
            var top = 0f
            var bottom = 0f
            fun append(line: TextLayout?) {
                val ascent = line?.ascent ?: metrics.ascent
                val descent = line?.descent ?: metrics.descent
                val leading = line?.leading ?: metrics.leading
                if (line != null) {
                    val free = width - line.visibleAdvance
                    val x = when {
                        config.alignment == 1 -> free * 0.5f
                        (config.alignment == 2) == line.isLeftToRight -> free
                        else -> 0f
                    }
                    runs.add(Run(line, x, top + ascent))
                }
                bottom = top + ascent + descent
                require(bottom <= Core.MAX_SIDE)
                top += (ascent + descent + leading) * config.lineHeightMultiplier
            }
            for (paragraph in text.split('\n')) {
                if (paragraph.isEmpty()) {
                    append(null)
                    continue
                }
                val lines = LineBreakMeasurer(
                    styledText(paragraph).iterator, BreakIterator.getLineInstance(Locale.ROOT), context,
                )
                while (lines.position < paragraph.length) {
                    var end = lines.nextOffset(width.toFloat())
                    // A single glyph wider than the line can force a break after one UTF-16 code unit.
                    val split = end < paragraph.length && paragraph[end].isLowSurrogate()
                    if (split) end++
                    require(end > lines.position)
                    append(lines.nextLayout(if (split) Float.MAX_VALUE else width.toFloat(), end, false))
                    require(lines.position == end)
                }
            }
            return Box(IntSize(width, ceil(bottom).toInt()), runs)
        }
    }

    // Color.parseColor also accepts named colors in plugin-authored Android text layers.
    private fun namedColor(name: String): Int = when (name.lowercase()) {
        "darkgray", "darkgrey" -> 0x444444
        "gray", "grey" -> 0x888888
        "lightgray", "lightgrey" -> 0xcccccc
        "white" -> 0xffffff
        "red" -> 0xff0000
        "green", "lime" -> 0x00ff00
        "blue" -> 0x0000ff
        "yellow" -> 0xffff00
        "cyan", "aqua" -> 0x00ffff
        "magenta", "fuchsia" -> 0xff00ff
        "maroon" -> 0x800000
        "navy" -> 0x000080
        "olive" -> 0x808000
        "purple" -> 0x800080
        "silver" -> 0xc0c0c0
        "teal" -> 0x008080
        else -> 0
    }
}
