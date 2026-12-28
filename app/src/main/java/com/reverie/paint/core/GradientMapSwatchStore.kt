/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import androidx.core.content.edit
import com.reverie.paint.model.GradientMapSwatch
import com.reverie.paint.model.GradientMapSwatchCodec

/**
 * 渐变映射的色卡库。与填充渐变工具的 [GradientPresetManager] 相互独立 (各自的
 * SharedPreferences key), 两边保存的渐变互不可见。
 */
object GradientMapSwatchStore {
    private const val PREFS_KEY = "gradient_map_swatches_json"

    fun load(context: Context): List<GradientMapSwatch> {
        val prefs = context.getSharedPreferences("paint_prefs", Context.MODE_PRIVATE)
        val json = try {
            prefs.getString(PREFS_KEY, null)
        } catch (_: ClassCastException) {
            null
        }
        return json?.let(GradientMapSwatchCodec::decode).orEmpty()
    }

    fun save(context: Context, swatches: List<GradientMapSwatch>) {
        val prefs = context.getSharedPreferences("paint_prefs", Context.MODE_PRIVATE)
        prefs.edit { putString(PREFS_KEY, GradientMapSwatchCodec.encode(swatches)) }
    }
}
