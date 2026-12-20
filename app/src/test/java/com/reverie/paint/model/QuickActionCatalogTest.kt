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
    fun `both clear layer actions use the same icon distinct from the eraser`() {
        val clear = QuickActionCatalog.resolveDefaultIconRes("clear_layer")
        assertNotNull(clear)
        assertEquals(clear, QuickActionCatalog.resolveDefaultIconRes("layer_clear"))
        assertFalse(clear == QuickActionCatalog.resolveDefaultIconRes("toggle_eraser"))
        assertFalse(QuickActionCatalog.isClearLayer("toggle_eraser"))
    }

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

    @Test
    fun `QuickActionsConfig 默认 maxVisibleCount 为 8 且 clampVisibleCount 限定 3 到 16`() {
        assertEquals(8, QuickActionsConfig().maxVisibleCount)
        assertEquals(3, QuickActionScrollSpec.clampVisibleCount(0))
        assertEquals(3, QuickActionScrollSpec.clampVisibleCount(2))
        assertEquals(8, QuickActionScrollSpec.clampVisibleCount(8))
        assertEquals(16, QuickActionScrollSpec.clampVisibleCount(16))
        assertEquals(16, QuickActionScrollSpec.clampVisibleCount(40))
    }

    @Test
    fun `QuickActionScrollSpec 按配置数量与屏幕安全区计算最大条带长度并防溢出`() {
        // 足够大的平板屏幕：按用户配置的显示数量 + 缩放计算
        val row8 = QuickActionScrollSpec.maxStripLengthDp(
            maxVisibleCount = 8,
            layoutMode = QuickActionLayoutMode.ROW,
            showLabels = false,
            uiScale = 1.0f,
            hostWidthDp = 1200f,
            hostHeightDp = 760f,
        )
        val row12 = QuickActionScrollSpec.maxStripLengthDp(
            maxVisibleCount = 12,
            layoutMode = QuickActionLayoutMode.ROW,
            showLabels = false,
            uiScale = 1.0f,
            hostWidthDp = 1200f,
            hostHeightDp = 760f,
        )
        assertTrue(row12 > row8)

        // 开启文字标签后，横向按钮变宽、纵向按钮变高
        val rowLabeled = QuickActionScrollSpec.maxStripLengthDp(
            maxVisibleCount = 8,
            layoutMode = QuickActionLayoutMode.ROW,
            showLabels = true,
            uiScale = 1.0f,
            hostWidthDp = 1200f,
            hostHeightDp = 760f,
        )
        assertTrue(rowLabeled > row8)

        // 窄屏竖屏下即便配置 16 项 + 大缩放 + 标签，仍受屏幕安全区硬上限约束不溢出
        val smallHostWidth = 360f
        val rowSmall = QuickActionScrollSpec.maxStripLengthDp(
            maxVisibleCount = 16,
            layoutMode = QuickActionLayoutMode.ROW,
            showLabels = true,
            uiScale = 1.35f,
            hostWidthDp = smallHostWidth,
            hostHeightDp = 640f,
        )
        assertTrue(rowSmall <= smallHostWidth - 64f)

        val smallHostHeight = 480f
        val colSmall = QuickActionScrollSpec.maxStripLengthDp(
            maxVisibleCount = 16,
            layoutMode = QuickActionLayoutMode.COLUMN,
            showLabels = true,
            uiScale = 1.35f,
            hostWidthDp = 800f,
            hostHeightDp = smallHostHeight,
        )
        assertTrue(colSmall <= smallHostHeight - 120f)

        val gridH = QuickActionScrollSpec.maxStripLengthDp(
            maxVisibleCount = 4,
            layoutMode = QuickActionLayoutMode.GRID_2,
            showLabels = false,
            uiScale = 1.0f,
            hostWidthDp = 800f,
            hostHeightDp = 500f,
        )
        assertEquals(500f - (44f + 96f), gridH, 0.01f)
    }
}
