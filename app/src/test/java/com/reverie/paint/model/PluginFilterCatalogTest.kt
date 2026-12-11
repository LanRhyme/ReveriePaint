/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginFilterCatalogTest.kt - 插件可见内置滤镜目录的一致性单测
 *
 * 目录由 ui/painting/layers 的滤镜页与滤镜面板元数据生成; 这里锁住"值域完整 + 参数自洽",
 * 滤镜增删或参数范围变更时能立刻发现漏同步。
 */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginFilterCatalogTest {

    @Test
    fun `catalog covers every registered filter id`() {
        // C++ registerReverieRegistryFilters 注册 reverie-f0..35
        val ids = PLUGIN_FILTER_CATALOG.map { it.id }.sorted()
        assertEquals((0..PLUGIN_FILTER_ID_MAX).toList(), ids)
    }

    @Test
    fun `every filter has a name and a known category`() {
        for (meta in PLUGIN_FILTER_CATALOG) {
            assertTrue("filter ${meta.id} 缺名称资源", meta.nameRes != 0)
            assertTrue("filter ${meta.id} 分类为空", meta.categoryId.isNotBlank())
        }
    }

    @Test
    fun `param slots are 0-based contiguous with sane ranges`() {
        for (meta in PLUGIN_FILTER_CATALOG) {
            val slots = meta.params.map { it.slot }
            assertEquals("filter ${meta.id} 参数槽位必须从 0 连续", (0 until meta.params.size).toList(), slots)
            for (p in meta.params) {
                assertTrue("filter ${meta.id} 槽 ${p.slot} 范围非法", p.min < p.max)
                assertTrue("filter ${meta.id} 槽 ${p.slot} 缺名称资源", p.nameRes != 0)
            }
        }
    }

    @Test
    fun `filters without sliders expose no params`() {
        for (meta in PLUGIN_FILTER_CATALOG) {
            if (!meta.hasSliders) {
                assertTrue("filter ${meta.id} 标为无滑块却带参数", meta.params.isEmpty())
            }
        }
    }
}
