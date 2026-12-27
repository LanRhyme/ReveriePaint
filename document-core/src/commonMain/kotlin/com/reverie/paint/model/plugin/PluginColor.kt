// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.plugin

/**
 * 解析 #RRGGBB / #AARRGGBB 十六进制颜色为 ARGB Int (纯 Kotlin, 不依赖 android.graphics)
 */
fun parseHexColor(raw: String): Int? {
    val s = raw.trim()
    if (!s.startsWith("#")) return null
    val hex = s.substring(1)
    if (hex.length != 6 && hex.length != 8) return null
    if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    val v = hex.toLong(16)
    return if (hex.length == 6) (0xFF000000L or v).toInt() else v.toInt()
}
