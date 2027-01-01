/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.model.brushTextureModeCode
import com.reverie.paint.model.brushTextureModeName

/**
 * Krita 纹理模式枚举（KisTextureOptionData.h:29-46 `TexturingMode`），按整数下标排列（W-03 / D-3）。
 *
 * 旧版 UI 用 hard_light/soft_light 等 Krita 不存在的名字，[toInt] 把旧名按旧写入器的整数
 * 映射兼容过来（旧写入器 KppHelper:953-965 / 原生 RCB:1735-1742 的同一张表），并记日志。
 */
object TextureModes {
    val NAMES: List<String> = com.reverie.paint.model.brushTextureModes

    fun toInt(name: String?): Int = brushTextureModeCode(name) { alias, code ->
        BrushDiagnostics.log("texture_mode_alias", "from" to alias, "to" to code)
    }

    fun nameOf(code: Int): String = brushTextureModeName(code)
}
