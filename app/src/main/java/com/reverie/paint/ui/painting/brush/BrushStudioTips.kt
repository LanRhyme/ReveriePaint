/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.reverie.paint.R
import com.reverie.paint.core.brushstore.ResourceDirs
import com.reverie.paint.model.decodeBrushPattern
import com.reverie.paint.model.decodeBrushTip
import com.reverie.paint.studio.BrushPatternItem
import com.reverie.paint.studio.PaintingPatternPicker
import com.reverie.paint.studio.PaintingPatternThumbnail
import com.reverie.paint.studio.brushPatternItems
import com.reverie.paint.studio.brushTipItems
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

typealias BrushTipItem = BrushPatternItem

internal object BrushTipDecoder {
    private const val MAX_CACHE_BYTES = 12 * 1024 * 1024
    private val cache = object : android.util.LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    init {
        com.reverie.paint.core.BrushThumbCache.registerUiTrimmer { aggressive ->
            trim(aggressive)
        }
    }

    fun trim(aggressive: Boolean) {
        if (aggressive) cache.evictAll() else cache.trimToSize(MAX_CACHE_BYTES / 3)
    }

    /**
     * @param maxSize 目标最长边 (px)。笔尖库网格里一张只有 64dp, 让它按 2048px
     *                全尺寸解码纯属浪费；传 0 表示要原尺寸 (试画板要真实笔尖形状)。
     */
    fun loadTip(context: Context, filename: String, maxSize: Int = 0): Bitmap? {
        if (filename.isBlank()) return null
        val key = "$filename@$maxSize"
        cache.get(key)?.let { if (!it.isRecycled) return it }

        val bmp = runCatching {
            val internalFile = File(ResourceDirs.tips(context.filesDir), filename)
            val stream = if (internalFile.exists()) {
                internalFile.inputStream()
            } else {
                context.assets.open("brushes/$filename")
            }
            stream.use { s ->
                if (filename.endsWith(".png", true) || filename.endsWith(".jpg", true) ||
                    filename.endsWith(".jpeg", true)
                ) {
                    decodeScaled(s.readBytes(), maxSize)
                } else if (filename.endsWith(".gbr", true) || filename.endsWith(".gih", true)) {
                    val pipe = filename.endsWith(".gih", true)
                    decodeBrushTip(s.readBytes(), pipe, if (maxSize > 0) maxSize else Int.MAX_VALUE)?.let {
                        Bitmap.createBitmap(it.argb, it.width, it.height, Bitmap.Config.ARGB_8888)
                    }
                } else {
                    null
                }
            }
        }.getOrNull()
        if (bmp != null) cache.put(key, bmp)
        return bmp
    }

    /** [BitmapFactory] 两遍解码: 先量尺寸, 再按 inSampleSize 降采样。 */
    private fun decodeScaled(bytes: ByteArray, maxSize: Int): Bitmap? {
        if (maxSize <= 0) return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxSize)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun sampleSizeFor(width: Int, height: Int, maxSize: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= maxSize) {
            longest /= 2
            sample *= 2
        }
        return sample
    }
}

/**
 * 笔尖库清单构建 (IO 线程): 只产出文件名与显示名, 不碰像素。
 */
internal fun buildTipItems(context: Context): List<BrushTipItem> {
    val custom = ResourceDirs.tips(context.filesDir).listFiles().orEmpty().filter { it.isFile }
        .associate { it.name to context.getString(R.string.brush_studio_tip_custom_prefix, it.nameWithoutExtension) }
    val files = runCatching { context.assets.list("brushes")?.toList() }.getOrNull().orEmpty()
    return brushTipItems(files.filterNot { it.endsWith(".svg", true) }, custom)
}

@Composable
internal fun TipThumb(filename: String, contentDescription: String?) {
    val context = LocalContext.current
    PaintingPatternThumbnail(filename, contentDescription) {
        withContext(Dispatchers.IO) {
            BrushTipDecoder.loadTip(context, it, TIP_THUMB_MAX)?.asImageBitmap()
        }
    }
}

typealias PatternItem = BrushPatternItem

internal object BrushPatternDecoder {
    private const val MAX_CACHE_BYTES = 12 * 1024 * 1024
    private val cache = object : android.util.LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    init {
        com.reverie.paint.core.BrushThumbCache.registerUiTrimmer { aggressive ->
            trim(aggressive)
        }
    }

    fun trim(aggressive: Boolean) {
        if (aggressive) cache.evictAll() else cache.trimToSize(MAX_CACHE_BYTES / 3)
    }

    fun loadPattern(context: Context, filename: String, maxSize: Int): Bitmap? {
        if (filename.isBlank()) return null
        val key = "$filename@$maxSize"
        cache.get(key)?.let { if (!it.isRecycled) return it }

        val bmp = runCatching {
            val internalFile = File(ResourceDirs.patterns(context.filesDir), filename)
            val stream = if (internalFile.exists()) {
                internalFile.inputStream()
            } else {
                context.assets.open("patterns/$filename")
            }
            stream.use { s ->
                val bytes = s.readBytes()
                if (filename.endsWith(".pat", true)) {
                    decodeBrushPattern(bytes, maxSize)?.let {
                        Bitmap.createBitmap(it.argb, it.width, it.height, Bitmap.Config.ARGB_8888)
                    }
                } else {
                    decodeScaled(bytes, maxSize)
                }
            }
        }.getOrNull()
        if (bmp != null) cache.put(key, bmp)
        return bmp
    }

    private fun decodeScaled(bytes: ByteArray, maxSize: Int): Bitmap? {
        if (maxSize <= 0) return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxSize)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun sampleSizeFor(width: Int, height: Int, maxSize: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= maxSize) {
            longest /= 2
            sample *= 2
        }
        return sample
    }
}

internal fun buildPatternItems(context: Context): List<PatternItem> {
    val custom = ResourceDirs.patterns(context.filesDir).listFiles().orEmpty()
        .filter { it.isFile }
        .associate { file ->
            file.name to context.getString(R.string.brush_studio_pattern_custom_prefix, file.nameWithoutExtension)
        }
    val builtins = runCatching { context.assets.list("patterns")?.toList() }.getOrNull().orEmpty()
    return brushPatternItems(builtins, custom)
}

@Composable
internal fun PatternThumb(filename: String, contentDescription: String?) {
    val context = LocalContext.current
    PaintingPatternThumbnail(filename, contentDescription) {
        withContext(Dispatchers.IO) {
            BrushPatternDecoder.loadPattern(context, it, TIP_THUMB_MAX)?.asImageBitmap()
        }
    }
}

@Composable
internal fun BrushPatternPickerModal(
    allPatterns: List<PatternItem>,
    currentPattern: String,
    onSelectPattern: (String) -> Unit,
    onImportPattern: () -> Unit,
    onDismiss: () -> Unit,
    textMain: Color,
    textSub: Color,
) {
    PaintingPatternPicker(allPatterns, currentPattern, onSelectPattern, onDismiss, onImportPattern, textMain, textSub) {
        PatternThumb(it.filename, it.name)
    }
}
