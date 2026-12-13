/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPermissionTest.kt - 插件权限枚举与风险分级单元测试
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginPermissionTest {

    @Test
    fun `wire names roundtrip for every permission`() {
        for (p in PluginPermission.entries) {
            assertEquals(p, PluginPermission.fromWire(p.wireName))
            assertEquals(p, PluginPermission.fromWire(p.wireName.uppercase()))
        }
    }

    @Test
    fun `unknown wire name resolves to null`() {
        assertNull(PluginPermission.fromWire("root_access"))
        assertNull(PluginPermission.fromWire(""))
    }

    @Test
    fun `parseSet fails closed on unknown permission`() {
        assertNull(PluginPermission.parseSet(listOf("layer_read", "arbitrary_code")))
        assertNull(PluginPermission.parseSet(listOf("")))
    }

    @Test
    fun `parseSet deduplicates and preserves order`() {
        val set = PluginPermission.parseSet(listOf("layer_write", "layer_read", "layer_write"))!!
        assertEquals(listOf(PluginPermission.LAYER_WRITE, PluginPermission.LAYER_READ), set.toList())
    }

    @Test
    fun `read permissions are low risk and write permissions are high risk`() {
        assertFalse(PluginPermission.DOCUMENT_META.isHighRisk)
        assertFalse(PluginPermission.LAYER_READ.isHighRisk)
        assertFalse(PluginPermission.SELECTION_READ.isHighRisk)
        assertFalse(PluginPermission.PALETTE_READ.isHighRisk)
        assertTrue(PluginPermission.LAYER_WRITE.isHighRisk)
        assertTrue(PluginPermission.SELECTION_WRITE.isHighRisk)
        assertTrue(PluginPermission.PALETTE_WRITE.isHighRisk)
        assertTrue(PluginPermission.CANVAS_WRITE.isHighRisk)
        assertTrue(PluginPermission.EXPORT.isHighRisk)
        assertTrue(PluginPermission.NETWORK.isHighRisk)
    }
}