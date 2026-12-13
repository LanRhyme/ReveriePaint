/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWasmRuntime.kt - WASM 像素算法沙盒的 Kotlin 侧包装 (专用工作线程 + 有界等待)
 *
 * 像素协议: 宿主把源像素 (预乘 RGBA) 拷入结果 bitmap, JNI 内 wasm3 原地处理模块 memory 后拷回;
 * 超时 (死循环模块) 仅隔离标记该插件, 宿主 UI/引擎线程不受影响
 */
package com.reverie.paint.core.plugin

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginParamValueCodec
import java.nio.ByteBuffer

class PluginWasmRuntime(
    private val wasmBytes: ByteArray,
    private val entryFunc: String = "process",
) : PluginPixelRuntime {

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    // 看门狗必须挂在独立于 WASM 工作线程的 Looper 上, 否则死循环模块会堵死自己的超时回调
    private val watchdogHandler = Handler(Looper.getMainLooper())
    private val watchdogToken = Any()
    private var resultBitmap: Bitmap? = null
    private var transfer: ByteBuffer? = null

    @Volatile
    override var compileError: String? = null
        private set

    override val isFailed: Boolean get() = compileError != null

    fun start(): Boolean {
        if (thread != null) return true
        thread = HandlerThread("reverie-plugin-wasm").also { it.start() }
        handler = Handler(thread!!.looper)
        return true
    }

    override fun renderAsync(
        src: Bitmap,
        schema: PluginParamSchema,
        values: Map<String, PluginParamValue>,
        seed: Float,
        onDone: (Bitmap?) -> Unit,
    ) {
        val h = handler ?: run { onDone(null); return }
        // wasm3 无指令 fuel: 死循环模块会占住工作线程, 看门狗超时先隔离回调,
        // 避免 pfBusy 永真导致预览卡死 (泄漏线程为已文档化的沙盒限制)
        val completed = java.util.concurrent.atomic.AtomicBoolean(false)
        val watchdog = Runnable {
            if (completed.compareAndSet(false, true)) {
                compileError = "wasm processing timed out (module isolated)"
                PluginDiagnostics.log("wasm.timeout", "entry" to entryFunc)
                onDone(null)
            }
        }
        watchdogHandler.postAtTime(watchdog, watchdogToken, SystemClock.uptimeMillis() + WATCHDOG_MS)
        h.post {
            val result = processInternal(src, schema, values)
            watchdogHandler.removeCallbacks(watchdog)
            if (completed.compareAndSet(false, true)) onDone(result)
        }
    }

    override fun recycleSource(bitmap: Bitmap) {
        val h = handler
        if (h != null) h.post { bitmap.recycle() } else bitmap.recycle()
    }

    private fun processInternal(
        src: Bitmap,
        schema: PluginParamSchema,
        values: Map<String, PluginParamValue>,
    ): Bitmap? {
        if (isFailed) return null
        val w = src.width
        val h = src.height
        val bytes = w * h * 4
        try {
            // 文档缩小时主动换小缓冲, 免得大图→小图后长期占住几十 MB
            if (transfer == null || transfer!!.capacity() < bytes || transfer!!.capacity() > bytes * 2) {
                transfer = ByteBuffer.allocate(bytes)
            }
            if (resultBitmap == null || resultBitmap!!.width != w || resultBitmap!!.height != h) {
                resultBitmap?.recycle()
                resultBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            }
            val buf = transfer!!
            buf.position(0)
            src.copyPixelsToBuffer(buf)
            buf.position(0)
            resultBitmap!!.copyPixelsFromBuffer(buf)
        } catch (oom: OutOfMemoryError) {
            // 工作线程上未捕获的 OOM 会直接杀进程: 降级成"该插件失败", 会话照常可取消/提交
            compileError = "out of memory allocating pixel buffers"
            PluginDiagnostics.log("wasm.oom", "w" to w, "h" to h)
            return null
        }
        val params = PluginParamValueCodec.toJson(values)
        val err = ReverieCoreBridge.pluginWasmProcess(wasmBytes, entryFunc, resultBitmap!!, params, MAX_PIXELS)
        if (err.isNotEmpty()) {
            compileError = err
            PluginDiagnostics.log("wasm.fail", "err" to err)
            return null
        }
        return resultBitmap
    }

    override fun destroy() {
        watchdogHandler.removeCallbacksAndMessages(watchdogToken)
        val h = handler
        val t = thread
        handler = null
        thread = null
        if (h != null) {
            h.post {
                resultBitmap?.recycle()
                resultBitmap = null
                transfer = null
            }
            h.post { t?.quitSafely() }
        } else {
            t?.quitSafely()
        }
    }

    companion object {
        /** 单次处理像素预算 (与 Shader 运行时一致) */
        const val MAX_PIXELS = 16_000_000L

        /** 异步渲染看门狗 (死循环模块隔离) */
        const val WATCHDOG_MS = 4_000L
    }
}