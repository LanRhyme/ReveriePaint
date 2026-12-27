/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

internal fun isAccentHex(hex: String): Boolean =
    hex.length == 7 && hex.startsWith('#') && (1..6).all { hex[it].digitToIntOrNull(16) != null }

/** 旧版只保存色值，非预设色来自自定义取色器。显式记录来源后允许自定义色与预设同值。 */
internal fun isCustomAccent(hex: String): Boolean = accentPresets.none { it.equals(hex, ignoreCase = true) }
