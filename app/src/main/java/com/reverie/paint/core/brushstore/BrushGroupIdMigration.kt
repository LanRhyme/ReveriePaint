/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.core.canonicalBrushGroupId
import org.json.JSONArray
import org.json.JSONObject

/**
 * 把历史偏好里的本地化分组显示名迁移成稳定 ASCII id（[BrushGroupIds]）。
 *
 * 覆盖以下持久化位置：
 *  - `brush_groups` 文件：`user_groups_ids`（预设 → 分组）、`custom_groups`、`category_order`、
 *    `tool_brush_states`（每个工具记住的分类）、`brush_category_preset_scroll_map`（按分类记滚动位置）；
 *  - `paint_prefs` 文件：`brush_panel_category`（上次打开的分类）。
 *
 * 迁移只在这里做一次：完成后写 [VERSION_KEY]，再跑直接返回。映射表只认内置分组的历史名；
 * 用户真正自定义的分组名（映射不到）原样保留。迁移函数同样可重入——备份恢复后即使版本号
 * 已是当前值，读取侧仍会做一次 [canonicalBrushGroupId] 归一，旧备份不会把中文键带回来。
 *
 * 纯 JVM（[BrushIdPrefs.Kv] 抽象），JVM 单测不需要 Android。
 */
object BrushGroupIdMigration {
    /** 当前迁移版本；将来再改分组键语义时 +1。 */
    const val VERSION = 1

    /** 记录在 `brush_groups` 里的迁移版本号。 */
    const val VERSION_KEY = "brush_group_ids_version"

    /** 存在 `paint_prefs` 里的上次分类。 */
    const val PANEL_CATEGORY_KEY = "brush_panel_category"
    private const val SCROLL_MAP_KEY = "brush_category_preset_scroll_map"
    private const val TOOL_STATES_KEY = "tool_brush_states"
    private const val CUSTOM_GROUPS_KEY = "custom_groups"
    private const val CATEGORY_ORDER_KEY = "category_order"

    data class Report(
        val ran: Boolean,
        val groupsChanged: List<String> = emptyList(),
        val mainChanged: List<String> = emptyList(),
    ) {
        val changed: Boolean get() = groupsChanged.isNotEmpty() || mainChanged.isNotEmpty()
    }

    fun needsMigration(groupsKv: BrushIdPrefs.Kv): Boolean =
        (groupsKv.get(VERSION_KEY) as? String) != VERSION.toString()

    fun migrate(
        groupsKv: BrushIdPrefs.Kv,
        mainKv: BrushIdPrefs.Kv,
        log: (String, Array<out Pair<String, Any?>>) -> Unit = { e, kv -> BrushDiagnostics.log(e, *kv) },
    ): Report {
        if (!needsMigration(groupsKv)) return Report(false)

        val gPuts = LinkedHashMap<String, String>()
        val gChanged = ArrayList<String>()
        val mPuts = LinkedHashMap<String, String>()
        val mChanged = ArrayList<String>()

        fun readString(kv: BrushIdPrefs.Kv, key: String): String? = kv.get(key) as? String

        // 预设 → 分组：pinned 入口不是真实分组，命中就丢掉映射，让加载侧按预设名重新推导
        readString(groupsKv, BrushIdPrefs.GROUPS_IDS)?.let { raw ->
            val pairs = runCatching { JSONArray(raw) }.getOrNull()
            if (pairs != null) {
                val out = JSONArray()
                var changed = false
                for (i in 0 until pairs.length()) {
                    val o = pairs.optJSONObject(i) ?: continue
                    val id = o.optString("i", "")
                    val group = o.optString("g", "")
                    if (id.isEmpty() || group.isEmpty()) continue
                    val canonical = canonicalBrushGroupId(group)
                    if (canonical in BrushGroupIds.PINNED) {
                        changed = true
                        continue
                    }
                    if (canonical != group) changed = true
                    out.put(JSONObject().put("i", id).put("g", canonical))
                }
                if (changed) {
                    gPuts[BrushIdPrefs.GROUPS_IDS] = out.toString()
                    gChanged += BrushIdPrefs.GROUPS_IDS
                }
            }
        }

        // 自定义分组：内置分类的历史名归一到 id 后不再算“自定义”；pinned 占位直接丢弃
        readString(groupsKv, CUSTOM_GROUPS_KEY)?.let { raw ->
            val mapped = canonicalStringArray(raw, dropPinned = true, dropBuiltIn = true)
            if (mapped != null) {
                gPuts[CUSTOM_GROUPS_KEY] = mapped
                gChanged += CUSTOM_GROUPS_KEY
            }
        }

        // 分类排序：只保留真实分类（pinned 固定在最前，不入排序）
        readString(groupsKv, CATEGORY_ORDER_KEY)?.let { raw ->
            val mapped = canonicalStringArray(raw, dropPinned = true, dropBuiltIn = false)
            if (mapped != null) {
                gPuts[CATEGORY_ORDER_KEY] = mapped
                gChanged += CATEGORY_ORDER_KEY
            }
        }

        // 每个工具记住的分类
        readString(groupsKv, TOOL_STATES_KEY)?.let { raw ->
            val arr = runCatching { JSONArray(raw) }.getOrNull()
            if (arr != null) {
                var changed = false
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (!o.has("c")) continue
                    val old = o.optString("c", "")
                    val canonical = canonicalBrushGroupId(old)
                    if (canonical != old) {
                        o.put("c", canonical)
                        changed = true
                    }
                }
                if (changed) {
                    gPuts[TOOL_STATES_KEY] = arr.toString()
                    gChanged += TOOL_STATES_KEY
                }
            }
        }

        // 按分类记的滚动位置（JSON 对象的 key 是分类名）
        readString(groupsKv, SCROLL_MAP_KEY)?.let { raw ->
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            if (obj != null) {
                val out = JSONObject()
                var changed = false
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val old = keys.next()
                    val canonical = canonicalBrushGroupId(old)
                    if (canonical != old) changed = true
                    if (!out.has(canonical)) out.put(canonical, obj.get(old))
                }
                if (changed) {
                    gPuts[SCROLL_MAP_KEY] = out.toString()
                    gChanged += SCROLL_MAP_KEY
                }
            }
        }

        // 上次打开的分类
        readString(mainKv, PANEL_CATEGORY_KEY)?.let { old ->
            val canonical = canonicalBrushGroupId(old)
            if (canonical != old) {
                mPuts[PANEL_CATEGORY_KEY] = canonical
                mChanged += PANEL_CATEGORY_KEY
            }
        }

        // 版本号无条件写入：即使这次没有值需要改，也标记迁移完成，避免每次启动空转
        gPuts[VERSION_KEY] = VERSION.toString()
        if (gPuts.isNotEmpty()) groupsKv.commit(gPuts, emptySet())
        if (mPuts.isNotEmpty()) mainKv.commit(mPuts, emptySet())

        log(
            "brush_group_ids_migrated",
            arrayOf(
                "version" to VERSION,
                "groups" to gChanged.joinToString(","),
                "main" to mChanged.joinToString(","),
            ),
        )
        return Report(true, gChanged, mChanged)
    }

    /**
     * JSON 字符串数组 → 归一后的 id 数组；没有任何变化返回 null（调用方据此跳过写盘）。
     * [dropPinned] 丢弃 pinned 入口，[dropBuiltIn] 额外的丢弃内置分类（自定义分组列表用）。
     */
    internal fun canonicalStringArray(
        raw: String,
        dropPinned: Boolean,
        dropBuiltIn: Boolean,
    ): String? {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return null
        val out = ArrayList<String>(arr.length())
        var changed = false
        for (i in 0 until arr.length()) {
            val old = arr.optString(i, "")
            val canonical = canonicalBrushGroupId(old)
            if (dropPinned && canonical in BrushGroupIds.PINNED) {
                changed = true
                continue
            }
            if (dropBuiltIn && canonical in BrushGroupIds.BUILT_IN) {
                changed = true
                continue
            }
            if (canonical != old) changed = true
            if (canonical !in out) {
                out += canonical
            } else {
                changed = true
            }
        }
        return if (changed) JSONArray(out).toString() else null
    }

    /** 备份恢复：把旧备份里的分组值归一后再合并（幂等，不认识的自定义名保留）。 */
    fun canonicalizeGroupsJson(raw: String): String {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return raw
        var changed = false
        for (key in arrayOf(
            BrushIdPrefs.GROUPS_IDS,
            CUSTOM_GROUPS_KEY,
            CATEGORY_ORDER_KEY,
            TOOL_STATES_KEY,
            SCROLL_MAP_KEY,
        )) {
            if (!obj.has(key)) continue
            val old = obj.optString(key, "")
            if (old.isEmpty()) continue
            val mapped = when (key) {
                BrushIdPrefs.GROUPS_IDS -> canonicalizeGroupPairs(old)
                CUSTOM_GROUPS_KEY -> canonicalStringArray(old, dropPinned = true, dropBuiltIn = true)
                CATEGORY_ORDER_KEY -> canonicalStringArray(old, dropPinned = true, dropBuiltIn = false)
                TOOL_STATES_KEY -> canonicalizeToolStates(old)
                else -> canonicalizeScrollMap(old)
            }
            if (mapped != null && mapped != old) {
                obj.put(key, mapped)
                changed = true
            }
        }
        return if (changed) obj.toString() else raw
    }

    /** `paint_prefs` 里按分类存的单值键；备份恢复时同样归一。 */
    fun canonicalizeMainValue(key: String, raw: String): String =
        if (key == PANEL_CATEGORY_KEY) canonicalBrushGroupId(raw) else raw

    private fun canonicalizeGroupPairs(raw: String): String? {
        val pairs = runCatching { JSONArray(raw) }.getOrNull() ?: return null
        val out = JSONArray()
        var changed = false
        for (i in 0 until pairs.length()) {
            val o = pairs.optJSONObject(i) ?: continue
            val id = o.optString("i", "")
            val group = o.optString("g", "")
            if (id.isEmpty() || group.isEmpty()) continue
            val canonical = canonicalBrushGroupId(group)
            if (canonical in BrushGroupIds.PINNED) {
                changed = true
                continue
            }
            if (canonical != group) changed = true
            out.put(JSONObject().put("i", id).put("g", canonical))
        }
        return if (changed) out.toString() else null
    }

    private fun canonicalizeToolStates(raw: String): String? {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return null
        var changed = false
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (!o.has("c")) continue
            val old = o.optString("c", "")
            val canonical = canonicalBrushGroupId(old)
            if (canonical != old) {
                o.put("c", canonical)
                changed = true
            }
        }
        return if (changed) arr.toString() else null
    }

    private fun canonicalizeScrollMap(raw: String): String? {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        var changed = false
        val out = JSONObject()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val old = keys.next()
            val canonical = canonicalBrushGroupId(old)
            if (canonical != old) changed = true
            if (!out.has(canonical)) out.put(canonical, obj.get(old))
        }
        return if (changed) out.toString() else null
    }
}
