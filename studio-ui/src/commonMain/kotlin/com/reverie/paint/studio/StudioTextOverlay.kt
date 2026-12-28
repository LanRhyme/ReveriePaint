// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.SnapGuideType
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.TypographySnapGuide
import com.reverie.paint.model.layoutVerticalText
import com.reverie.paint.model.plugin.parseHexColor
import com.reverie.paint.model.textFontId
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.typography_empty_placeholder
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

/** Temporary label for an empty draft. Use this same size for pointer hit testing. */
class StudioTextPlaceholder(val size: IntSize, val draw: DrawScope.(Offset) -> Unit)

private class LoadedPrompt(val placeholder: StudioTextPlaceholder?)

@Composable
internal fun rememberStudioTextPlaceholder(
    config: TypographyConfig?,
    opacity: Float,
): StudioTextPlaceholder? {
    if (config == null || config.text.isNotEmpty()) return null
    val label = stringResource(Res.string.typography_empty_placeholder)
    // A drag or rotation only moves the measured label in the document.
    val display = config.copy(text = label, posX = 0f, posY = 0f, rotationDeg = 0f)
    val host = LocalStudioTextFonts.current
    val render = host?.placeholder
    if (render != null) {
        // The desktop renderer uses the same font metrics for the empty draft and committed text.
        // Key the result as well as the coroutine to avoid painting the previous font while loading.
        val result by key(host, display, opacity) {
            produceState<LoadedPrompt?>(null) { value = LoadedPrompt(render(display, opacity)) }
        }
        val loaded = result ?: return null
        loaded.placeholder?.let { return it }
    }
    val measurer = rememberTextMeasurer(cacheSize = 16)
    val family = rememberTextPreviewFont(host, textFontId(display.fontFamilyName))
    return remember(measurer, display, opacity, family) { measurer.measurePlaceholder(display, opacity, family) }
}

private fun TextMeasurer.measurePlaceholder(
    config: TypographyConfig,
    opacity: Float,
    family: FontFamily,
): StudioTextPlaceholder {
    // Font dimensions are document pixels. The canvas transform already includes zoom and display density.
    val density = Density(1f)
    val color = Color(parseHexColor(config.textColor) ?: 0xff000000.toInt())
    val style = TextStyle(
        color = color.copy(alpha = .45f * opacity.coerceIn(0f, 1f)),
        fontFamily = family,
        fontSize = config.fontSize.sp,
        fontWeight = if (config.isBold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (config.isItalic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = if (config.isUnderline) TextDecoration.Underline else TextDecoration.None,
        letterSpacing = (config.letterSpacingSp / config.fontSize).coerceIn(-.2f, 1f).em,
    )
    if (!config.isVertical) {
        val width = maxOf(24, config.fontSize.toInt(), config.boxWidth.toInt())
        val layout = measure(
            text = if (config.isAllCaps) config.text.uppercase() else config.text,
            style = style.copy(
                textAlign = when (config.alignment) {
                    1 -> TextAlign.Center
                    2 -> TextAlign.End
                    else -> TextAlign.Start
                },
                lineHeight = (config.fontSize * config.lineHeightMultiplier).sp,
            ),
            constraints = Constraints.fixedWidth(width),
            density = density,
        )
        return StudioTextPlaceholder(layout.size) { origin -> drawText(layout, topLeft = origin) }
    }

    val cache = mutableMapOf<String, TextLayoutResult>()
    fun glyph(text: String) = cache.getOrPut(text) { measure(text, style, density = density) }
    val metrics = glyph(config.text.take(1))
    val layout = layoutVerticalText(config, -metrics.firstBaseline, metrics.size.height - metrics.firstBaseline) {
        glyph(it).size.width.toFloat()
    }
    return StudioTextPlaceholder(IntSize(layout.width, layout.height)) { origin ->
        for (cell in layout.glyphs) {
            val run = cache.getValue(cell.text)
            drawText(run, topLeft = origin + Offset(cell.x, cell.baseline - run.firstBaseline))
        }
    }
}

/** Draw in document space. Nonempty drafts are already present in the layer projection. */
internal fun DrawScope.drawStudioTextOverlay(
    box: StudioTextBox,
    guides: List<TypographySnapGuide>,
    canvas: IntSize,
    accent: Color,
    placeholder: StudioTextPlaceholder? = null,
) {
    if (!box.valid || canvas.width <= 0 || canvas.height <= 0) return
    val unit = box.tapSlop / 8f // One dp in the picking coordinate system.
    val origin = Offset(box.config.posX, box.config.posY)
    val angle = if (abs(box.config.rotationDeg) > .01f) box.config.rotationDeg else 0f
    rotate(angle, pivot = box.center) {
        if (box.config.text.isEmpty() && placeholder != null) placeholder.draw(this, origin)
        drawRect(
            color = accent.copy(alpha = .85f),
            topLeft = origin,
            size = Size(box.size.width.toFloat(), box.size.height.toFloat()),
            style = Stroke(
                width = 1.2f * unit,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * unit, 4f * unit)),
            ),
        )
    }

    fun drawHandle(at: Offset) {
        drawCircle(Color.Black.copy(alpha = .7f), 7f * unit, at)
        drawCircle(accent, 5f * unit, at)
        drawCircle(Color.White, 2f * unit, at)
    }
    drawHandle(box.resizeHandle)
    drawLine(accent.copy(alpha = .7f), box.topCenter, box.rotateHandle, unit)
    drawHandle(box.rotateHandle)

    if (guides.isEmpty()) return
    val dashes = PathEffect.dashPathEffect(floatArrayOf(6f * unit, 4f * unit))
    for (guide in guides) {
        val p = guide.position
        if (!p.isFinite()) continue
        val center = guide.type == SnapGuideType.CENTER
        drawLine(
            color = if (center) accent else accent.copy(alpha = .55f),
            start = if (guide.isVertical) Offset(p, 0f) else Offset(0f, p),
            end = if (guide.isVertical) Offset(p, canvas.height.toFloat()) else Offset(canvas.width.toFloat(), p),
            strokeWidth = if (center) 1.5f * unit else unit,
            pathEffect = dashes,
        )
    }
}
