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

/**
 * 宿主前置脚本: 只向 host 对象追加 base64 编解码 (pixels.read/write 的二进制通道),
 * 不触碰任何全局符号; 插件可用 host.base64.encode(Uint8Array) / host.base64.decode(string)
 */
private const val HOST_PRELUDE = """
(function () {
  var T = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  function encode(u8) {
    var n = u8.length, out = "", i = 0;
    for (; i + 2 < n; i += 3) {
      var v = (u8[i] << 16) | (u8[i + 1] << 8) | u8[i + 2];
      out += T.charAt((v >> 18) & 63) + T.charAt((v >> 12) & 63) + T.charAt((v >> 6) & 63) + T.charAt(v & 63);
    }
    var rem = n - i;
    if (rem === 1) {
      var a = u8[i] << 16;
      out += T.charAt((a >> 18) & 63) + T.charAt((a >> 12) & 63) + "==";
    } else if (rem === 2) {
      var b = (u8[i] << 16) | (u8[i + 1] << 8);
      out += T.charAt((b >> 18) & 63) + T.charAt((b >> 12) & 63) + T.charAt((b >> 6) & 63) + "=";
    }
    return out;
  }
  function decode(s) {
    var clean = String(s).replace(/[^A-Za-z0-9+/]/g, "");
    var n = clean.length, out = new Uint8Array(Math.floor(n * 3 / 4)), o = 0, acc = 0, bits = 0;
    for (var i = 0; i < n; i++) {
      acc = (acc << 6) | T.indexOf(clean.charAt(i));
      bits += 6;
      if (bits >= 8) {
        bits -= 8;
        out[o++] = (acc >> bits) & 255;
        acc &= (1 << bits) - 1;
      }
    }
    return out.subarray(0, o);
  }
  host.base64 = { encode: encode, decode: decode };
})();
"""

/**
 * 单次运行的 QuickJS 沙盒包装。
 *
 * 实例**不可复用**: destroy 之后旧工作线程上排队中的任务仍会读 `handle`, 复用实例会让旧任务销毁新句柄
 * (调用方一律每轮 new 一个实例并在 finally 里 destroy)。
 */
class PluginScriptRuntime(private val pluginId: String) {

    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    /** 只在工作线程上读写 (isAlive 例外), 销毁前由工作线程清零, 避免调用线程抢先清零导致漏销毁 */
    @Volatile
    private var handle: Long = 0

    /** 本次运行令牌: 在工作线程执行任何 JS 前写入 ThreadLocal, 供 host.invoke 识别运行归属 */
    var runToken: Long = 0L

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
            PluginRunContext.token.set(runToken)
            handle = ReverieCoreBridge.pluginJsCreate(pluginId, memoryLimitBytes, stackLimitBytes)
            ok = handle != 0L
            latch.countDown()
        }
        latch.await(3, TimeUnit.SECONDS)
        if (!ok) {
            PluginDiagnostics.log("script.createFail", "id" to pluginId)
            // 创建失败/等待超时: 立即回收线程, 并销毁可能已建好的运行时, 否则每次运行泄漏一条 HandlerThread
            handler = null
            thread = null
            // 销毁排在创建之后执行: 在工作线程上读并清零 handle, 覆盖"等待超时但创建已排队成功"的情形
            h.post {
                val created = handle
                handle = 0
                if (created != 0L) ReverieCoreBridge.pluginJsDestroy(created)
            }
            h.post { t.quitSafely() }
            return false
        }
        // 宿主前置脚本: 只做加法 (host.base64), 失败不阻断插件本身
        val preludeError = evalBlocking(HOST_PRELUDE, "<host-prelude>", 2_000L)
        if (preludeError != null) {
            PluginDiagnostics.log("script.preludeFail", "id" to pluginId, "err" to preludeError.take(200))
        }
        return true
    }

    /** 执行全局脚本; null = 成功, 否则错误描述 */
    fun evalBlocking(code: String, filename: String, timeoutMs: Long): String? {
        val h = handler ?: return "runtime not started"
        var error: String? = "runtime unavailable"
        val latch = CountDownLatch(1)
        h.post {
            PluginRunContext.token.set(runToken)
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
            PluginRunContext.token.set(runToken)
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
        if (h != null) {
            // 句柄只在工作线程上读取与清零: 调用线程先清零会让排队中的销毁读不到句柄 (原生运行时泄漏)
            h.post {
                val old = handle
                handle = 0
                if (old != 0L) ReverieCoreBridge.pluginJsDestroy(old)
                t?.quitSafely()
            }
        } else {
            t?.quitSafely()
        }
    }
}