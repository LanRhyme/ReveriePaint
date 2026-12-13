/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPixelRegion.kt - 脚本插件像素区域的纯逻辑校验 (无 Android 依赖, 可单测)
 */
package com.reverie.paint.model.plugin

/** 单次 pixels.read / pixels.write 允许的区域像素上限 (1024x1024) */
const val PLUGIN_PIXEL_REGION_MAX: Long = 1L * 1024 * 1024

/** 像素 API 支持的文档像素上限 (2048x2048); 超出直接拒绝, 避免整幅位图 + 缓冲双份分配 OOM */
const val PLUGIN_PIXEL_DOC_MAX: Long = 4L * 1024 * 1024

/**
 * 校验像素区域落在文档内且不超预算
 *
 * @return null 表示合法, 否则为可直接回给脚本的错误描述
 */
fun validatePluginPixelRegion(
    docWidth: Int,
    docHeight: Int,
    x: Int,
    y: Int,
    width: Int,
    height: Int,
): String? {
    if (docWidth <= 0 || docHeight <= 0) return "no active document"
    if (docWidth.toLong() * docHeight > PLUGIN_PIXEL_DOC_MAX) return "document too large for pixel API"
    if (x < 0 || y < 0) return "x/y must be >= 0"
    if (width <= 0 || height <= 0) return "width/height must be > 0"
    if (x.toLong() + width > docWidth || y.toLong() + height > docHeight) {
        return "region out of document bounds"
    }
    if (width.toLong() * height > PLUGIN_PIXEL_REGION_MAX) {
        return "region too large (max $PLUGIN_PIXEL_REGION_MAX px)"
    }
    return null
}
