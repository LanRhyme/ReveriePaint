/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPatternPack.kt - 资源包图案清单解析 (reverie-patterns JSON, 纯 Kotlin 可单测)
 *
 * 只解析 manifest 式清单, PNG 本体不解码 (交 UI/VM 层走既有图案落盘管线)
 */
package com.reverie.paint.model.plugin

import org.json.JSONObject

/** 单条图案声明 (file 为包内安全相对路径, 已规范化) */
data class PluginPatternEntry(val name: String, val file: String)

object PluginPatternPack {

    const val MAX_PATTERNS = 32
    const val MAX_NAME_LENGTH = 100

    /**
     * 解析 reverie-patterns JSON; 无效返回 null
     *
     * {"format":"reverie-patterns","patterns":[{"name","file":"patterns/x.png"}]}
     * - file 必须通过 PluginPathGuard.isSafeRelativePath 且以 .png 结尾 (大小写不敏感)
     * - name 非空且 ≤100 字符, 每包 ≤32 条
     */
    fun parse(text: String): List<PluginPatternEntry>? {
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            return null
        }
        if (root.optString("format", "") != "reverie-patterns") return null
        val arr = root.optJSONArray("patterns") ?: return null
        if (arr.length() == 0 || arr.length() > MAX_PATTERNS) return null
        val result = ArrayList<PluginPatternEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: return null
            val name = obj.optString("name", "").trim()
            if (name.isEmpty() || name.length > MAX_NAME_LENGTH) return null
            val file = PluginPathGuard.normalize(obj.optString("file", "")) ?: return null
            if (!file.endsWith(".png", ignoreCase = true)) return null
            result.add(PluginPatternEntry(name, file))
        }
        return result
    }
}