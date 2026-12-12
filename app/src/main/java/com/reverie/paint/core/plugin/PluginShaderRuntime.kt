/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginShaderRuntime.kt - 插件 Shader 离屏 GLES 运行时 (独立 EGL 上下文 + pbuffer)
 *
 * 宿主固定顶点着色器 + 插件 fragment shader; 源纹理为预乘 RGBA, 输出 gl_FragColor 亦为预乘 RGBA,
 * glReadPixels 回读已是顶向下 (宿主不做翻转), 交还引擎写回。编译/链接失败仅隔离该插件, 不影响内置滤镜。
 *
 * Uniform 约定 (见 docs/PLUGIN-SYSTEM.md):
 *   sampler2D uInput; vec2 uResolution; float uTime; float uSeed;
 *   params.json 自定义: float/int/toggle/select → float u<key>; color → vec4 u<key>; point2d → vec2 u<key>
 *   参数 uniform 先按 "u"+key 原样解析, 缺失时回落首字母大写的 "u"+Key (兼容第三方插件),
 *   两种写法都没有时按 key 记一次诊断日志 (位置按 key 缓存, 每个 shader 只解析一次)
 */
package com.reverie.paint.core.plugin

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

class PluginShaderRuntime(private val fragmentSource: String) : PluginPixelRuntime {

    /** 单次渲染像素预算 (防 OOM / 超 GL 纹理上限) */
    var maxPixels: Int = 16_000_000

    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    private var display: EGLDisplay? = null
    private var context: EGLContext? = null
    private var surface: EGLSurface? = null
    private var surfaceW = 0
    private var surfaceH = 0

    private var program = 0
    private var texture = 0
    private var vertexBuffer: FloatBuffer? = null
    private var readBuffer: ByteBuffer? = null
    private var uploadBuffer: ByteBuffer? = null
    private var resultBitmap: Bitmap? = null

    private val uniformLocations = HashMap<String, Int>()

    /** 参数 uniform 位置 (按 params.json 的 key 缓存, 每个 shader 每个 key 只解析一次) */
    private val paramLocations = HashMap<String, Int>()
    private var maxTextureSize = 0

    @Volatile
    override var compileError: String? = null
        private set

    override val isFailed: Boolean get() = compileError != null

    fun start() {
        if (thread != null) return
        thread = HandlerThread("reverie-plugin-gl").also { it.start() }
        handler = Handler(thread!!.looper)
    }

    override fun destroy() {
        val h = handler
        val t = thread
        if (h != null) {
            h.post { releaseGl() }
            h.post { t?.quitSafely() }
        } else {
            t?.quitSafely()
        }
        thread = null
        handler = null
    }

    override fun recycleSource(bitmap: Bitmap) {
        // 在工作线程排队回收, 保证排在任何在途 render 之后, 避免 use-after-recycle
        val h = handler
        if (h != null) h.post { bitmap.recycle() } else bitmap.recycle()
    }

    /** 异步渲染 (GL 线程); 结果 bitmap 由运行时持有, 调用方用完前不得再次 render */
    override fun renderAsync(
        src: Bitmap,
        schema: PluginParamSchema,
        values: Map<String, PluginParamValue>,
        seed: Float,
        onDone: (Bitmap?) -> Unit,
    ) {
        val h = handler ?: run { onDone(null); return }
        h.post {
            val result = renderInternal(src, schema, values, seed)
            onDone(result)
        }
    }

    // ---------------------------------------------------------------- GL 内部

    private fun renderInternal(
        src: Bitmap,
        schema: PluginParamSchema,
        values: Map<String, PluginParamValue>,
        seed: Float,
    ): Bitmap? {
        if (isFailed) return null
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0 || w.toLong() * h > maxPixels) {
            compileError = "pixel budget exceeded: ${w}x$h"
            return null
        }
        if (!ensureEgl(w, h)) return null
        if (!ensureProgram()) return null
        if (maxTextureSize == 0) {
            val limit = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, limit, 0)
            maxTextureSize = limit[0]
        }
        if (maxTextureSize > 0 && (w > maxTextureSize || h > maxTextureSize)) {
            compileError = "canvas exceeds GL max texture size ($maxTextureSize)"
            return null
        }
        if (!ensureBuffers(w, h)) return null

        GLES20.glViewport(0, 0, w, h)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        // 裸字节上传: JNI 写入 bitmap 内存的是预乘 RGBA 字节流, 走 GLUtils.texImage2D(Bitmap)
        // 会经 Bitmap 语义通道 (ARGB 通道序/预乘) 改写, 与 uInput 的预乘 RGBA 约定不符
        val upload = uploadBuffer!!
        upload.clear()
        src.copyPixelsToBuffer(upload)
        upload.position(0)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, upload,
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        GLES20.glUseProgram(program)
        setUniform1i("uInput", 0)
        setUniform2f("uResolution", w.toFloat(), h.toFloat())
        setUniform1f("uTime", 0f)
        setUniform1f("uSeed", seed)
        for (def in schema.params) {
            val v = values[def.key] ?: def.defaultValue()
            // 位置按 key 缓存, 渲染热路径不再拼字符串
            val l = paramLoc(def.key)
            when (def) {
                is PluginParamDef.FloatSlider ->
                    uniform1f(l, (v as? PluginParamValue.FloatVal)?.value ?: def.default)
                is PluginParamDef.IntSlider ->
                    uniform1f(l, ((v as? PluginParamValue.IntVal)?.value ?: def.default).toFloat())
                is PluginParamDef.Toggle ->
                    uniform1f(l, if ((v as? PluginParamValue.BoolVal)?.value == true) 1f else 0f)
                is PluginParamDef.Select -> {
                    val sel = (v as? PluginParamValue.SelectVal)?.value ?: def.default
                    val idx = def.options.indexOfFirst { it.value == sel }.coerceAtLeast(0)
                    uniform1f(l, idx.toFloat())
                }
                is PluginParamDef.Color -> {
                    val argb = (v as? PluginParamValue.ColorVal)?.argb ?: def.defaultArgb
                    uniform4f(
                        l,
                        ((argb shr 16) and 0xFF) / 255f,
                        ((argb shr 8) and 0xFF) / 255f,
                        (argb and 0xFF) / 255f,
                        ((argb ushr 24) and 0xFF) / 255f,
                    )
                }
                is PluginParamDef.Point2D -> {
                    val p = v as? PluginParamValue.PointVal
                    uniform2f(l, p?.x ?: def.defaultX, p?.y ?: def.defaultY)
                }
            }
        }

        val aPos = GLES20.glGetAttribLocation(program, "aPos")
        vertexBuffer!!.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)

        val read = readBuffer!!
        read.position(0)
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, read)
        val err = GLES20.glGetError()
        if (err != GLES20.GL_NO_ERROR) {
            PluginDiagnostics.log("shader.glError", "err" to err)
            return null
        }
        // 纹理 t=0 = 画布顶行, 全屏 quad 使 v=0 落在 framebuffer 底行,
        // glReadPixels 行 0 = framebuffer 底行 = 画布顶行 → 回读已是顶向下, 无需翻转
        read.position(0)
        val result = resultBitmap!!
        result.copyPixelsFromBuffer(read)
        return result
    }

    private fun ensureEgl(w: Int, h: Int): Boolean {
        // 复用成功直接返回; 复用失败或尺寸变化都落到下面的完整重建, 只有重建也失败才写 compileError
        // (一次瞬时 makeCurrent 失败不该让整个滤镜会话报废)
        if (display != null && surfaceW == w && surfaceH == h && surface != null &&
            EGL14.eglMakeCurrent(display, surface, surface, context)
        ) {
            return true
        }
        // 旧上下文里的 program/texture/uniform 缓存全部随上下文失效, 不清会拿到悬垂 GL 名字
        releaseGlContextOnly()
        val existing = display
        val d = existing ?: EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (d == EGL14.EGL_NO_DISPLAY) {
            compileError = "eglGetDisplay failed"
            return false
        }
        if (existing == null) {
            val version = IntArray(2)
            if (!EGL14.eglInitialize(d, version, 0, version, 1)) {
                compileError = "eglInitialize failed"
                return false
            }
        }
        val attribs = intArrayOf(
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(d, attribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] == 0) {
            compileError = "eglChooseConfig failed"
            return false
        }
        val config = configs[0]!!
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val ctx = EGL14.eglCreateContext(d, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (ctx == EGL14.EGL_NO_CONTEXT) {
            compileError = "eglCreateContext failed"
            return false
        }
        val pbAttribs = intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE)
        val surf = EGL14.eglCreatePbufferSurface(d, config, pbAttribs, 0)
        if (surf == EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroyContext(d, ctx)
            compileError = "eglCreatePbufferSurface failed"
            return false
        }
        if (!EGL14.eglMakeCurrent(d, surf, surf, ctx)) {
            EGL14.eglDestroySurface(d, surf)
            EGL14.eglDestroyContext(d, ctx)
            compileError = "eglMakeCurrent failed"
            return false
        }
        display = d
        context = ctx
        surface = surf
        surfaceW = w
        surfaceH = h
        return true
    }

    private fun ensureProgram(): Boolean {
        if (program != 0) return true
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SRC) ?: return false
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource) ?: return false
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val status = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            compileError = "link: " + GLES20.glGetProgramInfoLog(prog)
            GLES20.glDeleteProgram(prog)
            return false
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        program = prog
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        texture = tex[0]
        return true
    }

    private fun compileShader(type: Int, source: String): Int? {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            compileError = (if (type == GLES20.GL_VERTEX_SHADER) "vertex: " else "fragment: ") +
                GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            PluginDiagnostics.log("shader.compileFail", "err" to compileError)
            return null
        }
        return shader
    }

    private fun ensureBuffers(w: Int, h: Int): Boolean {
        val bytes = w * h * 4
        try {
            // 文档缩小时主动换小缓冲, 免得大图→小图后长期占住几十 MB
            if (readBuffer == null || readBuffer!!.capacity() < bytes || readBuffer!!.capacity() > bytes * 2) {
                // glReadPixels 直接写 direct buffer, 省掉 heap buffer 的额外 JNI 拷贝
                readBuffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
            }
            if (uploadBuffer == null || uploadBuffer!!.capacity() < bytes || uploadBuffer!!.capacity() > bytes * 2) {
                uploadBuffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
            }
            if (resultBitmap == null || resultBitmap!!.width != w || resultBitmap!!.height != h) {
                resultBitmap?.recycle()
                resultBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            }
            if (vertexBuffer == null) {
                vertexBuffer = ByteBuffer.allocateDirect(4 * 2 * 4)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer()
                    .put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            }
        } catch (oom: OutOfMemoryError) {
            // 工作线程上未捕获的 OOM 会直接杀进程: 降级成"该插件失败", 会话照常可取消/提交
            compileError = "out of memory allocating pixel buffers"
            PluginDiagnostics.log("shader.oom", "w" to w, "h" to h)
            return false
        }
        return true
    }

    private fun loc(name: String): Int =
        uniformLocations.getOrPut(name) { GLES20.glGetUniformLocation(program, name) }

    /**
     * 参数 uniform 位置: 先试 "u"+key, 再试首字母大写的 "u"+Key (兼容第三方插件的旧式命名);
     * 结果按 key 缓存, 每个 shader 只解析一次; 两种写法都缺失时记一次诊断日志 (不留静默 0)
     */
    private fun paramLoc(key: String): Int {
        paramLocations[key]?.let { return it }
        val lower = GLES20.glGetUniformLocation(program, "u" + key)
        val resolved = if (lower >= 0) {
            lower
        } else {
            GLES20.glGetUniformLocation(program, "u" + key.replaceFirstChar { it.uppercase() })
        }
        paramLocations[key] = resolved
        if (resolved < 0) PluginDiagnostics.log("shader.uniformMissing", "key" to key)
        return resolved
    }

    private fun uniform1f(location: Int, v: Float) {
        if (location >= 0) GLES20.glUniform1f(location, v)
    }

    private fun uniform2f(location: Int, x: Float, y: Float) {
        if (location >= 0) GLES20.glUniform2f(location, x, y)
    }

    private fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float) {
        if (location >= 0) GLES20.glUniform4f(location, x, y, z, w)
    }

    private fun setUniform1i(name: String, v: Int) {
        val l = loc(name)
        if (l >= 0) GLES20.glUniform1i(l, v)
    }

    private fun setUniform1f(name: String, v: Float) {
        val l = loc(name)
        if (l >= 0) GLES20.glUniform1f(l, v)
    }

    private fun setUniform2f(name: String, x: Float, y: Float) {
        val l = loc(name)
        if (l >= 0) GLES20.glUniform2f(l, x, y)
    }

    /** 尺寸变化时重建上下文: 销毁旧 surface/context 并作废所有 GL 对象缓存 (不 eglTerminate, 免得影响进程内其他 EGL 使用者) */
    private fun releaseGlContextOnly() {
        val d = display ?: return
        EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        surface?.let { EGL14.eglDestroySurface(d, it) }
        context?.let { EGL14.eglDestroyContext(d, it) }
        surface = null
        context = null
        program = 0
        texture = 0
        maxTextureSize = 0
        uniformLocations.clear()
        paramLocations.clear()
    }

    /** 全量释放: 只销毁本运行时的 surface/context, 不 eglTerminate (默认 display 是进程级共享资源) */
    private fun releaseGl() {
        val d = display
        if (d != null && d != EGL14.EGL_NO_DISPLAY) {
            // GL 对象必须在解绑上下文之前删: 解绑后调 GLES 会被 EGL 记 "no current context" 且删除无效
            if (program != 0) GLES20.glDeleteProgram(program)
            if (texture != 0) GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
            EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            surface?.let { EGL14.eglDestroySurface(d, it) }
            context?.let { EGL14.eglDestroyContext(d, it) }
        }
        program = 0
        texture = 0
        surface = null
        context = null
        display = null
        resultBitmap?.recycle()
        resultBitmap = null
        readBuffer = null
        uploadBuffer = null
        uniformLocations.clear()
        paramLocations.clear()
    }

    companion object {
        private const val VERTEX_SRC = """
            attribute vec2 aPos;
            varying vec2 vTexCoord;
            void main() {
                vTexCoord = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """
    }
}