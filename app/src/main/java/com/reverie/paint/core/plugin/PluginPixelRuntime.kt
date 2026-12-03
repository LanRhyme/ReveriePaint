/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPixelRuntime.kt - 插件像素处理器统一接口 (Shader GLES / WASM CPU 两种沙盒)
 */
package com.reverie.paint.core.plugin

import android.graphics.Bitmap
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue

interface PluginPixelRuntime {
    val isFailed: Boolean
    val compileError: String?

    fun renderAsync(
        src: Bitmap,
        schema: PluginParamSchema,
        values: Map<String, PluginParamValue>,
        seed: Float,
        onDone: (Bitmap?) -> Unit,
    )

    fun renderBlocking(
        src: Bitmap,
        schema: PluginParamSchema,
        values: Map<String, PluginParamValue>,
        seed: Float,
        timeoutMs: Long = 3000,
    ): Bitmap?

    /** 在工作线程排队回收源位图 (排在在途 render 之后, 防 use-after-recycle) */
    fun recycleSource(bitmap: Bitmap)

    fun destroy()
}