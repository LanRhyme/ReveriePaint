/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPixelRegionTest.kt - 脚本插件像素区域校验单元测试
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PluginPixelRegionTest {

    @Test
    fun `accepts full document and sub regions`() {
        assertNull(validatePluginPixelRegion(1024, 768, 0, 0, 1024, 768))
        assertNull(validatePluginPixelRegion(1024, 768, 10, 20, 30, 40))
        assertNull(validatePluginPixelRegion(1024, 768, 1023, 767, 1, 1))
    }

    @Test
    fun `rejects regions outside document bounds`() {
        assertNotNull(validatePluginPixelRegion(1024, 768, -1, 0, 10, 10))
        assertNotNull(validatePluginPixelRegion(1024, 768, 0, -1, 10, 10))
        assertNotNull(validatePluginPixelRegion(1024, 768, 1020, 0, 10, 10))
        assertNotNull(validatePluginPixelRegion(1024, 768, 0, 760, 10, 10))
    }

    @Test
    fun `rejects empty and negative sizes`() {
        assertNotNull(validatePluginPixelRegion(1024, 768, 0, 0, 0, 10))
        assertNotNull(validatePluginPixelRegion(1024, 768, 0, 0, 10, 0))
        assertNotNull(validatePluginPixelRegion(1024, 768, 0, 0, -5, 10))
    }

    @Test
    fun `rejects missing document`() {
        assertNotNull(validatePluginPixelRegion(0, 0, 0, 0, 1, 1))
        assertNotNull(validatePluginPixelRegion(-4, 100, 0, 0, 1, 1))
    }

    @Test
    fun `enforces region pixel budget`() {
        assertNull(validatePluginPixelRegion(2048, 2048, 0, 0, 1024, 1024))
        assertNotNull(validatePluginPixelRegion(2048, 2048, 0, 0, 1025, 1024))
        assertNotNull(validatePluginPixelRegion(2048, 2048, 0, 0, 2048, 2048))
    }

    @Test
    fun `enforces document pixel budget`() {
        assertNull(validatePluginPixelRegion(2048, 2048, 0, 0, 16, 16))
        assertNotNull(validatePluginPixelRegion(4096, 4096, 0, 0, 16, 16))
    }

    @Test
    fun `does not overflow on extreme arguments`() {
        assertNotNull(validatePluginPixelRegion(1024, 768, Int.MAX_VALUE, 0, Int.MAX_VALUE, 1))
        assertNotNull(validatePluginPixelRegion(1024, 768, 0, Int.MAX_VALUE, 1, Int.MAX_VALUE))
        assertNotNull(validatePluginPixelRegion(1024, 768, 1, 1, Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test
    fun `budget constants stay within documented limits`() {
        assertEquals(1L * 1024 * 1024, PLUGIN_PIXEL_REGION_MAX)
        assertEquals(4L * 1024 * 1024, PLUGIN_PIXEL_DOC_MAX)
    }

    @Test
    fun `huge documents are rejected without int overflow`() {
        // 65536*65536 在 Int 乘法下会溢出回绕成 0, 必须走 Long 乘法后被文档预算拦下
        assertNotNull(validatePluginPixelRegion(65536, 65536, 0, 0, 1, 1))
        assertNotNull(validatePluginPixelRegion(Int.MAX_VALUE, Int.MAX_VALUE, 0, 0, 1, 1))
        assertNotNull(validatePluginPixelRegion(Int.MAX_VALUE, 2, 0, 0, 1, 1))
        // 恰好等于文档预算上限仍合法
        assertNull(validatePluginPixelRegion(2048, 2048, 0, 0, 1, 1))
    }

    @Test
    fun `region exactly at budget boundary is accepted from an offset`() {
        assertNull(validatePluginPixelRegion(2048, 2048, 1024, 1024, 1024, 1024))
        // 同一区域再外扩一像素就越界
        assertNotNull(validatePluginPixelRegion(2048, 2048, 1025, 1024, 1024, 1024))
    }
}
