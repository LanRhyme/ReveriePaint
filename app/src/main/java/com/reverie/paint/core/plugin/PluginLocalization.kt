/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * ic_plugin.xml - 插件系统图标 (Tabler puzzle, 描边风格供 tint)
 */
package com.reverie.paint.core.plugin

import androidx.core.os.ConfigurationCompat
import android.content.Context
import com.reverie.paint.model.plugin.PluginPathGuard
import org.json.JSONObject
import java.util.Locale

/**
 * 插件本地化文本 (i18n/<locale>.json 覆盖 manifest 与 params 的显示文案)
 */
data class PluginLocalizedText(
    val name: String?,
    val description: String?,
    val paramLabels: Map<String, String>,
    val optionLabels: Map<String, Map<String, String>>,
)

object PluginLocalization {

    /**
     * 按当前应用语言加载插件 i18n 覆盖; 无匹配语言文件时返回 null (UI 回落英文原文)
     * 匹配顺序: 完整语言标签 (zh-CN) → 语言前缀 (zh)
     */
    fun load(context: Context, plugin: InstalledPlugin): PluginLocalizedText? {
        val manifest = plugin.manifest ?: return null
        if (manifest.i18n.isEmpty()) return null
        val locale = ConfigurationCompat.getLocales(context.resources.configuration)[0] ?: Locale.getDefault()
        val tag = locale.toLanguageTag()
        val path = manifest.i18n[tag]
            ?: manifest.i18n.entries.firstOrNull { it.key.equals(locale.language, ignoreCase = true) }?.value
            ?: manifest.i18n.entries.firstOrNull {
                it.key.substringBefore('-').equals(locale.language, ignoreCase = true)
            }?.value
            ?: return null
        if (!PluginPathGuard.isSafeRelativePath(path)) return null
        val text = PluginRepository.readEntryText(plugin, path) ?: return null
        return parse(text)
    }

    fun parse(json: String): PluginLocalizedText? {
        val root = try {
            JSONObject(json)
        } catch (_: Exception) {
            return null
        }
        val name = root.optString("name", "").ifBlank { null }
        val description = root.optString("description", "").ifBlank { null }
        val paramLabels = HashMap<String, String>()
        root.optJSONObject("params")?.let { obj ->
            for (key in obj.keys()) {
                val v = obj.optString(key, "")
                if (v.isNotBlank()) paramLabels[key] = v
            }
        }
        val optionLabels = HashMap<String, Map<String, String>>()
        root.optJSONObject("options")?.let { outer ->
            for (paramKey in outer.keys()) {
                val inner = outer.optJSONObject(paramKey) ?: continue
                val map = HashMap<String, String>()
                for (optKey in inner.keys()) {
                    val v = inner.optString(optKey, "")
                    if (v.isNotBlank()) map[optKey] = v
                }
                if (map.isNotEmpty()) optionLabels[paramKey] = map
            }
        }
        return PluginLocalizedText(name, description, paramLabels, optionLabels)
    }
}