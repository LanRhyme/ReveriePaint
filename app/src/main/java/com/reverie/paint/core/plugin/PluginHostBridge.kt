/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostBridge.kt - C++ 沙盒 host.invoke 的 Java 入口 (静态, 供 JNI 向上调用)
 *
 * pluginId 由 C++ 沙盒绑定注入 (JS 侧无法伪造), 权限校验在 ViewModel 分发层按授权集执行
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.dispatchPluginHostApi
import org.json.JSONObject

object PluginHostBridge {

    @JvmStatic
    fun invoke(pluginId: String, method: String, argsJson: String): String {
        val vm = PaintViewModel.currentInstance
            ?: return error("no active document session")
        return try {
            vm.dispatchPluginHostApi(pluginId, method, argsJson)
        } catch (e: Exception) {
            PluginDiagnostics.log("host.exception", "plugin" to pluginId, "method" to method, "msg" to e.message)
            error(e.message ?: e.javaClass.simpleName)
        }
    }

    internal fun error(message: String): String =
        JSONObject().put("ok", false).put("error", message).toString()

    internal fun ok(value: Any?): String =
        JSONObject().put("ok", true).put("value", value ?: JSONObject.NULL).toString()
}