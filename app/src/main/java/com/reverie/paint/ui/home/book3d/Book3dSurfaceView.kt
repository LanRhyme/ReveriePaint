/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.book3d

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.util.Log
import android.view.TextureView

/**
 * 承载书籍 GLES 渲染的 TextureView。
 *
 * 用 TextureView 而不是 GLSurfaceView: 后者是独立 surface 层, 会盖住同一窗口里画在它之后的
 * Compose 工具栏 (本仓库的液化 GLES 覆盖层已经踩过这个坑); TextureView 是普通 View, 层级天然按组合顺序。
 */
internal class Book3dSurfaceView(context: Context) :
    TextureView(context), TextureView.SurfaceTextureListener {

    val renderer = Book3dRenderer()

    private val egl = Book3dEgl()
    private val lock = Object()
    private var renderThread: Thread? = null
    private var surfaceTexture: SurfaceTexture? = null
    private var failures = 0
    private var shutdown = false

    @Volatile
    private var running = false
    private var dirty = false
    private var viewportWidth = 1
    private var viewportHeight = 1

    /** EGL 与着色器都就绪后回调 (主线程); 上下文重建后也会再回调一次, 调用方需要重传贴图 */
    var onSurfaceReady: (() -> Unit)? = null

    var onFailure: ((String) -> Unit)? = null

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun requestRender() {
        wake()
        if (!shutdown) restartIfDead()
    }

    private fun wake() {
        synchronized(lock) {
            dirty = true
            lock.notifyAll()
        }
    }

    /** 渲染线程意外退出后没人拉起它, 画面就会永远停在一帧上 —— 下次要帧时顺手把它救回来 */
    private fun restartIfDead() {
        if (running || failures >= MAX_RESTARTS) return
        val surface = surfaceTexture ?: return
        synchronized(this) {
            if (running || failures >= MAX_RESTARTS) return
            if (renderThread?.isAlive == true) return
            Log.i(TAG, "渲染线程已退出, 重新拉起 (失败次数=$failures)")
            running = true
            renderThread = Thread({ renderLoop(surface) }, "ReverieBook3d").apply { start() }
        }
    }

    /** 离开组合时主动收口: 停掉渲染线程并释放 GL 资源 (SurfaceTexture 销毁时也会走同一条路) */
    fun shutdown() {
        shutdown = true
        stopRendering()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        surfaceTexture = surface
        shutdown = false
        failures = 0
        viewportWidth = width
        viewportHeight = height
        running = true
        renderThread = Thread({ renderLoop(surface) }, "ReverieBook3d").apply { start() }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        viewportWidth = width
        viewportHeight = height
        requestRender()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        surfaceTexture = null
        stopRendering()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onDetachedFromWindow() {
        stopRendering()
        super.onDetachedFromWindow()
    }

    private fun stopRendering() {
        running = false
        wake()
        renderThread?.join(1500)
        renderThread = null
    }

    private fun fail(reason: String) {
        Log.w(TAG, "渲染线程退出: $reason")
        running = false
        failures++
        post { onFailure?.invoke(reason) }
    }

    private fun renderLoop(surface: SurfaceTexture) {
        if (!egl.init(surface)) {
            fail("EGL(ES3) initialization failed")
            return
        }
        if (!renderer.prepare()) {
            egl.release()
            fail("Shader or buffer creation failed")
            return
        }
        post { onSurfaceReady?.invoke() }
        try {
            while (running) {
                synchronized(lock) {
                    while (!dirty && running) lock.wait(RENDER_WAIT_MS)
                    dirty = false
                }
                if (!running) break
                if (!egl.makeCurrent()) {
                    fail("eglMakeCurrent failed")
                    break
                }
                try {
                    renderer.draw(viewportWidth, viewportHeight)
                } catch (t: Throwable) {
                    fail("Render frame error: ${t.javaClass.simpleName}")
                    break
                }
                if (!egl.swapBuffers(System.nanoTime())) {
                    fail("swapBuffers failed")
                    break
                }
            }
        } catch (t: Throwable) {
            fail("Render thread error: ${t.javaClass.simpleName}")
        } finally {
            if (egl.makeCurrent()) renderer.release()
            egl.release()
        }
    }

    private companion object {
        const val RENDER_WAIT_MS = 100L
        const val MAX_RESTARTS = 3
        const val TAG = "ReverieBook3d"
    }
}

private class Book3dEgl {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE

    fun init(window: Any): Boolean {
        release()
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            // 纸张之间靠深度测试互相遮挡, 缺了深度缓冲整本书会画成一片重叠
            EGL14.EGL_DEPTH_SIZE, 16,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val configCount = IntArray(1)
        // 先要 4x MSAA (纸页边缘锯齿很显眼), 拿不到就退回无抗锯齿
        val msaaAttributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 16,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SAMPLE_BUFFERS, 1,
            EGL14.EGL_SAMPLES, 4,
            EGL14.EGL_NONE,
        )
        val chosen = if (
            EGL14.eglChooseConfig(display, msaaAttributes, 0, configs, 0, 1, configCount, 0) && configCount[0] > 0
        ) {
            configs[0]
        } else {
            if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, configCount, 0) || configCount[0] <= 0) {
                return false
            }
            configs[0]
        }
        context = EGL14.eglCreateContext(
            display, chosen, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        if (context == EGL14.EGL_NO_CONTEXT) return false
        surface = EGL14.eglCreateWindowSurface(
            display, chosen, window, intArrayOf(EGL14.EGL_NONE), 0,
        )
        if (surface == EGL14.EGL_NO_SURFACE) return false
        return makeCurrent()
    }

    fun makeCurrent(): Boolean =
        display != EGL14.EGL_NO_DISPLAY && EGL14.eglMakeCurrent(display, surface, surface, context)

    fun swapBuffers(timestamp: Long): Boolean =
        EGLExt.eglPresentationTimeANDROID(display, surface, timestamp) &&
            display != EGL14.EGL_NO_DISPLAY && EGL14.eglSwapBuffers(display, surface)

    fun release() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT,
            )
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
        display = EGL14.EGL_NO_DISPLAY
        context = EGL14.EGL_NO_CONTEXT
        surface = EGL14.EGL_NO_SURFACE
    }
}
