/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.book3d

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.reverie.paint.model.Project
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 把一幅作品排进一张纸面位图: 纸面是暖白色, 作品等比居中并留一圈白边, 整本书共用同一个纸张比例。
 *
 * 位图在 IO 线程上生成, 交给渲染线程上传成贴图。
 */
internal object Book3dPageLoader {

    /** 当前对开附近用高清贴图, 允许放大看细节 */
    const val NEAR_MAX_DIM = 1280

    /** 远处的纸叠只需要看个轮廓 */
    const val FAR_MAX_DIM = 512

    private const val MARGIN_FRACTION = 0.06f
    private const val FILL_TOLERANCE = 0.01f
    private const val PAPER_COLOR = 0xFFFAF8F4.toInt()
    private val ZIP_EXTENSIONS = setOf("revp", "kra")

    /** 失败时返回 null, 渲染层会退回成一张空白纸 */
    fun loadPage(project: Project, paperAspect: Float, maxDim: Int): Bitmap? {
        val artwork = decodeArtwork(project, maxDim) ?: return null
        return composePage(artwork, paperAspect, maxDim)
    }

    /**
     * 封面: 底色 + 画集封面作品作为图版 + 画集名。作品缺失时只有底色与标题。
     */
    private fun pageSize(paperAspect: Float, pageDim: Int): Pair<Int, Int> =
        if (paperAspect >= 1f) {
            (pageDim / paperAspect).roundToInt().coerceAtLeast(1) to pageDim
        } else {
            pageDim to (pageDim * paperAspect).roundToInt().coerceAtLeast(1)
        }

    /** 解出作品原图 (已按 [maxDim] 降采样) */
    private fun decodeArtwork(project: Project, maxDim: Int): Bitmap? {
        val source = project.filePath.takeIf { it.isNotBlank() }?.let(::File)
        if (source != null && source.isFile && source.extension.lowercase() in ZIP_EXTENSIONS) {
            val fromArchive = runCatching {
                ZipFile(source).use { zip ->
                    val entry = zip.getEntry("preview.png") ?: zip.getEntry("thumbnail.png")
                    entry?.let { zip.getInputStream(it).use { stream -> stream.readBytes() } }
                }
            }.getOrNull()
            if (fromArchive != null) {
                decodeBytes(fromArchive, maxDim)?.let { return it }
            }
        }
        val preview = project.previewPath.takeIf { it.isNotBlank() }?.let(::File) ?: return null
        if (!preview.isFile) return null
        return runCatching { decodeFile(preview, maxDim) }.getOrNull()
    }

    private fun decodeFile(file: File, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private fun decodeBytes(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    /** 只按 2 的幂降采样, 保证结果不小于目标尺寸, 剩下的交给贴图采样 */
    private fun sampleSize(width: Int, height: Int, maxDim: Int): Int {
        val longest = max(width, height)
        var sample = 1
        while (longest / (sample * 2) >= maxDim) sample *= 2
        return sample
    }

    private fun composePage(artwork: Bitmap, paperAspect: Float, maxDim: Int): Bitmap {
        // 作品比例与纸张一致时直接铺满整页 (同比例画集不该留白边), 否则等比居中留一圈白边
        val artworkAspect = artwork.height.toFloat() / artwork.width.toFloat()
        val fills = abs(artworkAspect - paperAspect) <= paperAspect * FILL_TOLERANCE
        val marginFraction = if (fills) 0f else MARGIN_FRACTION
        // 纸面不放大作品: 纸面长边按作品分辨率反推, 作品只会被缩小排版
        val artworkLongest = max(artwork.width, artwork.height)
        val pageDim = min(maxDim, ceil(artworkLongest / (1f - 2f * marginFraction)).toInt())
            .coerceAtLeast(MIN_PAGE_DIM)
        val (pageWidth, pageHeight) = pageSize(paperAspect, pageDim)

        val page = Bitmap.createBitmap(pageWidth, pageHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(page)
        canvas.drawColor(PAPER_COLOR)
        val margin = min(pageWidth, pageHeight) * marginFraction
        val availableWidth = pageWidth - 2f * margin
        val availableHeight = pageHeight - 2f * margin
        val scale = min(availableWidth / artwork.width, availableHeight / artwork.height)
        val drawWidth = artwork.width * scale
        val drawHeight = artwork.height * scale
        val left = (pageWidth - drawWidth) / 2f
        val top = (pageHeight - drawHeight) / 2f
        canvas.drawBitmap(
            artwork,
            null,
            RectF(left, top, left + drawWidth, top + drawHeight),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        artwork.recycle()
        return page
    }

    private const val MIN_PAGE_DIM = 64
}
