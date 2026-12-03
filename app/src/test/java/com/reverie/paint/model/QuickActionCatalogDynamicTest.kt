/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * QuickActionCatalogDynamicTest.kt - 快捷动作动态注册 (插件脚本动作) 单元测试
 */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickActionCatalogDynamicTest {

    @Test
    fun `dynamic actions register resolve and retain`() {
        QuickActionCatalog.registerDynamic("plugin:a", "Plugin A", 0)
        QuickActionCatalog.registerDynamic("plugin:b", "Plugin B", 0)
        assertTrue(QuickActionCatalog.isSupportedActionId("plugin:a"))
        assertEquals("Plugin A", QuickActionCatalog.dynamicAction("plugin:a")?.title)
        assertEquals(2, QuickActionCatalog.dynamicActions().size)

        QuickActionCatalog.retainDynamic(setOf("plugin:b"))
        assertNull(QuickActionCatalog.dynamicAction("plugin:a"))
        assertFalse(QuickActionCatalog.isSupportedActionId("plugin:a"))
        assertTrue(QuickActionCatalog.isSupportedActionId("plugin:b"))
        QuickActionCatalog.retainDynamic(emptySet())
    }

    @Test
    fun `builtin resolution is unaffected by dynamic registry`() {
        QuickActionCatalog.registerDynamic("plugin:x", "X", 0)
        assertEquals(QuickAction.UNDO.titleRes, QuickActionCatalog.resolveTitleRes("undo"))
        assertEquals(QuickAction.UNDO.iconRes, QuickActionCatalog.resolveDefaultIconRes("undo"))
        assertNull(QuickActionCatalog.resolveTitleRes("plugin:x"))
        QuickActionCatalog.retainDynamic(emptySet())
    }
}