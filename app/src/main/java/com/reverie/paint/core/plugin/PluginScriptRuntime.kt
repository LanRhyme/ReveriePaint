/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginScriptRuntime.kt - QuickJS 沙盒的 Kotlin 侧生命周期包装
 *
 * 独立 HandlerThread ("reverie-plugin-js") 保证 QuickJS 运行时线程亲和;
 * 所有 JNI 调用串行排队, 阻塞等待有界 (超时保护在 C++ 中断 handler 兜底)
 */
package com.reverie.paint.core.plugin

import android.os.Handler
import android.os.HandlerThread
import com.reverie.paint.core.ReverieCoreBridge
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PluginScriptRuntime(private val pluginId: String) {

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var handle: Long = 0

    val isAlive: Boolean get() = handle != 0L

    /** 创建线程与 JS 运行时; 失败返回 false */
    fun start(memoryLimitBytes: Long, stackLimitBytes: Long): Boolean {
        if (thread != null) return isAlive
        val t = HandlerThread("reverie-plugin-js").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        handler = h
        var ok = false
        val latch = CountDownLatch(1)
        h.post {
            handle = ReverieCoreBridge.pluginJsCreate(pluginId, memoryLimitBytes, stackLimitBytes)
            ok = handle != 0L
            latch.countDown()
        }
        latch.await(3, TimeUnit.SECONDS)
        if (!ok) {
            PluginDiagnostics.log("script.createFail", "id" to pluginId)
        }
        return ok
    }

    /** 执行全局脚本; null = 成功, 否则错误描述 */
    fun evalBlocking(code: String, filename: String, timeoutMs: Long): String? {
        val h = handler ?: return "runtime not started"
        var error: String? = "runtime unavailable"
        val latch = CountDownLatch(1)
        h.post {
            val err = ReverieCoreBridge.pluginJsEval(handle, code, filename, timeoutMs)
            error = err.ifEmpty { null }
            latch.countDown()
        }
        if (!latch.await(timeoutMs + 2000, TimeUnit.MILLISECONDS)) return "script host wait timed out"
        return error
    }

    /** 调用全局函数; 返回 JSON 信封 */
    fun callBlocking(fnName: String, argsJson: String, timeoutMs: Long): String {
        val h = handler ?: return PluginHostBridge.error("runtime not started")
        var result = PluginHostBridge.error("runtime unavailable")
        val latch = CountDownLatch(1)
        h.post {
            result = ReverieCoreBridge.pluginJsCall(handle, fnName, argsJson, timeoutMs)
            latch.countDown()
        }
        if (!latch.await(timeoutMs + 2000, TimeUnit.MILLISECONDS)) {
            return PluginHostBridge.error("script host wait timed out")
        }
        return result
    }

    fun destroy() {
        val h = handler
        val t = thread
        handler = null
        thread = null
        val oldHandle = handle
        handle = 0
        if (h != null && oldHandle != 0L) {
            h.post { ReverieCoreBridge.pluginJsDestroy(oldHandle) }
            h.post { t?.quitSafely() }
        } else {
            t?.quitSafely()
        }
    }
}