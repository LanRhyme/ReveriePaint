// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** 搜索过滤：动作名或已绑定按键命中查询词。 */
fun shortcutMatchesQuery(
    id: String,
    displayName: String,
    keys: List<String>,
    query: String,
): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    if (displayName.contains(q, ignoreCase = true)) return true
    if (id.contains(q, ignoreCase = true)) return true
    return keys.any { key ->
        key.contains(q, ignoreCase = true) || normalizeShortcut(key).contains(q.replace(" ", "").uppercase())
    }
}

/** 从外部文本导入的方案：与当前绑定合并（导入项覆盖同名动作，其余保持不动）。 */
fun mergeShortcutScheme(
    current: Map<String, List<String>>,
    imported: Map<String, List<String>>,
): Map<String, List<String>> {
    if (imported.isEmpty()) return current
    val merged = LinkedHashMap(current)
    merged.putAll(imported)
    return merged
}

// ============================================================================
// 快捷键方案预设（对标 Krita 的方案下拉框：Krita / Photoshop / CSP）
//
// 预设只列出与出厂默认不同的动作；未列出的动作保持出厂值。
// [ShortcutPreset.ONE_HAND] 额外清掉所有 Ctrl 组合，适合平板外接键盘。
// ============================================================================

enum class ShortcutPreset(
    val id: String,
    val overrides: Map<String, List<String>> = emptyMap(),
    val dropCtrlDefaults: Boolean = false,
) {
    DEFAULT("default"),

    PHOTOSHOP(
        "photoshop",
        overrides = mapOf(
            // PS：H 是抓手，视图翻转没有默认键
            "tool_pan" to listOf("H"),
            "flip_canvas" to emptyList(),
            // PS：G 在渐变/油漆桶之间轮换，这里把渐变放 G、填充让位
            "tool_gradient" to listOf("G"),
            "tool_fill" to emptyList(),
            // PS：, . 轮换画笔预设
            "brush_prev_preset" to listOf(","),
            "brush_next_preset" to listOf("."),
            "zoom_100" to listOf("LeftCtrl + Alt + 0"),
            "select_all" to listOf("LeftCtrl + A"),
            "invert_selection" to listOf("LeftCtrl + LeftShift + I"),
            "cut" to listOf("LeftCtrl + X"),
            "copy" to listOf("LeftCtrl + C"),
            "paste" to listOf("LeftCtrl + V"),
        ),
    ),

    CLIP_STUDIO(
        "clip_studio",
        overrides = mapOf(
            // CSP：P 画笔、Y 铅笔（这里没有铅笔，用 Y 切橡皮以外的常用笔）
            "tool_brush" to listOf("P"),
            "redo" to listOf("LeftCtrl + Y"),
            "brush_prev_preset" to listOf("LeftShift + ["),
            "brush_next_preset" to listOf("LeftShift + ]"),
            "zoom_100" to listOf("LeftCtrl + 1"),
        ),
    ),

    ONE_HAND(
        "one_hand",
        overrides = mapOf(
            "undo" to listOf("Z"),
            "redo" to listOf("LeftShift + Z"),
            "tool_zoom" to emptyList(),
            "zoom_in" to listOf("="),
            "zoom_out" to listOf("-"),
            "fit_canvas" to listOf("0"),
            "deselect" to listOf("LeftShift + D"),
            "select_all" to listOf("LeftShift + A"),
            "invert_selection" to listOf("LeftShift + I"),
            "cut" to listOf("LeftShift + X"),
            "copy" to listOf("LeftShift + C"),
            "paste" to listOf("LeftShift + V"),
            "save_document" to listOf("LeftShift + S"),
            "layer_new" to listOf("N"),
            "layer_duplicate" to listOf("LeftShift + J"),
            "layer_merge_down" to listOf("LeftShift + E"),
        ),
        dropCtrlDefaults = true,
    ),
    ;

    companion object {
        fun fromId(id: String?): ShortcutPreset = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/** Resolve modifier-free defaults against the actions the host can actually dispatch. */
fun ShortcutPreset.bindings(defaults: Map<String, List<String>>): Map<String, List<String>> {
    val result = LinkedHashMap(overrides)
    if (dropCtrlDefaults) {
        for ((id, keys) in defaults) {
            if (id in result) continue
            val kept = keys.filterNot { normalizeShortcut(it).startsWith("CTRL") }
            if (kept.size != keys.size) result[id] = kept
        }
    }
    return result
}
