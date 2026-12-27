// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.plugin

enum class PluginType(val wireName: String) {
    /** Shader 实时滤镜/程序化生成器 */
    FILTER_SHADER("filter_shader"),

    /** QuickJS 自动化脚本/批处理宏 */
    SCRIPT_JS("script_js"),

    /** WASM CPU 像素算法 */
    PIXEL_WASM("pixel_wasm"),

    /** 调色板等资源包 */
    RESOURCE_PACK("resource_pack"),
    ;

    companion object {
        private val byWire = entries.associateBy { it.wireName }
        fun fromWire(value: String): PluginType? = byWire[value.trim().lowercase()]
    }
}
