/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickActionCatalogTest {

    @Test
    fun `QuickActionCatalog 同时支持内置 QuickAction 与 ShortcutCatalog 高级动作`() {
        assertTrue(QuickActionCatalog.isSupportedActionId("undo"))
        assertTrue(QuickActionCatalog.isSupportedActionId("filter_hsv"))
        assertFalse(QuickActionCatalog.isSupportedActionId("non_existent_action_xyz"))

        assertNotNull(QuickActionCatalog.resolveTitleRes("undo"))
        assertNotNull(QuickActionCatalog.resolveTitleRes("filter_hsv"))
        assertNotNull(QuickActionCatalog.resolveDefaultIconRes("undo"))
        assertNull(QuickActionCatalog.resolveDefaultIconRes("filter_hsv"))
        assertEquals("qa:filter_hsv", QuickActionCatalog.customIconKey("filter_hsv"))
    }

    @Test
    fun `QuickActionsConfig 的 actions 视图保留内置项而 actionIds 保留全量顺序`() {
        val cfg = QuickActionsConfig(actionIds = listOf("undo", "filter_hsv", "redo"))
        assertEquals(listOf("undo", "filter_hsv", "redo"), cfg.actionIds)
        assertEquals(listOf(QuickAction.UNDO, QuickAction.REDO), cfg.actions)
    }

    @Test
    fun `advancedActionsFor 按分类过滤包含滤镜动作`() {
        val filters = QuickActionCatalog.advancedActionsFor(ShortcutCategory.FILTERS)
        assertTrue(filters.any { it.id == "filter_hsv" })
        assertTrue(filters.all { it.category == ShortcutCategory.FILTERS })
    }
}
