/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginGradientPack.kt - 资源包渐变解析 (reverie-gradients JSON, 纯 Kotlin 可单测)
 */
package com.reverie.paint.model.plugin

import org.json.JSONObject

/** 单个渐变色标 (position: 0f..1f, colorArgb: 32 位 ARGB) */
data class PluginGradientStop(val position: Float, val colorArgb: Int)

/** 一条渐变预设声明 */
data class PluginGradient(val name: String, val stops: List<PluginGradientStop>)

object PluginGradientPack {

    const val MAX_GRADIENTS = 32
    const val MIN_STOPS = 2
    const val MAX_STOPS = 16
    const val MAX_NAME_LENGTH = 100

    /**
     * 解析 reverie-gradients JSON; 无效返回 null
     *
     * {"format":"reverie-gradients","gradients":[{"name","stops":[{"pos":0..1,"color":"#RRGGBB"}]}]}
     * - stops 数量 2..16, pos 位于 [0,1] 且严格递增
     * - color 支持 #RRGGBB / #AARRGGBB (与色板包一致的十六进制约定)
     * - name 非空且 ≤100 字符, 每包 ≤32 条
     */
    fun parse(text: String): List<PluginGradient>? {
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            return null
        }
        if (root.optString("format", "") != "reverie-gradients") return null
        val arr = root.optJSONArray("gradients") ?: return null
        if (arr.length() == 0 || arr.length() > MAX_GRADIENTS) return null
        val result = ArrayList<PluginGradient>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: return null
            val name = obj.optString("name", "").trim()
            if (name.isEmpty() || name.length > MAX_NAME_LENGTH) return null
            val stopsArr = obj.optJSONArray("stops") ?: return null
            if (stopsArr.length() < MIN_STOPS || stopsArr.length() > MAX_STOPS) return null
            val stops = ArrayList<PluginGradientStop>(stopsArr.length())
            var prev = Double.NEGATIVE_INFINITY
            for (j in 0 until stopsArr.length()) {
                val stopObj = stopsArr.optJSONObject(j) ?: return null
                val pos = stopObj.optDouble("pos", Double.NaN)
                if (!pos.isFinite() || pos < 0.0 || pos > 1.0 || pos <= prev) return null
                prev = pos
                val argb = parseHexColor(stopObj.optString("color", "")) ?: return null
                stops.add(PluginGradientStop(pos.toFloat(), argb))
            }
            result.add(PluginGradient(name, stops))
        }
        return result
    }
}