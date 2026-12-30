/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import com.reverie.paint.core.ImageImportHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageImportTest {

    @Test
    fun `computeSampleSize maintains dimension within limit`() {
        // Under limit: no downsampling
        assertEquals(1, ImageImportHelper.computeSampleSize(4000, 3000, 8192))
        assertEquals(1, ImageImportHelper.computeSampleSize(8192, 8192, 8192))

        // Exceeding limit: power of 2 downsampling
        assertEquals(2, ImageImportHelper.computeSampleSize(12000, 8000, 8192))
        assertEquals(2, ImageImportHelper.computeSampleSize(8193, 1000, 8192))
        assertEquals(4, ImageImportHelper.computeSampleSize(20000, 30000, 8192))
    }

    @Test
    fun `computeSafeSampleSize never exceeds dimension or heap budget`() {
        val heap = 256L * 1024 * 1024
        // 小图: 不需要降采样
        assertEquals(1, ImageImportHelper.computeSafeSampleSize(3000, 2000, 8192, heap))
        // 大图: 结果只会比"纯边长口径"更保守(≥), 且解码后一定落在堆预算内
        val byDimension = ImageImportHelper.computeSampleSize(12000, 8000, 8192)
        val safe = ImageImportHelper.computeSafeSampleSize(12000, 8000, 8192, heap)
        assert(safe >= byDimension) { "safe=$safe dimension=$byDimension" }
        val decodedBytes = (12000L / safe) * (8000L / safe) * 4L
        assert(decodedBytes <= com.reverie.paint.model.MemoryBudget.decodeBudgetBytes(heap))
        // 8000x8000 = 256MB 位图在 256MB 堆上必须比"只看边长"更激进
        val safeBig = ImageImportHelper.computeSafeSampleSize(8000, 8000, 8192, heap)
        assert(safeBig >= 2) { "expected downsample for big PNG, got $safeBig" }
        val bytes = (8000L / safeBig) * (8000L / safeBig) * 4L
        assert(bytes <= com.reverie.paint.model.MemoryBudget.decodeBudgetBytes(heap))
    }

    @Test
    fun `computeSafeSampleSize degrades on unknown heap`() {
        // 堆未知(-1)时只按边长上限, 不允许把结果算成 0 或负数
        val sample = ImageImportHelper.computeSafeSampleSize(4000, 4000, 8192, -1L)
        assertEquals(1, sample)
    }

    @Test
    fun `computeSafeSampleSize scales budget for 8-byte pixels`() {
        val heap = 2L * 1024 * 1024 * 1024 // capped at DECODE_MAX_BYTES (192MB)
        // 6000x6000 * 4 = ~137MB (fits in 192MB), * 8 = ~275MB (> 192MB), must downsample
        assertEquals(1, ImageImportHelper.computeSafeSampleSize(6000, 6000, 8192, heap, bytesPerPixel = 4))
        assertEquals(2, ImageImportHelper.computeSafeSampleSize(6000, 6000, 8192, heap, bytesPerPixel = 8))
    }

    @Test
    fun `sanitizeFileName strips separators and invalid characters`() {
        assertEquals("photo.jpg", ImageImportHelper.sanitizeFileName("dir/sub\\photo.jpg"))
        assertEquals("a_b_c.png", ImageImportHelper.sanitizeFileName("a:b*c.png"))
        assertEquals("fallback", ImageImportHelper.sanitizeFileName("../..", "fallback"))
        assertTrue(ImageImportHelper.sanitizeFileName("x".repeat(200)).length <= 80)
    }

    @Test
    fun `sniffFormatFromHeader detects raster and document formats`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.US_ASCII)
        val heic = "\u0000\u0000\u0000\u0018ftypheic".toByteArray(Charsets.US_ASCII)
        val avif = "\u0000\u0000\u0000\u0018ftypavif".toByteArray(Charsets.US_ASCII)
        val psd = "8BPS\u0000\u0001".toByteArray(Charsets.US_ASCII)
        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

        assertEquals("png", ImageImportHelper.sniffFormatFromHeader(png))
        assertEquals("jpg", ImageImportHelper.sniffFormatFromHeader(jpg))
        assertEquals("webp", ImageImportHelper.sniffFormatFromHeader(webp))
        assertEquals("heic", ImageImportHelper.sniffFormatFromHeader(heic))
        assertEquals("avif", ImageImportHelper.sniffFormatFromHeader(avif))
        assertEquals("psd", ImageImportHelper.sniffFormatFromHeader(psd))
        assertEquals("zip", ImageImportHelper.sniffFormatFromHeader(zip))
        assertNull(ImageImportHelper.sniffFormatFromHeader(byteArrayOf(0x00, 0x01, 0x02, 0x03)))
    }

}
