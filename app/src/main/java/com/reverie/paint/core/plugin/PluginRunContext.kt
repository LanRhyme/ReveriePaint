/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginRunContext.kt - 脚本/控制台运行令牌 (JS 工作线程 ThreadLocal)
 *
 * host.invoke 向上调用发生在 JS 工作线程上, 令牌由 PluginScriptRuntime 在该线程写入;
 * 分发层据此判断这次调用属于哪一次运行, 过期运行 (文档已切换 / 已被新运行取代) 一律拒绝,
 * 避免旧文档的脚本把写操作落到新文档上
 */
package com.reverie.paint.core.plugin

internal object PluginRunContext {
    val token = ThreadLocal<Long>()
}
