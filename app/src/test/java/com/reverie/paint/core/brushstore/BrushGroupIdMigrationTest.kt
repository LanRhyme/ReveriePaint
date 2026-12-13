/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.core.canonicalBrushGroupId
import com.reverie.paint.core.inferBrushGroup
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段 1 身份层：旧中文分组键 → 稳定 ASCII id 的一次性迁移。
 * 纯 JVM，覆盖旧中文映射、自定义名保留与幂等性。
 */
class BrushGroupIdMigrationTest {

    private class MemKv : BrushIdPrefs.Kv {
        val map = LinkedHashMap<String, Any?>()
        var commits = 0
        override fun get(key: String): Any? = map[key]
        override fun commit(puts: Map<String, String>, removes: Set<String>) {
            commits++
            removes.forEach { map.remove(it) }
            puts.forEach { (k, v) -> map[k] = v }
        }
    }

    private fun seed(): Pair<MemKv, MemKv> {
        val groups = MemKv()
        val main = MemKv()
        groups.map[BrushIdPrefs.GROUPS_IDS] = JSONArray(
            listOf(
                JSONObject().put("i", "imp:a").put("g", "水彩"),
                JSONObject().put("i", "imp:b").put("g", "我的组"),
                JSONObject().put("i", "imp:c").put("g", "全部"),
                JSONObject().put("i", "imp:d").put("g", "custom"),
            )
        ).toString()
        groups.map["custom_groups"] = JSONArray(listOf("水彩", "我的组", "自定义", "我的组")).toString()
        groups.map["category_order"] = JSONArray(listOf("全部", "水彩", "我的组", "速写", "我的组")).toString()
        groups.map["tool_brush_states"] = JSONArray(
            listOf(
                JSONObject().put("id", "brush").put("c", "基础"),
                JSONObject().put("id", "eraser").put("c", "橡皮擦"),
                JSONObject().put("id", "smudge").put("c", "我的组"),
            )
        ).toString()
        groups.map["brush_category_preset_scroll_map"] = JSONObject()
            .put("全部", JSONArray(listOf(1, 2)))
            .put("我的组", JSONArray(listOf(3, 4)))
            .toString()
        main.map[BrushGroupIdMigration.PANEL_CATEGORY_KEY] = "最近"
        return groups to main
    }

    @Test
    fun `旧中文分组名一次性迁移为稳定 ASCII id`() {
        val (groups, main) = seed()

        val report = BrushGroupIdMigration.migrate(groups, main) { _, _ -> }

        assertTrue(report.ran)
        assertTrue(report.changed)
        assertEquals("1", groups.map[BrushGroupIdMigration.VERSION_KEY])

        // 预设 → 分组：中文内置名归一，pinned 伪分组映射被丢弃，用户自定义名原样保留
        val pairs = JSONArray(groups.map[BrushIdPrefs.GROUPS_IDS] as String)
        val byId = (0 until pairs.length()).associate { pairs.getJSONObject(it).optString("i") to pairs.getJSONObject(it).optString("g") }
        assertEquals(BrushGroupIds.WATERCOLOR, byId["imp:a"])
        assertEquals("我的组", byId["imp:b"])
        assertFalse(byId.containsKey("imp:c"))
        assertEquals("custom", byId["imp:d"])

        // 自定义分组列表：内置分类被移除，未知自定义名保留，默认 "自定义" 归一为 custom
        val customs = JSONArray(groups.map["custom_groups"] as String).let { a -> (0 until a.length()).map(a::getString) }
        assertEquals(listOf("我的组", BrushGroupIds.CUSTOM), customs)

        // 分类排序：pinned 移除，内置 id 归一，未知自定义保留
        val order = JSONArray(groups.map["category_order"] as String).let { a -> (0 until a.length()).map(a::getString) }
        assertEquals(listOf(BrushGroupIds.WATERCOLOR, "我的组", BrushGroupIds.SKETCH), order)

        // 工具记住的分类
        val states = JSONArray(groups.map["tool_brush_states"] as String)
        assertEquals(BrushGroupIds.BASIC, states.getJSONObject(0).getString("c"))
        assertEquals(BrushGroupIds.ERASER, states.getJSONObject(1).getString("c"))
        assertEquals("我的组", states.getJSONObject(2).getString("c"))

        // 按分类记的滚动位置 key 归一
        val scroll = JSONObject(groups.map["brush_category_preset_scroll_map"] as String)
        assertEquals(1, scroll.getJSONArray(BrushGroupIds.ALL).getInt(0))
        assertEquals(3, scroll.getJSONArray("我的组").getInt(0))
        assertFalse(scroll.has("全部"))

        // 上次打开的分类
        assertEquals(BrushGroupIds.RECENT, main.map[BrushGroupIdMigration.PANEL_CATEGORY_KEY])
    }

    @Test
    fun `迁移幂等 再跑一次不写盘也不改数据`() {
        val (groups, main) = seed()
        BrushGroupIdMigration.migrate(groups, main) { _, _ -> }
        val snapshot = LinkedHashMap(groups.map)
        val mainSnapshot = LinkedHashMap(main.map)
        val commits = groups.commits + main.commits

        val second = BrushGroupIdMigration.migrate(groups, main) { _, _ -> }

        assertFalse(second.ran)
        assertEquals(snapshot, groups.map)
        assertEquals(mainSnapshot, main.map)
        assertEquals(commits, groups.commits + main.commits)
    }

    @Test
    fun `未知自定义分组名不迁移 保持原字符串`() {
        val (groups, main) = seed()

        BrushGroupIdMigration.migrate(groups, main) { _, _ -> }

        assertTrue(
            (groups.map[BrushIdPrefs.GROUPS_IDS] as String).contains("我的组")
        )
        assertTrue((groups.map["custom_groups"] as String).contains("我的组"))
        assertTrue((groups.map["category_order"] as String).contains("我的组"))
        // 中文自定义名不会被当成内置别名
        assertNull(BrushGroupIdMigration.canonicalStringArray("[\"我的组\"]", dropPinned = true, dropBuiltIn = true))
    }

    @Test
    fun `canonicalBrushGroupId 幂等且内置别名稳定`() {
        assertEquals(BrushGroupIds.WATERCOLOR, canonicalBrushGroupId("水彩"))
        assertEquals(BrushGroupIds.WATERCOLOR, canonicalBrushGroupId("watercolor"))
        assertEquals(BrushGroupIds.INK, canonicalBrushGroupId("Ink"))
        assertEquals("我的组", canonicalBrushGroupId("我的组"))
        assertEquals(BrushGroupIds.BASIC, inferBrushGroup("b)_Basic-5_Size_default"))
        // 已经是 id 的值再归一不会再变
        assertEquals(canonicalBrushGroupId("watercolor"), canonicalBrushGroupId(canonicalBrushGroupId("水彩")))
    }

    @Test
    fun `备份合并时旧中文分组被归一且保留自定义名`() {
        val incoming = JSONObject()
            .put(BrushIdPrefs.GROUPS_IDS, BrushIdPrefs.encodeGroups(mapOf("imp:x" to "水彩")))
            .put("custom_groups", JSONArray(listOf("水彩", "我的组")).toString())
            .put("category_order", JSONArray(listOf("全部", "混合")).toString())
            .toString()

        val puts = com.reverie.paint.core.backup.BrushBackupMerge.mergeGroupsPrefs({ null }, incoming)

        val pairs = JSONArray(puts[BrushIdPrefs.GROUPS_IDS] as String)
        assertEquals(BrushGroupIds.WATERCOLOR, pairs.getJSONObject(0).getString("g"))
        assertEquals("""["blend"]""", puts["category_order"])
        assertTrue((puts["custom_groups"] as String).contains("我的组"))
        assertFalse((puts["custom_groups"] as String).contains("水彩"))
    }
}
