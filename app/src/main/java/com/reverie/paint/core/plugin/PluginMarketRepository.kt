/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginMarketRepository.kt - 插件市场目录拉取、README/图片加载与 .revplugin 限额下载
 */
package com.reverie.paint.core.plugin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.reverie.paint.model.plugin.PluginMarketCatalog
import com.reverie.paint.model.plugin.PluginMarketParser
import com.reverie.paint.model.plugin.PluginMarketUrlValidator
import com.reverie.paint.model.plugin.PluginPackageLimits
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object PluginMarketRepository {

    const val OFFICIAL_PAGES_BASE =
        "https://reverienook.github.io/ReveriePaint-Plugins/"
    const val OFFICIAL_RAW_BASE =
        "https://raw.githubusercontent.com/ReverieNook/ReveriePaint-Plugins/main/"
    const val OFFICIAL_MARKET_INDEX_URL =
        "${OFFICIAL_PAGES_BASE}index.json"
    const val OFFICIAL_MARKET_FALLBACK_INDEX_URL =
        "${OFFICIAL_RAW_BASE}index.json"
    const val OFFICIAL_CONTRIBUTING_URL =
        "https://github.com/ReverieNook/ReveriePaint-Plugins/blob/main/CONTRIBUTING.md"

    private const val MAX_CATALOG_BYTES = 2 * 1024 * 1024
    private const val MAX_TEXT_BYTES = 256 * 1024
    private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun fetchCatalog(indexUrl: String): Result<PluginMarketCatalog> {
        val baseUrl = PluginMarketUrlValidator.normalizeOrNull(indexUrl)
            ?: return Result.failure(IllegalArgumentException("Invalid market URL"))
        val primary = fetchCatalogDirect(baseUrl)
        if (primary.isSuccess || baseUrl != OFFICIAL_MARKET_INDEX_URL) {
            return primary
        }
        // GitHub Pages 未启用或受限时自动回退到 raw.githubusercontent.com 并重写资源前缀
        return fetchCatalogDirect(
            OFFICIAL_MARKET_FALLBACK_INDEX_URL,
            rewritePrefixFrom = OFFICIAL_PAGES_BASE,
            rewritePrefixTo = OFFICIAL_RAW_BASE,
        )
    }

    private fun fetchCatalogDirect(
        baseUrl: String,
        rewritePrefixFrom: String? = null,
        rewritePrefixTo: String? = null,
    ): Result<PluginMarketCatalog> {
        // 绕过 CDN 缓存, 避免市场展示已更新但缓存未刷新的旧下载链接
        val sep = if ('?' in baseUrl) '&' else '?'
        val url = "${baseUrl}${sep}t=${System.currentTimeMillis()}"
        return fetchBoundedText(url, MAX_CATALOG_BYTES).mapCatching { rawBody ->
            val body = if (rewritePrefixFrom != null && rewritePrefixTo != null) {
                rawBody.replace(rewritePrefixFrom, rewritePrefixTo)
            } else {
                rawBody
            }
            PluginMarketParser.parseCatalog(body)
        }
    }

    fun fetchText(url: String): Result<String> {
        val validUrl = PluginMarketUrlValidator.normalizeOrNull(url)
            ?: return Result.failure(IllegalArgumentException("Invalid URL"))
        return fetchBoundedText(validUrl, MAX_TEXT_BYTES)
    }

    fun fetchBitmap(url: String, maxDimPx: Int = 640): Bitmap? {
        val validUrl = PluginMarketUrlValidator.normalizeOrNull(url) ?: return null
        val req = Request.Builder()
            .url(validUrl)
            .header("User-Agent", "ReveriePaint-Android")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body ?: return@use null
                val contentLen = body.contentLength()
                if (contentLen > MAX_IMAGE_BYTES) return@use null
                val bytes = readBoundedBytes(body.byteStream(), MAX_IMAGE_BYTES) ?: return@use null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null
                var sample = 1
                while (bounds.outWidth / sample > maxDimPx || bounds.outHeight / sample > maxDimPx) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }
        }.getOrNull()
    }

    fun downloadToTempFile(
        context: Context,
        url: String,
        callSlot: AtomicReference<Call?>,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<File> {
        val validUrl = PluginMarketUrlValidator.normalizeOrNull(url)
            ?: return Result.failure(IllegalArgumentException("Invalid download URL"))
        val temp = File(context.cacheDir, "plugin-market-${System.nanoTime()}.revplugin")
        val req = Request.Builder()
            .url(validUrl)
            .header("User-Agent", "ReveriePaint-Android")
            .build()
        val call = client.newCall(req)
        callSlot.set(call)
        return try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    temp.delete()
                    return Result.failure(IOException("HTTP ${resp.code}"))
                }
                val body = resp.body ?: run {
                    temp.delete()
                    return Result.failure(IOException("Empty response"))
                }
                val total = body.contentLength()
                if (total > PluginPackageLimits.MAX_TOTAL_BYTES) {
                    temp.delete()
                    return Result.failure(IOException("Package exceeds size limit"))
                }
                var downloaded = 0L
                val buf = ByteArray(16 * 1024)
                body.byteStream().use { input ->
                    FileOutputStream(temp).use { out ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            downloaded += n
                            if (downloaded > PluginPackageLimits.MAX_TOTAL_BYTES) {
                                throw IOException("Package exceeds size limit")
                            }
                            out.write(buf, 0, n)
                            onProgress(downloaded, total)
                        }
                    }
                }
                Result.success(temp)
            }
        } catch (e: Exception) {
            temp.delete()
            Result.failure(e)
        } finally {
            callSlot.compareAndSet(call, null)
        }
    }

    private fun fetchBoundedText(url: String, maxBytes: Int): Result<String> {
        val req = Request.Builder()
            .url(url)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("User-Agent", "ReveriePaint-Android")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IOException("Empty response")
                if (body.contentLength() > maxBytes) {
                    throw IOException("Response exceeds size limit")
                }
                val bytes = readBoundedBytes(body.byteStream(), maxBytes)
                    ?: throw IOException("Response exceeds size limit")
                bytes.toString(Charsets.UTF_8)
            }
        }
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
