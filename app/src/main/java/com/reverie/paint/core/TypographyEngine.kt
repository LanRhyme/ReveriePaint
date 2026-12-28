/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.layoutVerticalText
import kotlin.math.abs
import kotlin.math.ceil

/**
 * 文本排版与渲染核心引擎 (Typography Engine)
 * 统一管理字体、字距、行高、对齐方式测量与高质量位图渲染
 */
object TypographyEngine {

    fun createTypeface(
        family: String,
        fontPath: String? = null,
        isBold: Boolean = false,
        isItalic: Boolean = false,
        context: Context? = null,
    ): Typeface {
        val style = when {
            isBold && isItalic -> Typeface.BOLD_ITALIC
            isBold -> Typeface.BOLD
            isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val custom = FontManager.getTypeface(family, fontPath, context)
        return if (custom != null) {
            if (style != Typeface.NORMAL) Typeface.create(custom, style) else custom
        } else {
            val base = when (family) {
                "衬线体", "衬线", "serif", "system:serif" -> Typeface.SERIF
                "等宽体", "等宽", "monospace", "system:monospace" -> Typeface.MONOSPACE
                "手写体", "手写", "cursive", "system:cursive" -> Typeface.create("cursive", Typeface.NORMAL)
                "无衬线体", "黑体", "sans-serif", "system:sans" -> Typeface.SANS_SERIF
                else -> Typeface.DEFAULT
            }
            Typeface.create(base, style)
        }
    }

    fun createTextPaint(cfg: TypographyConfig, opacity: Double = 1.0, context: Context? = null): TextPaint {
        return TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = createTypeface(cfg.fontFamilyName, cfg.fontPath, cfg.isBold, cfg.isItalic, context)
            textSize = cfg.fontSize.coerceAtLeast(8f)
            isUnderlineText = cfg.isUnderline
            val parsedCol = try {
                Color.parseColor(cfg.textColor)
            } catch (_: Throwable) {
                Color.BLACK
            }
            val alpha = (opacity.coerceIn(0.0, 1.0) * 255).toInt()
            color = Color.argb(
                alpha,
                Color.red(parsedCol),
                Color.green(parsedCol),
                Color.blue(parsedCol),
            )
            if (cfg.fontSize > 0f) {
                letterSpacing = (cfg.letterSpacingSp / cfg.fontSize).coerceIn(-0.2f, 1.0f)
            }
        }
    }

    fun resolveTargetWidth(cfg: TypographyConfig): Int {
        return cfg.boxWidth.toInt().coerceAtLeast(maxOf(24, cfg.fontSize.toInt()))
    }

    fun createLayout(cfg: TypographyConfig, paint: TextPaint, width: Int): TypographyDrawLayout {
        if (cfg.isVertical) {
            return VerticalTypographyLayout(cfg, paint, width)
        }
        val align = when (cfg.alignment) {
            1 -> Layout.Alignment.ALIGN_CENTER
            2 -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        val displayText = if (cfg.isAllCaps) cfg.text.uppercase() else cfg.text
        val targetWidth = width.coerceAtLeast(24)
        val staticLayout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            StaticLayout.Builder.obtain(displayText, 0, displayText.length, paint, targetWidth)
                .setAlignment(align)
                .setLineSpacing(0f, cfg.lineHeightMultiplier.coerceIn(0.8f, 3.0f))
                .setIncludePad(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            StaticLayout(
                displayText,
                paint,
                targetWidth,
                align,
                cfg.lineHeightMultiplier.coerceIn(0.8f, 3.0f),
                0f,
                true,
            )
        }
        return HorizontalTypographyLayout(staticLayout)
    }

    /**
     * 将排版文本高精度渲染到位图并返回 (Bitmap, docLeft, docTop) 用于图层印制
     */
    fun renderToBitmap(
        cfg: TypographyConfig,
        opacity: Double = 1.0,
    ): Triple<Bitmap, Int, Int>? {
        if (cfg.text.isBlank()) return null
        val paint = createTextPaint(cfg, opacity)
        val targetW = resolveTargetWidth(cfg)
        val layout = createLayout(cfg, paint, targetW)
        val w = layout.width.coerceAtLeast(1)
        val h = layout.height.coerceAtLeast(1)

        val pad = 16
        val rot = cfg.rotationDeg

        if (abs(rot) < 0.05f) {
            val bmp = Bitmap.createBitmap(w + pad * 2, h + pad * 2, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.translate(pad.toFloat(), pad.toFloat())
            layout.draw(canvas)
            val docLeft = (cfg.posX - pad).toInt()
            val docTop = (cfg.posY - pad).toInt()
            return Triple(bmp, docLeft, docTop)
        }

        // 旋转排版处理
        val srcBmp = Bitmap.createBitmap(w + pad * 2, h + pad * 2, Bitmap.Config.ARGB_8888)
        val srcCanvas = Canvas(srcBmp)
        srcCanvas.translate(pad.toFloat(), pad.toFloat())
        layout.draw(srcCanvas)

        val matrix = Matrix()
        val cx = (w + pad * 2) / 2f
        val cy = (h + pad * 2) / 2f
        matrix.postRotate(rot, cx, cy)

        val rectF = RectF(0f, 0f, (w + pad * 2).toFloat(), (h + pad * 2).toFloat())
        matrix.mapRect(rectF)
        val outW = ceil(rectF.width()).toInt().coerceAtLeast(1)
        val outH = ceil(rectF.height()).toInt().coerceAtLeast(1)

        val rotBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val rotCanvas = Canvas(rotBmp)
        rotCanvas.translate(-rectF.left, -rectF.top)
        rotCanvas.concat(matrix)
        rotCanvas.drawBitmap(srcBmp, 0f, 0f, null)
        srcBmp.recycle()

        val docCenterX = cfg.posX + w / 2f
        val docCenterY = cfg.posY + h / 2f
        val left = (docCenterX - outW / 2f).toInt()
        val top = (docCenterY - outH / 2f).toInt()
        return Triple(rotBmp, left, top)
    }
}

/**
 * 统一排版布局接口 (支持水平 StaticLayout 与竖排直排布局)
 */
interface TypographyDrawLayout {
    val width: Int
    val height: Int
    fun draw(canvas: Canvas)
}

/**
 * 水平排版包装类
 */
class HorizontalTypographyLayout(private val staticLayout: StaticLayout) : TypographyDrawLayout {
    override val width: Int get() = staticLayout.width
    override val height: Int get() = staticLayout.height
    override fun draw(canvas: Canvas) = staticLayout.draw(canvas)
}

/**
 * 竖向排版布局类 (CJK 传统直排 / 现代竖排)
 */
class VerticalTypographyLayout(
    cfg: TypographyConfig,
    private val paint: TextPaint,
    @Suppress("UNUSED_PARAMETER") targetWidth: Int,
) : TypographyDrawLayout {
    private val layout = paint.fontMetrics.let { metrics ->
        layoutVerticalText(cfg, metrics.ascent, metrics.descent) { paint.measureText(it) }
    }

    override val width: Int get() = layout.width
    override val height: Int get() = layout.height

    override fun draw(canvas: Canvas) {
        for (glyph in layout.glyphs) {
            canvas.drawText(glyph.text, glyph.x, glyph.baseline, paint)
        }
    }
}
