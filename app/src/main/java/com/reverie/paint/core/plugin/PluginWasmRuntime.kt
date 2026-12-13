/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWasmRuntime.kt - WASM 像素算法沙盒的 Kotlin 侧包装 (专用工作线程 + 有界等待)
 *
 * 像素协议: 宿主把源像素 (预乘 RGBA) 拷入结果 bitmap, JNI 内 wasm3 原地处理模块 memory 后拷回;
 * C++ wasm3 解释器内置 4000ms deadline 原子中断 (死循环模块直接以 "wasm timed out" 退出而不泄漏线程),
 * Kotlin 侧 5000ms 看门狗仅作兜底隔离, 并统一向上汇报清晰的错误状态。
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
import java.util.concurrent.atomic.AtomicBoolean

class PluginWasmRuntime(
    private val wasmBytes: ByteArray,
    private val entryFunc: String = "process",
) : PluginPixelRuntime {

    @Volatile
    private var thread: HandlerThread? = null
    @Volatile
    private var handler: Handler? = null
    @Volatile
    private var destroyed = false
    // 兜底看门狗挂在独立于 WASM 工作线程的 Looper 上; 正常超时由 C++ 4000ms deadline 先行返回
    private val watchdogHandler = Handler(Looper.getMainLooper())
    private val watchdogToken = Any()
    private var resultBitmap: Bitmap? = null
    private var transfer: ByteBuffer? = null

    @Volatile
    override var compileError: String? = null
        private set

    override val isFailed: Boolean get() = compileError != null

    fun start(): Boolean {
        if (destroyed) return false
        if (thread != null) return true
        val t = HandlerThread("reverie-plugin-wasm").also { it.start() }
        thread = t
        handler = Handler(t.looper)
        return true
    }

    override fun renderAsync(
        src: Bitmap,
        schema: PluginParamSchema,
        values: Map<String, PluginParamValue>,
        seed: Float,
        onDone: (Bitmap?) -> Unit,
    ) {
        val h = if (destroyed) null else handler
        if (h == null) {
            onDone(null)
            return
        }
        val completed = AtomicBoolean(false)
        val watchdog = Runnable {
            if (completed.compareAndSet(false, true)) {
                if (!destroyed && compileError == null) {
                    compileError = "wasm processing timed out (module isolated)"
                }
                PluginDiagnostics.log("wasm.timeout", "entry" to entryFunc)
                onDone(null)
            }
        }
        watchdogHandler.postAtTime(watchdog, watchdogToken, SystemClock.uptimeMillis() + WATCHDOG_MS)
        val posted = h.post {
            val result = if (destroyed) null else processInternal(src, values)
            watchdogHandler.removeCallbacks(watchdog)
            if (completed.compareAndSet(false, true)) {
                onDone(if (destroyed) null else result)
            }
        }
        if (!posted) {
            watchdogHandler.removeCallbacks(watchdog)
            if (completed.compareAndSet(false, true)) onDone(null)
        }
    }

    override fun recycleSource(bitmap: Bitmap) {
        val h = handler
        if (h != null && !destroyed) {
            if (!h.post { bitmap.recycle() }) bitmap.recycle()
        } else {
            bitmap.recycle()
        }
    }

    private fun processInternal(
        src: Bitmap,
        values: Map<String, PluginParamValue>,
    ): Bitmap? {
        if (destroyed || isFailed) return null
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
        } catch (_: OutOfMemoryError) {
            // 工作线程上未捕获的 OOM 会直接杀进程: 降级成"该插件失败", 会话照常可取消/提交
            compileError = "out of memory allocating pixel buffers"
            PluginDiagnostics.log("wasm.oom", "w" to w, "h" to h)
            return null
        }
        val params = PluginParamValueCodec.toJson(values)
        val err = ReverieCoreBridge.pluginWasmProcess(wasmBytes, entryFunc, resultBitmap!!, params, MAX_PIXELS)
        if (destroyed) return null
        if (err.isNotEmpty()) {
            compileError = err
            PluginDiagnostics.log("wasm.fail", "err" to err)
            return null
        }
        return resultBitmap
    }

    override fun destroy() {
        destroyed = true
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

        /** 异步渲染兜底看门狗 (略高于 C++ wasm3 默认 4000ms deadline, 先收 C++ 精确错误) */
        const val WATCHDOG_MS = 5_000L
    }
}