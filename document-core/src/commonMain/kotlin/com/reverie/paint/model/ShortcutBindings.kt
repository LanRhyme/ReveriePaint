// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** 未绑定用的占位文案键；实际展示统一走 [NO_BINDING]。 */
const val NO_BINDING = "无"

// ============================================================================
// 按键组合规范化与匹配
// ============================================================================

fun isNoBinding(raw: String): Boolean {
    val t = raw.trim()
    return t.isEmpty() || t == NO_BINDING || t.equals("none", ignoreCase = true)
}

/**
 * 规范化快捷键组合字符串，统一修饰键名称并排序，消除 "LeftCtrl + Z" 与 "Ctrl + Z"、
 * "Ctrl + Shift + Z" 与 "Shift + Ctrl + Z" 的格式差异。
 */
fun normalizeShortcut(shortcut: String): String {
    val trimmed = shortcut.trim()
    if (isNoBinding(trimmed)) return ""
    if (trimmed.equals("Space(长按)", ignoreCase = true)) return "SPACE(长按)"

    val tokens = trimmed.split("+").map { it.trim() }.filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return ""

    var hasCtrl = false
    var hasAlt = false
    var hasShift = false
    val mainKeys = mutableListOf<String>()

    for (token in tokens) {
        val lower = token.lowercase()
        when (lower) {
            "ctrl", "leftctrl", "rightctrl", "control",
                "meta", "leftmeta", "rightmeta", "command", "win" -> hasCtrl = true
            "alt", "leftalt", "rightalt", "option" -> hasAlt = true
            "shift", "leftshift", "rightshift" -> hasShift = true
            else -> mainKeys.add(token.uppercase())
        }
    }

    val parts = mutableListOf<String>()
    if (hasCtrl) parts.add("CTRL")
    if (hasAlt) parts.add("ALT")
    if (hasShift) parts.add("SHIFT")
    parts.addAll(mainKeys)
    return parts.joinToString("+")
}

/** 判断两个快捷键组合在逻辑上是否等价 (忽略大小写、左右修饰键与修饰键顺序差异)。 */
fun isShortcutMatch(shortcutA: String, shortcutB: String): Boolean {
    val normA = normalizeShortcut(shortcutA)
    val normB = normalizeShortcut(shortcutB)
    if (normA.isEmpty() || normB.isEmpty()) return false
    return normA == normB
}

/** 按住式绑定（Space 长按平移）在匹配时只对应裸 Space。 */
fun isHoldBinding(binding: String): Boolean = binding.trim().equals("Space(长按)", ignoreCase = true)

/** 一条绑定是否命中某次按键。 */
fun shortcutBindingMatchesKey(binding: String, keyStr: String): Boolean {
    if (isNoBinding(binding)) return false
    if (isHoldBinding(binding)) return isShortcutMatch(keyStr, "Space")
    return isShortcutMatch(binding, keyStr)
}

/** 两组组合键是否有重叠（用于冲突检测，含按住式绑定的特例）。 */
fun shortcutKeysOverlap(a: String, b: String): Boolean {
    if (isNoBinding(a) || isNoBinding(b)) return false
    if (isHoldBinding(a)) return isShortcutMatch(b, "Space")
    if (isHoldBinding(b)) return isShortcutMatch(a, "Space")
    return isShortcutMatch(a, b)
}

// ============================================================================
// 持久化 / 方案交换编解码
//
// 用制表符分隔的纯文本：一行一个动作 `<id>\t<按键1>\t<按键2>`。
// 不用 JSON 是为了让 model 层保持零 Android 依赖、可在 JVM 单测里直接往返验证；
// 以 `#` 开头的行视为注释/方案头，加载时跳过。
// ============================================================================

const val SHORTCUT_SCHEME_HEADER = "#ReveriePaint Shortcuts v1"

/** 单个动作最多挂几条按键（主按键 + 备选按键，与 Krita 的 UI 保持一致）。 */
const val MAX_SHORTCUT_KEYS_PER_ACTION = 2

fun encodeShortcutBindings(bindings: Map<String, List<String>>): String {
    val body = bindings.entries
        .sortedBy { it.key }
        .joinToString("\n") { entry ->
            (listOf(entry.key) + entry.value.map { it.trim() }.filter { it.isNotEmpty() })
                .joinToString("\t")
        }
    return if (body.isEmpty()) "" else "$SHORTCUT_SCHEME_HEADER\n$body"
}

/** Android and desktop each provide a catalog, including IDs of extensions known to the host. */
fun decodeShortcutScheme(text: String?, accepts: (String) -> Boolean): Map<String, List<String>> {
    if (text.isNullOrBlank()) return emptyMap()
    val out = LinkedHashMap<String, List<String>>()
    for (line in text.split('\n')) {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
        val cells = trimmed.split('\t')
        val id = cells.firstOrNull()?.trim().orEmpty()
        if (id.isEmpty()) continue
        if (!accepts(id)) continue
        val keys = cells.drop(1)
            .map { it.trim() }
            .filter { !isNoBinding(it) }
            .distinctBy { normalizeShortcut(it) }
            .take(MAX_SHORTCUT_KEYS_PER_ACTION)
        out[id] = keys
    }
    return out
}
