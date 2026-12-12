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

    @Test
    fun `plugin action ids format and parse both shapes`() {
        assertEquals("plugin:org.x.macro", QuickActionCatalog.pluginQuickActionId("org.x.macro"))
        assertEquals("plugin:org.x.macro:alt", QuickActionCatalog.pluginQuickActionId("org.x.macro", "alt"))
        assertEquals(
            QuickActionCatalog.PluginActionRef("org.x.macro", null),
            QuickActionCatalog.parsePluginQuickActionId("plugin:org.x.macro"),
        )
        assertEquals(
            QuickActionCatalog.PluginActionRef("org.x.macro", "alt"),
            QuickActionCatalog.parsePluginQuickActionId("plugin:org.x.macro:alt"),
        )
        assertNull(QuickActionCatalog.parsePluginQuickActionId("undo"))
        assertNull(QuickActionCatalog.parsePluginQuickActionId("plugin:"))
        assertNull(QuickActionCatalog.parsePluginQuickActionId("plugin:org.x.macro:"))
        assertNull(QuickActionCatalog.parsePluginQuickActionId("plugin::alt"))
    }

    @Test
    fun `retain keeps per action ids alongside whole plugin ids`() {
        val whole = QuickActionCatalog.pluginQuickActionId("p")
        val action = QuickActionCatalog.pluginQuickActionId("p", "a")
        QuickActionCatalog.registerDynamic(whole, "P", 0)
        QuickActionCatalog.registerDynamic(action, "P · A", 0)
        QuickActionCatalog.retainDynamic(setOf(whole, action))
        assertTrue(QuickActionCatalog.isSupportedActionId(action))
        assertEquals("P · A", QuickActionCatalog.dynamicAction(action)?.title)
        assertEquals(2, QuickActionCatalog.dynamicActions().size)

        // 停用/卸载: 两种格式一并回收
        QuickActionCatalog.retainDynamic(emptySet())
        assertNull(QuickActionCatalog.dynamicAction(whole))
        assertNull(QuickActionCatalog.dynamicAction(action))
        assertFalse(QuickActionCatalog.isSupportedActionId(action))
    }
}