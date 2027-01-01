/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.reverie.paint.core.brushstore.BrushIdentity
import com.reverie.paint.core.brushstore.ResourceDirs
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 笔刷预设缩略图的全局按字节预算 LRU 缓存 (~10 MB)。
 * 采用纯 Kotlin LinkedHashMap(accessOrder = true)，避免 JVM 单元测试中触碰未 mock 的 android.util.LruCache。
 */
object BrushThumbCache {
    private const val MAX_BYTES = 10 * 1024 * 1024
    private const val DEFAULT_MAX_PX = 128

    private val lock = Any()
    private val cache = LinkedHashMap<String, Pair<Bitmap, Int>>(64, 0.75f, true)
    private var totalBytes: Long = 0L

    private val emptyKeys = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val uiTrimmers = CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun registerUiTrimmer(trimmer: (aggressive: Boolean) -> Unit) {
        uiTrimmers.addIfAbsent(trimmer)
    }

    fun trimAllUiCaches(aggressive: Boolean) {
        for (trimmer in uiTrimmers) {
            runCatching { trimmer(aggressive) }
        }
    }

    fun getFast(key: String): Bitmap? {
        if (key.isBlank()) return null
        val cached = synchronized(lock) { cache[key]?.first }
        return if (cached != null && !cached.isRecycled) cached else null
    }

    fun isMarkedEmpty(key: String): Boolean = key.isNotBlank() && emptyKeys.contains(key)

    /** 探测尺寸和实际解码各开一次流。内置 .myb 的独立预览只随 APK 分发，磁盘图优先。 */
    internal fun thumbnailReader(
        key: String,
        preset: File,
        openAsset: ((String) -> InputStream)?,
    ): (() -> InputStream)? {
        val myPaint = preset.extension.equals("myb", ignoreCase = true)
        val image = if (myPaint) File(preset.parentFile, "${preset.nameWithoutExtension}_prev.png") else preset
        if (image.isFile && image.length() > 0L) return { image.inputStream() }
        if (!myPaint || openAsset == null) return null
        val name = preset.nameWithoutExtension
        if (name.isBlank() || key != BrushIdentity.builtinId(name)) return null
        val path = "${ResourceDirs.PRESETS_DIR_NAME}/${image.name}"
        return { openAsset(path) }
    }

    fun getFromFile(
        key: String,
        filePath: String,
        maxPx: Int = DEFAULT_MAX_PX,
        openAsset: ((String) -> InputStream)? = null,
    ): Bitmap? {
        if (key.isBlank() || filePath.isBlank() || maxPx <= 0) return null
        getFast(key)?.let { return it }
        if (emptyKeys.contains(key)) return null
        val open = thumbnailReader(key, File(filePath), openAsset)
        if (open == null) {
            emptyKeys.add(key)
            return null
        }

        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open().use { BitmapFactory.decodeStream(it, null, bounds) }
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) {
                emptyKeys.add(key)
                return null
            }

            var sample = 1
            var longest = maxOf(w, h)
            while (longest / 2 >= maxPx) {
                longest /= 2
                sample *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = open().use { BitmapFactory.decodeStream(it, null, opts) }
            if (decoded == null || decoded.isRecycled) {
                emptyKeys.add(key)
                return null
            }

            val finalBmp = if (decoded.width > maxPx || decoded.height > maxPx) {
                val scale = maxPx.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
                val dstW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val dstH = (decoded.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(decoded, dstW, dstH, true)
                if (scaled !== decoded) decoded.recycle()
                scaled
            } else {
                decoded
            }

            put(key, finalBmp)
            finalBmp
        } catch (_: FileNotFoundException) {
            emptyKeys.add(key)
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun put(key: String, bmp: Bitmap) {
        if (key.isBlank() || bmp.isRecycled) return
        emptyKeys.remove(key)
        val bytes = bmp.allocationByteCount.coerceAtLeast(1)
        synchronized(lock) {
            cache.remove(key)?.let { (_, oldBytes) -> totalBytes = (totalBytes - oldBytes).coerceAtLeast(0L) }
            cache[key] = bmp to bytes
            totalBytes += bytes
            evictToLocked(MAX_BYTES.toLong())
        }
    }

    fun invalidate(key: String) {
        if (key.isBlank()) return
        synchronized(lock) {
            cache.remove(key)?.let { (_, bytes) -> totalBytes = (totalBytes - bytes).coerceAtLeast(0L) }
        }
        emptyKeys.remove(key)
    }

    fun trim(aggressive: Boolean) {
        synchronized(lock) {
            if (aggressive) {
                cache.clear()
                totalBytes = 0L
            } else {
                evictToLocked((MAX_BYTES / 3).toLong())
            }
        }
        if (aggressive) {
            emptyKeys.clear()
        }
    }

    fun clear() {
        trim(aggressive = true)
    }

    private fun evictToLocked(limitBytes: Long) {
        val it = cache.entries.iterator()
        while (totalBytes > limitBytes && it.hasNext()) {
            val entry = it.next()
            totalBytes = (totalBytes - entry.value.second).coerceAtLeast(0L)
            it.remove()
        }
    }
}
