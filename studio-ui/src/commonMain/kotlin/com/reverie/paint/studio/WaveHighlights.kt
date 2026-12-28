// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.DistortionWavePalette
import com.reverie.paint.model.DistortionWaveStyle
import com.reverie.paint.model.WaveFront
import com.reverie.paint.model.WaveParticle
import com.reverie.paint.model.WaveRgb
import kotlin.math.max

/** Shared Compose path for the Android fallback and the desktop window. */
fun DrawScope.drawWaveFrame(
    wPx: Float,
    hPx: Float,
    density: Float,
    front: WaveFront,
    style: DistortionWaveStyle,
    palette: DistortionWavePalette,
    outBmp: ImageBitmap?,
    clipPathScratch: Path,
) {
    val dstSize = IntSize(wPx.toInt().coerceAtLeast(1), hPx.toInt().coerceAtLeast(1))
    val oxPx = front.originX * density
    val oyPx = front.originY * density
    val halfWPx = (front.boxHalfX + front.radius) * density
    val halfHPx = (front.boxHalfY + front.radius) * density
    val cornerPx = front.radius * density

    val aheadColor = with(palette.ahead) { Color(r, g, b) }

    when {
        !front.launched -> {
            if (outBmp != null) {
                drawImage(image = outBmp, dstOffset = IntOffset.Zero, dstSize = dstSize)
            }
            if (front.glow > 0.005f) {
                val cardHalfW = (front.cardHalfX + front.cardCornerRadius) * density
                val cardHalfH = (front.cardHalfY + front.cardCornerRadius) * density
                val auraExpand = (front.radius - front.cardCornerRadius + 10f).coerceAtLeast(4f) * density
                val cardR = front.cardCornerRadius * density
                // 裁剪卡片内部保持画面清晰, 柔和莫兰迪光晕贴合卡片外缘呼吸
                clipPathScratch.reset()
                clipPathScratch.addRoundRect(
                    RoundRect(
                        rect = Rect(
                            front.cardCenterX * density - cardHalfW,
                            front.cardCenterY * density - cardHalfH,
                            front.cardCenterX * density + cardHalfW,
                            front.cardCenterY * density + cardHalfH,
                        ),
                        cornerRadius = CornerRadius(cardR, cardR),
                    ),
                )
                clipPath(clipPathScratch, clipOp = ClipOp.Difference) {
                    val glowAlpha = (front.glow * 0.65f).coerceIn(0f, 0.7f)
                    drawRoundRect(
                        color = aheadColor.copy(alpha = glowAlpha),
                        topLeft = Offset(
                            front.cardCenterX * density - cardHalfW - auraExpand * 0.45f,
                            front.cardCenterY * density - cardHalfH - auraExpand * 0.45f,
                        ),
                        size = Size(
                            (cardHalfW + auraExpand * 0.45f) * 2f,
                            (cardHalfH + auraExpand * 0.45f) * 2f,
                        ),
                        cornerRadius = CornerRadius(cardR + auraExpand * 0.35f),
                        style = Stroke(width = (14f * density).coerceAtLeast(6f)),
                    )
                }
            }
        }

        !front.hasCleared && outBmp != null -> {
            clipPathScratch.reset()
            clipPathScratch.addRoundRect(
                RoundRect(
                    rect = Rect(oxPx - halfWPx, oyPx - halfHPx, oxPx + halfWPx, oyPx + halfHPx),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                ),
            )
            val op = if (front.reversing) ClipOp.Intersect else ClipOp.Difference
            clipPath(clipPathScratch, clipOp = op) {
                drawImage(
                    image = outBmp, dstOffset = IntOffset.Zero, dstSize = dstSize,
                    alpha = if (front.reversing) front.outgoingCoverMul.coerceIn(0f, 1f) else 1f,
                )
            }
        }
    }
    drawWaveHighlights(front, style, palette, density)
}

/** Shared Android fallback and desktop opening wave. No document pixels or screen snapshots are needed. */
fun DrawScope.drawWaveHighlights(
    front: WaveFront,
    style: DistortionWaveStyle,
    palette: DistortionWavePalette,
    density: Float,
) {
    val wPx = size.width
    val hPx = size.height
    val oxPx = front.originX * density
    val oyPx = front.originY * density
    val halfWPx = (front.boxHalfX + front.radius) * density
    val halfHPx = (front.boxHalfY + front.radius) * density
    val cornerPx = front.radius * density

    val primaryColor = (palette.colors.firstOrNull() ?: palette.ahead).toComposeColor()
    val aheadColor = palette.ahead.toComposeColor()
    val behindColor = palette.behind.toComposeColor()

    // 莫兰迪波前流光环 (显式按当前波前半径对齐渐变停点, 保证小卡片到全屏均呈现完整色带)
    if (front.launched && front.glow > 0.005f) {
        val bandAlpha = (front.glow * style.strength * 0.75f).coerceIn(0f, 0.85f)
        val bandWidth = (style.lead * 0.65f * density).coerceAtLeast(12f)
        val ringR = max(halfWPx, halfHPx).coerceAtLeast(1f)
        val totalR = (ringR + bandWidth * 0.65f).coerceAtLeast(2f)
        val innerStop = ((ringR - bandWidth * 0.65f) / totalR).coerceIn(0f, 0.90f)
        val behindStop = ((ringR - bandWidth * 0.22f) / totalR).coerceIn(innerStop, 0.93f)
        val crestStop = (ringR / totalR).coerceIn(behindStop, 0.96f)
        val aheadStop = ((ringR + bandWidth * 0.28f) / totalR).coerceIn(crestStop, 0.99f)
        val bandBrush = Brush.radialGradient(
            colorStops = arrayOf(
                innerStop to Color.Transparent,
                behindStop to behindColor.copy(alpha = bandAlpha * 0.55f),
                crestStop to primaryColor.copy(alpha = bandAlpha),
                aheadStop to aheadColor.copy(alpha = bandAlpha * 0.85f),
                1f to Color.Transparent,
            ),
            center = Offset(oxPx, oyPx),
            radius = totalR,
        )
        drawRoundRect(
            brush = bandBrush,
            topLeft = Offset(oxPx - halfWPx, oyPx - halfHPx),
            size = Size(halfWPx * 2f, halfHPx * 2f),
            cornerRadius = CornerRadius(cornerPx, cornerPx),
            style = Stroke(width = bandWidth),
        )
    }

    // 屏幕圆角边缘柔光 + 细线余韵
    if (front.rim > 0.005f) {
        val screenR = style.cornerRadius * density
        val rimStroke = style.rimWidth * 1.4f * density
        val rimAlpha = (front.rim * 0.55f).coerceIn(0f, 0.75f)
        drawRoundRect(
            color = primaryColor.copy(alpha = rimAlpha),
            topLeft = Offset(rimStroke * 0.25f, rimStroke * 0.25f),
            size = Size((wPx - rimStroke * 0.5f).coerceAtLeast(1f), (hPx - rimStroke * 0.5f).coerceAtLeast(1f)),
            cornerRadius = CornerRadius(screenR, screenR),
            style = Stroke(width = rimStroke),
        )
        val hairAlpha = (front.rim * style.hairlineOpacity * 0.75f).coerceIn(0f, 0.9f)
        val hairW = (style.hairlineWidth * density).coerceAtLeast(1f)
        drawRoundRect(
            color = Color.White.copy(alpha = hairAlpha),
            topLeft = Offset(hairW * 0.5f, hairW * 0.5f),
            size = Size((wPx - hairW).coerceAtLeast(1f), (hPx - hairW).coerceAtLeast(1f)),
            cornerRadius = CornerRadius(screenR, screenR),
            style = Stroke(width = hairW),
        )
    }
}

fun DrawScope.drawWaveParticles(
    particles: List<WaveParticle>,
    front: WaveFront,
    density: Float,
    posScratch: FloatArray,
) {
    if (particles.isEmpty()) return
    for (i in particles.indices) {
        val p = particles[i]
        val alpha = p.opacity(front)
        if (alpha <= 0.01f) continue
        p.positionInto(front, posScratch)
        val xPx = posScratch[0] * density
        val yPx = posScratch[1] * density
        if (xPx < -16f || yPx < -16f || xPx > size.width + 16f || yPx > size.height + 16f) continue
        drawCircle(
            color = Color.White.copy(alpha = alpha),
            radius = (p.sizeDp * 0.5f * density).coerceAtLeast(1f),
            center = Offset(xPx, yPx),
        )
    }
}

private fun WaveRgb.toComposeColor(): Color = Color(red = r, green = g, blue = b, alpha = 1f)
