/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPalettePack.kt - 资源包色板解析 (reverie-palette JSON 与 GIMP .gpl, 纯 Kotlin 可单测)
 */
package com.reverie.paint.model.plugin

import org.json.JSONObject

data class PluginPalette(val name: String, val colors: List<String>)

object PluginPalettePack {

    const val MAX_PALETTES = 16
    const val MAX_COLORS = 256
    const val MAX_NAME_LENGTH = 100

    /**
     * 按内容嗅探格式解析色板包; 无效返回 null
     * - JSON: {"format":"reverie-palette","version":1,"palettes":[{"name","colors":["#RRGGBB"]}]}
     * - GIMP: 首行 "GIMP Palette", 后续 "R G B [名称]" 行
     */
    fun parse(text: String): List<PluginPalette>? {
        val trimmed = text.trimStart()
        return if (trimmed.startsWith("GIMP Palette")) {
            parseGpl(trimmed)
        } else {
            parseJson(trimmed)
        }
    }

    private fun parseJson(text: String): List<PluginPalette>? {
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            return null
        }
        val arr = root.optJSONArray("palettes") ?: return null
        if (arr.length() == 0 || arr.length() > MAX_PALETTES) return null
        val result = ArrayList<PluginPalette>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: return null
            val name = obj.optString("name", "").trim()
            if (name.isEmpty() || name.length > MAX_NAME_LENGTH) return null
            val colorsArr = obj.optJSONArray("colors") ?: return null
            if (colorsArr.length() == 0 || colorsArr.length() > MAX_COLORS) return null
            val colors = ArrayList<String>(colorsArr.length())
            for (j in 0 until colorsArr.length()) {
                val argb = parseHexColor(colorsArr.optString(j, "")) ?: return null
                colors.add("#%06X".format(argb and 0xFFFFFF))
            }
            result.add(PluginPalette(name, colors))
        }
        return result
    }

    private fun parseGpl(text: String): List<PluginPalette>? {
        val lines = text.lines()
        if (lines.isEmpty() || !lines[0].trim().startsWith("GIMP Palette")) return null
        var name = "GIMP Palette"
        val colors = ArrayList<String>()
        for (line in lines.drop(1)) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) continue
            if (t.startsWith("Name:", ignoreCase = true)) {
                name = t.substringAfter(':').trim().ifBlank { name }
                continue
            }
            if (t.startsWith("Columns:", ignoreCase = true)) continue
            val parts = t.split(Regex("\\s+"), limit = 4)
            if (parts.size < 3) continue
            val r = parts[0].toIntOrNull() ?: continue
            val g = parts[1].toIntOrNull() ?: continue
            val b = parts[2].toIntOrNull() ?: continue
            if (r !in 0..255 || g !in 0..255 || b !in 0..255) continue
            if (colors.size >= MAX_COLORS) break
            colors.add("#%02X%02X%02X".format(r, g, b))
        }
        if (colors.isEmpty()) return null
        return listOf(PluginPalette(name.take(MAX_NAME_LENGTH), colors))
    }
}