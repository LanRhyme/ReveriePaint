/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginStampImageTest.kt - 大画布局部贴图校验单元测试
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginStampImageTest {

    private fun pngHeader() = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    private fun webpHeader() = "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.US_ASCII)

    @Test
    fun `dimensions allow up to 2048 and reject larger or empty images`() {
        assertNull(validatePluginStampImageDimensions(1, 1))
        assertNull(validatePluginStampImageDimensions(1024, 1024))
        assertNull(validatePluginStampImageDimensions(2048, 2048))
        assertTrue(validatePluginStampImageDimensions(2049, 1) != null)
        assertTrue(validatePluginStampImageDimensions(1, 2049) != null)
        assertTrue(validatePluginStampImageDimensions(0, 10) != null)
        assertTrue(validatePluginStampImageDimensions(10, -1) != null)
    }

    @Test
    fun `png and webp magic are accepted while other formats are rejected`() {
        assertTrue(isPluginStampImagePngOrWebp(pngHeader()))
        assertTrue(isPluginStampImagePngOrWebp(webpHeader()))
        assertFalse(isPluginStampImagePngOrWebp(ByteArray(0)))
        assertFalse(isPluginStampImagePngOrWebp("GIF89a".toByteArray()))
        assertFalse(isPluginStampImagePngOrWebp("RIFF\u0000\u0000\u0000\u0000WAVE".toByteArray(Charsets.US_ASCII)))
        assertFalse(isPluginStampImagePngOrWebp("RIFF\u0000\u0000\u0000\u0000WEB".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun `byte validation rejects empty, other formats and oversized payloads`() {
        assertNull(validatePluginStampImageBytes(pngHeader()))
        assertNull(validatePluginStampImageBytes(webpHeader()))
        assertTrue(validatePluginStampImageBytes(ByteArray(0)) != null)
        assertTrue(validatePluginStampImageBytes("JPEG".toByteArray()) != null)
        val tooLarge = ByteArray(PLUGIN_STAMP_IMAGE_MAX_BYTES + 1)
        tooLarge[0] = 0x89.toByte()
        assertTrue(validatePluginStampImageBytes(tooLarge) != null)
    }

    @Test
    fun `placement accepts partial overlap and rejects fully outside images`() {
        assertTrue(pluginStampImageIntersectsCanvas(1000, 1000, 0, 0, 100, 100))
        assertTrue(pluginStampImageIntersectsCanvas(1000, 1000, 950, 950, 100, 100))
        assertTrue(pluginStampImageIntersectsCanvas(1000, 1000, -50, -50, 100, 100))
        assertFalse(pluginStampImageIntersectsCanvas(1000, 1000, 1000, 0, 100, 100))
        assertFalse(pluginStampImageIntersectsCanvas(1000, 1000, 0, 1000, 100, 100))
        assertFalse(pluginStampImageIntersectsCanvas(1000, 1000, -100, 0, 100, 100))
        assertFalse(pluginStampImageIntersectsCanvas(1000, 1000, 0, 0, 0, 100))
        assertFalse(pluginStampImageIntersectsCanvas(0, 0, 0, 0, 100, 100))
    }

    @Test
    fun `base64 length limit covers the raw byte budget`() {
        val exactlyMax = ((PLUGIN_STAMP_IMAGE_MAX_BYTES + 2) / 3) * 4
        assertTrue(PLUGIN_STAMP_IMAGE_BASE64_MAX_CHARS > exactlyMax)
    }
}
