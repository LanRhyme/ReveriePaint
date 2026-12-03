/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWasmRuntime.kt - WASM 像素算法沙盒的 Kotlin 侧包装 (专用工作线程 + 有界等待)
 *
 * 像素协议: 宿主把源像素拷入结果 bitmap, JNI 内 wasm3 原地处理模块 memory 后拷回;
 * 超时 (死循环模块) 仅隔离标记该插件, 宿主 UI/引擎线程不受影响
 */
package com.reverie.paint.core.plugin

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginParamValueCodec
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PluginWasmRuntime(
    private val wasmBytes: ByteArray,
    private val entryFunc: String = "process",
) : PluginPixelRuntime {

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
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
        h.post {
            val result = processInternal(src, schema, values)
            if (completed.compareAndSet(false, true)) onDone(result)
        }
        h.postDelayed({
            if (completed.compareAndSet(false, true)) {
                compileError = "wasm processing timed out (module isolated)"
                PluginDiagnostics.log("wasm.timeout", "entry" to entryFunc)
                onDone(null)
            }
        }, WATCHDOG_MS)
    }

    override fun recycleSource(bitmap: Bitmap) {
        val h = handler
        if (h != null) h.post { bitmap.recycle() } else bitmap.recycle()
    }

    override fun renderBlocking(
        src: Bitmap,
        schema: PluginParamSchema,
        values: Map<String, PluginParamValue>,
        seed: Float,
        timeoutMs: Long,
    ): Bitmap? {
        val h = handler ?: return null
        var result: Bitmap? = null
        val latch = CountDownLatch(1)
        h.post {
            result = processInternal(src, schema, values)
            latch.countDown()
        }
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            compileError = "wasm processing timed out (module isolated)"
            PluginDiagnostics.log("wasm.timeout", "entry" to entryFunc)
            return null
        }
        return result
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
        if (transfer == null || transfer!!.capacity() < bytes) {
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