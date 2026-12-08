/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.book3d

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLUtils
import com.reverie.paint.model.Book3dLayout
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 书页渲染器: 所有 GL 对象都只在渲染线程上创建/读写, UI 线程只通过 volatile 字段与命令队列驱动。
 *
 * 一帧两趟: 先把所有纸张与书脊画进光源正交深度图, 再带着阴影画到屏幕。
 * 纸张是不透明的 (作品已经预先排进纸面位图), 所以不需要混合, 靠深度测试即可。
 */
internal class Book3dRenderer {

    private class Program(val id: Int) {
        val pose = GLES20.glGetUniformLocation(id, "uPose")
        val paper = GLES20.glGetUniformLocation(id, "uPaper")
        val stack = GLES20.glGetUniformLocation(id, "uStack")
        val shape = GLES20.glGetUniformLocation(id, "uShape")
        val front = GLES20.glGetUniformLocation(id, "uFront")
        val back = GLES20.glGetUniformLocation(id, "uBack")
        val shadow = GLES20.glGetUniformLocation(id, "uShadow")
        val backdrop = GLES20.glGetUniformLocation(id, "uBackdrop")
        val shadowRect = GLES20.glGetUniformLocation(id, "uShadowRect")
        val shadowParams = GLES20.glGetUniformLocation(id, "uShadowParams")
        val grain = GLES20.glGetUniformLocation(id, "uGrain")
    }

    private class Sheet {
        val uniforms = FloatArray(16)
        var front = 0
        var back = 0
        var spine = false
    }

    private class PendingPage(val page: Int, val bitmap: Bitmap)

    private var sheetProgram: Program? = null
    private var spineProgram: Program? = null
    private var sheetShadowProgram: Program? = null
    private var spineShadowProgram: Program? = null
    private var backdropProgram: Program? = null

    private var gridVao = 0
    private var gridVertexCount = 0
    private var spineVao = 0
    private var spineVertexCount = 0
    private var backdropVao = 0

    private var shadowFbo = 0
    private var shadowTexture = 0
    private var whiteTexture = 0

    private val pageTextures = HashMap<Int, Int>()
    private val pendingUploads = ConcurrentLinkedQueue<PendingPage>()
    private val pendingDeletes = ConcurrentLinkedQueue<Int>()
    private val pendingClear = AtomicBoolean(false)

    /** 纸张池: 每帧复用同一批对象, 翻页/转视角时零分配 */
    private val sheetPool = ArrayList<Sheet>(48)
    private var sheetCount = 0

    @Volatile var layout: Book3dLayout? = null

    /** 没有纸的页格: 这些格子两侧都不画 (合上的书左右两侧就是这样空着) */
    @Volatile var noneSlots: Set<Int> = emptySet()
    @Volatile var opening: Int = 0
    @Volatile var turn: Float = 0f
    @Volatile var yaw: Float = 0f
    @Volatile var pitch: Float = DEFAULT_PITCH
    @Volatile var zoom: Float = 1f
    @Volatile var paperAspect: Float = 1.414f
    @Volatile var gutterCurvature: Float = 0.22f
    @Volatile var clearColor: FloatArray = floatArrayOf(0.09f, 0.10f, 0.11f)

    /** 背景边缘相对中心的压暗系数, 越小越接近聚光灯效果 */
    @Volatile var backdropEdge: Float = 0.62f

    /** 书下方落影的强度 */
    @Volatile var shadowStrength: Float = 0.42f

    /** 纸纹强度: 0 = 光滑铜版纸, 1 = 明显的纸纤维 */
    @Volatile var grain: Float = 0.6f

    fun postUpload(page: Int, bitmap: Bitmap) {
        pendingUploads.add(PendingPage(page, bitmap))
    }

    fun postDelete(page: Int) {
        pendingDeletes.add(page)
    }

    fun postClear() {
        pendingClear.set(true)
    }

    fun prepare(): Boolean {
        sheetProgram = buildProgram(Book3dShaders.SHEET_VS, Book3dShaders.SHEET_FS) ?: return false
        spineProgram = buildProgram(Book3dShaders.SPINE_VS, Book3dShaders.SHEET_FS) ?: return false
        sheetShadowProgram = buildProgram(Book3dShaders.SHEET_SHADOW_VS, Book3dShaders.SHADOW_FS) ?: return false
        spineShadowProgram = buildProgram(Book3dShaders.SPINE_SHADOW_VS, Book3dShaders.SHADOW_FS) ?: return false
        backdropProgram = buildProgram(Book3dShaders.BACKDROP_VS, Book3dShaders.BACKDROP_FS) ?: return false
        if (!buildGridMesh()) return false
        if (!buildSpineMesh()) return false
        if (!buildShadowTarget()) return false
        val vao = IntArray(1)
        GLES30.glGenVertexArrays(1, vao, 0)
        backdropVao = vao[0]
        if (backdropVao == 0) return false
        whiteTexture = buildWhiteTexture()
        return whiteTexture != 0
    }

    fun release() {
        val programs = listOfNotNull(sheetProgram, spineProgram, sheetShadowProgram, spineShadowProgram, backdropProgram)
        programs.forEach { GLES20.glDeleteProgram(it.id) }
        sheetProgram = null
        spineProgram = null
        sheetShadowProgram = null
        spineShadowProgram = null
        backdropProgram = null
        intArrayOf(gridVao, spineVao, backdropVao).filter { it != 0 }.forEach { GLES30.glDeleteVertexArrays(1, intArrayOf(it), 0) }
        intArrayOf(shadowFbo).filter { it != 0 }.forEach { GLES20.glDeleteFramebuffers(1, intArrayOf(it), 0) }
        val textures = pageTextures.values.toList() + listOf(shadowTexture, whiteTexture).filter { it != 0 }
        if (textures.isNotEmpty()) GLES20.glDeleteTextures(textures.size, textures.toIntArray(), 0)
        pageTextures.clear()
        pendingUploads.clear()
        pendingDeletes.clear()
        gridVao = 0
        spineVao = 0
        backdropVao = 0
        shadowFbo = 0
        shadowTexture = 0
        whiteTexture = 0
    }

    fun draw(width: Int, height: Int) {
        drainPending()
        val layout = this.layout ?: return
        if (layout.openings.isEmpty() || width <= 0 || height <= 0) return
        aspect = width.toFloat() / height.toFloat()
        fit = min(0.82f * aspect, 1.65f / paperAspect) * zoom
        bookHalfWidth = fit / aspect
        bookHalfHeight = 0.5f * paperAspect * fit
        buildSheets(layout)
        renderShadow()
        renderColor(width, height)
    }

    // ---------------- 纸张编排 ----------------

    private fun nextSheet(): Sheet {
        val sheet = if (sheetCount < sheetPool.size) sheetPool[sheetCount] else Sheet().also { sheetPool.add(it) }
        sheetCount++
        return sheet
    }

    private fun addSheet(
        frontPage: Int,
        backPage: Int,
        side: Float,
        progress: Float = 0f,
        height: Float = 0f,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        tint: Float = 1f,
        curl: Float = 1f,
    ) {
        val sheet = nextSheet()
        val u = sheet.uniforms
        u[0] = yaw
        u[1] = pitch
        u[2] = fit
        u[3] = aspect
        u[4] = side
        u[5] = progress
        u[6] = paperAspect
        u[7] = height
        u[8] = offsetX
        u[9] = offsetY
        u[10] = tint
        u[11] = 0f
        u[12] = gutterCurvature
        u[13] = curl
        u[14] = 0f
        u[15] = 0f
        sheet.front = textureOf(frontPage)
        sheet.back = textureOf(backPage)
        sheet.spine = false
    }

    private fun addSpine(blockSize: Float) {
        val sheet = nextSheet()
        val u = sheet.uniforms
        u[0] = yaw
        u[1] = pitch
        u[2] = fit
        u[3] = aspect
        u[4] = 0f
        u[5] = 0f
        u[6] = paperAspect
        u[7] = 0f
        u[8] = 0f
        u[9] = blockSize * 0.003f
        u[10] = 0.46f
        u[11] = 0f
        u[12] = gutterCurvature
        u[13] = 0f
        u[14] = SPINE_HALF_WIDTH
        u[15] = SPINE_BASE_DEPTH + blockSize * SPINE_DEPTH_PER_LEAF
        sheet.front = whiteTexture
        sheet.back = whiteTexture
        sheet.spine = true
    }

    private var aspect = 1f
    private var fit = 1f
    private var bookHalfWidth = 1f
    private var bookHalfHeight = 1f

    private fun buildSheets(layout: Book3dLayout) {
        sheetCount = 0
        val lastOpening = layout.openings.size - 1
        val current = opening.coerceIn(0, lastOpening)
        val passed = current + turn

        fun resting(index: Int, left: Boolean) {
            if (index !in layout.openings.indices) return
            val front = layout.face(index, left)
            val back = layout.reverseFace(index, left)
            // 两面都没有纸的格子 (合上时的左右两侧) 不是一张纸, 不画
            if (isNone(front) && isNone(back)) return
            val distance = abs(index - passed)
            val depth = min(distance, 8f)
            val side = if (left) -1f else 1f
            addSheet(
                frontPage = front,
                backPage = back,
                side = side,
                height = -0.004f * depth,
                offsetX = side * 0.004f * distance,
                offsetY = -0.003f * distance,
                tint = 1f - 0.035f * depth,
            )
        }

        // 压在当前对开下面的纸叠: 翻页时两侧的可见页会换人, 所以按翻页方向让出一格
        val rightStart = current + if (turn > 0f) 2 else 1
        val leftEnd = current - if (turn < 0f) 2 else 1
        if (rightStart <= lastOpening) {
            for (index in min(lastOpening, rightStart + STACK_DEPTH) downTo rightStart) resting(index, left = false)
        }
        if (leftEnd >= 0) {
            for (index in max(0, leftEnd - STACK_DEPTH)..leftEnd) resting(index, left = true)
        }

        val lift = sin(abs(turn) * Math.PI.toFloat()) * 0.012f
        when {
            turn > 0f && current + 1 <= lastOpening -> {
                resting(current, left = true)
                resting(current + 1, left = false)
                addSheet(
                    frontPage = layout.face(current, false),
                    backPage = layout.face(current + 1, true),
                    side = 1f,
                    progress = turn,
                    height = lift,
                )
            }

            turn < 0f && current > 0 -> {
                resting(current - 1, left = true)
                resting(current, left = false)
                addSheet(
                    frontPage = layout.face(current - 1, false),
                    backPage = layout.face(current, true),
                    side = 1f,
                    // 回翻: turn 0 时这张纸还躺在左边露出背面, turn -1 时翻回右边露出正面
                    progress = 1f + turn,
                    height = lift,
                    curl = -1f,
                )
            }

            else -> {
                resting(current, left = true)
                resting(current, left = false)
            }
        }

        // 书脊体积收口: 顶面跟随同一条订口曲线, 两侧与底面把纸叠的根部封住
        addSpine(min(8f, max(passed, lastOpening - passed)))
    }

    private fun textureOf(page: Int): Int =
        if (isNone(page)) whiteTexture else pageTextures[page] ?: whiteTexture

    private fun isNone(page: Int): Boolean =
        page == Book3dLayout.BLANK || page in noneSlots

    // ---------------- 两趟绘制 ----------------

    private fun renderShadow() {
        val sheetShadow = sheetShadowProgram ?: return
        val spineShadow = spineShadowProgram ?: return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowFbo)
        GLES20.glViewport(0, 0, SHADOW_MAP_SIZE, SHADOW_MAP_SIZE)
        GLES20.glDepthMask(true)
        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glDisable(GLES20.GL_BLEND)
        for (i in 0 until sheetCount) {
            val sheet = sheetPool[i]
            drawSheet(sheet, if (sheet.spine) spineShadow else sheetShadow, bindTextures = false)
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    private fun renderColor(width: Int, height: Int) {
        val sheet = sheetProgram ?: return
        val spine = spineProgram ?: return
        GLES20.glViewport(0, 0, width, height)
        val clear = clearColor
        GLES20.glClearColor(clear[0], clear[1], clear[2], 1f)
        GLES20.glDepthMask(true)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glDisable(GLES20.GL_BLEND)
        renderBackdrop()
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, shadowTexture)
        for (i in 0 until sheetCount) {
            val current = sheetPool[i]
            drawSheet(current, if (current.spine) spine else sheet, bindTextures = true)
        }
    }

    private fun renderBackdrop() {
        val program = backdropProgram ?: return
        val clear = clearColor
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(program.id)
        GLES20.glUniform4f(program.backdrop, clear[0], clear[1], clear[2], backdropEdge)
        GLES20.glUniform4f(
            program.shadowRect,
            SHADOW_OFFSET_X, SHADOW_OFFSET_Y,
            bookHalfWidth * SHADOW_SCALE_X, bookHalfHeight * SHADOW_SCALE_Y,
        )
        GLES20.glUniform4f(program.shadowParams, shadowStrength, 0f, 0f, 0f)
        GLES30.glBindVertexArray(backdropVao)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)
        GLES20.glDepthMask(true)
    }

    private fun drawSheet(sheet: Sheet, program: Program, bindTextures: Boolean) {
        GLES20.glUseProgram(program.id)
        GLES20.glUniform4fv(program.pose, 1, sheet.uniforms, 0)
        GLES20.glUniform4fv(program.paper, 1, sheet.uniforms, 4)
        GLES20.glUniform4fv(program.stack, 1, sheet.uniforms, 8)
        GLES20.glUniform4fv(program.shape, 1, sheet.uniforms, 12)
        if (bindTextures) {
            GLES20.glUniform1f(program.grain, grain)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sheet.front)
            GLES20.glUniform1i(program.front, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sheet.back)
            GLES20.glUniform1i(program.back, 1)
            GLES20.glUniform1i(program.shadow, 2)
        }
        GLES30.glBindVertexArray(if (sheet.spine) spineVao else gridVao)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, if (sheet.spine) spineVertexCount else gridVertexCount)
    }

    // ---------------- 纹理与缓冲 ----------------

    private fun drainPending() {
        if (pendingClear.compareAndSet(true, false)) {
            pageTextures.values.forEach { GLES20.glDeleteTextures(1, intArrayOf(it), 0) }
            pageTextures.clear()
        }
        while (true) {
            val page = pendingDeletes.poll() ?: break
            pageTextures.remove(page)?.let { GLES20.glDeleteTextures(1, intArrayOf(it), 0) }
        }
        while (true) {
            val pending = pendingUploads.poll() ?: break
            uploadPage(pending.page, pending.bitmap)
        }
    }

    private fun uploadPage(page: Int, bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        val texture = genTexture()
        if (texture == 0) return
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        pageTextures.put(page, texture)?.let { GLES20.glDeleteTextures(1, intArrayOf(it), 0) }
    }

    private fun buildWhiteTexture(): Int {
        val texture = genTexture()
        if (texture == 0) return 0
        val pixel = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        pixel.put(byteArrayOf(255.toByte(), 255.toByte(), 255.toByte(), 255.toByte())).position(0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixel,
        )
        return texture
    }

    private fun buildShadowTarget(): Boolean {
        val texture = genTexture()
        if (texture == 0) return false
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24, SHADOW_MAP_SIZE, SHADOW_MAP_SIZE, 0,
            GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null,
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        // 深度图改用硬件比较采样 (sampler2DShadow): 采样时自带双线性过滤, 阴影边缘不再是硬台阶
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_COMPARE_REF_TO_TEXTURE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_FUNC, GLES30.GL_LEQUAL)

        val fbo = IntArray(1)
        GLES20.glGenFramebuffers(1, fbo, 0)
        if (fbo[0] == 0) return false
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_TEXTURE_2D, texture, 0,
        )
        GLES30.glDrawBuffers(1, intArrayOf(GLES30.GL_NONE), 0)
        GLES30.glReadBuffer(GLES30.GL_NONE)
        val complete = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (!complete) {
            GLES20.glDeleteFramebuffers(1, fbo, 0)
            GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
            return false
        }
        shadowFbo = fbo[0]
        shadowTexture = texture
        return true
    }

    private fun genTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        return ids[0]
    }

    private fun buildGridMesh(): Boolean {
        val columns = GRID_COLUMNS
        val rows = GRID_ROWS
        val vertices = FloatArray(columns * rows * 6 * 2)
        var index = 0
        fun put(x: Float, y: Float) {
            vertices[index++] = x
            vertices[index++] = y
        }
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val x0 = column.toFloat() / columns
                val x1 = (column + 1).toFloat() / columns
                val y0 = row.toFloat() / rows
                val y1 = (row + 1).toFloat() / rows
                put(x0, y0); put(x1, y0); put(x0, y1)
                put(x1, y0); put(x1, y1); put(x0, y1)
            }
        }
        return uploadMesh(vertices, strideFloats = 2, withNormal = false).also {
            if (it) gridVertexCount = vertices.size / 2
        }
    }

    private fun buildSpineMesh(): Boolean {
        val vertices = ArrayList<Float>(4096)
        fun quad(
            ax: Float, ay: Float, az: Float,
            bx: Float, by: Float, bz: Float,
            cx: Float, cy: Float, cz: Float,
            dx: Float, dy: Float, dz: Float,
            nx: Float, ny: Float, nz: Float,
        ) {
            fun vertex(x: Float, y: Float, z: Float) {
                vertices.add(x); vertices.add(y); vertices.add(z)
                vertices.add(nx); vertices.add(ny); vertices.add(nz)
            }
            vertex(ax, ay, az); vertex(bx, by, bz); vertex(cx, cy, cz)
            vertex(bx, by, bz); vertex(dx, dy, dz); vertex(cx, cy, cz)
        }
        val segments = SPINE_SEGMENTS
        for (i in 0 until segments) {
            val x0 = i * 2f / segments - 1f
            val x1 = (i + 1) * 2f / segments - 1f
            for (z in listOf(0f, 1f)) {
                quad(x0, -0.5f, z, x1, -0.5f, z, x0, 0.5f, z, x1, 0.5f, z, 0f, 0f, if (z == 0f) 1f else -1f)
            }
            for (y in listOf(-0.5f, 0.5f)) {
                quad(x0, y, 0f, x1, y, 0f, x0, y, 1f, x1, y, 1f, 0f, if (y > 0f) 1f else -1f, 0f)
            }
        }
        for (x in listOf(-1f, 1f)) {
            quad(x, -0.5f, 0f, x, 0.5f, 0f, x, -0.5f, 1f, x, 0.5f, 1f, x, 0f, 0f)
        }
        val array = vertices.toFloatArray()
        return uploadMesh(array, strideFloats = 6, withNormal = true).also {
            if (it) spineVertexCount = array.size / 6
        }
    }

    private fun uploadMesh(vertices: FloatArray, strideFloats: Int, withNormal: Boolean): Boolean {
        val buffer: FloatBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(vertices)
                position(0)
            }
        val vao = IntArray(1)
        GLES30.glGenVertexArrays(1, vao, 0)
        if (vao[0] == 0) return false
        val vbo = IntArray(1)
        GLES20.glGenBuffers(1, vbo, 0)
        if (vbo[0] == 0) return false
        GLES30.glBindVertexArray(vao[0])
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vertices.size * 4, buffer, GLES20.GL_STATIC_DRAW)
        val strideBytes = strideFloats * 4
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 3.takeIf { withNormal } ?: 2, GLES20.GL_FLOAT, false, strideBytes, 0)
        if (withNormal) {
            GLES20.glEnableVertexAttribArray(1)
            GLES20.glVertexAttribPointer(1, 3, GLES20.GL_FLOAT, false, strideBytes, 3 * 4)
        }
        GLES30.glBindVertexArray(0)
        if (withNormal) spineVao = vao[0] else gridVao = vao[0]
        return true
    }

    private fun buildProgram(vertexSource: String, fragmentSource: String): Program? {
        val vertex = compile(GLES20.GL_VERTEX_SHADER, vertexSource) ?: return null
        val fragment = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        if (fragment == 0) {
            GLES20.glDeleteShader(vertex)
            return null
        }
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            GLES20.glDeleteProgram(program)
            return null
        }
        return Program(program)
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return 0
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    companion object {
        const val DEFAULT_PITCH = -0.24f
        private const val SHADOW_MAP_SIZE = 2048
        private const val GRID_COLUMNS = 96
        private const val GRID_ROWS = 12
        private const val SPINE_SEGMENTS = 32
        private const val SPINE_HALF_WIDTH = 0.018f
        private const val SPINE_BASE_DEPTH = 0.024f
        private const val SPINE_DEPTH_PER_LEAF = 0.009f
        private const val STACK_DEPTH = 7
        private const val SHADOW_OFFSET_X = 0.035f
        private const val SHADOW_OFFSET_Y = -0.075f
        private const val SHADOW_SCALE_X = 1.22f
        private const val SHADOW_SCALE_Y = 1.18f
    }
}
