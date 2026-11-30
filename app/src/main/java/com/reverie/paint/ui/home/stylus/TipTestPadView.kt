/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.stylus

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/**
 * 笔尖落点校准弹窗里的"测试面板"(原生 View)。
 *
 * 为什么不用 Compose 画: 手写笔在 120~240Hz 下如果把每个事件都送进 Compose 的指针管线
 * (命中测试 + snapshot 写入 + 绘制失效), 主线程会被事件吃掉, 表现为"画到一半卡住"。
 * 这里刻意与主画布 [com.reverie.paint.ui.painting.canvas.CanvasTouchView] 同源:
 * 直接吃 MotionEvent → 墨迹光栅化进 Bitmap → 只 invalidate 自己, Compose 侧零参与。
 *
 * 视觉: 圆环 = 应用修正量之后的落点; 校准正确时圆环圆心正好压在笔尖上
 * (笔尖遮住圆心, 但圆环露在外圈可判读)。修正量非零时额外用小点标出"系统上报点",
 * 两点连线就是当前补偿掉的位移。
 */
internal class TipTestPadView(context: Context) : View(context) {

    private var inkBitmap: Bitmap? = null
    private var inkCanvas: Canvas? = null

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density

    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dp(2f)
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.7f)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(1.6f)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val connectorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.8f)
    }

    // 由 Compose 侧按主题注入 (莫兰迪语义色), 不在 View 内硬编码颜色
    var accentColor: Int = Color.WHITE
        set(value) {
            field = value
            invalidate()
        }
    var padColor: Int = Color.TRANSPARENT
        set(value) {
            field = value
            invalidate()
        }
    var gridColor: Int = Color.GRAY
        set(value) {
            field = value
            invalidate()
        }
    var hintColor: Int = Color.GRAY
        set(value) {
            field = value
            invalidate()
        }

    private var tipOffsetX = 0
    private var tipOffsetY = 0

    private var lastX = Float.NaN
    private var lastY = Float.NaN
    private var ringX = Float.NaN
    private var ringY = Float.NaN
    private var rawX = Float.NaN
    private var rawY = Float.NaN

    init {
        setWillNotDraw(false)
    }

    /** 笔尖落点校准值 (屏幕 px, 已按当前屏幕朝向换算) */
    fun setTipOffset(x: Int, y: Int) {
        if (x == tipOffsetX && y == tipOffsetY) return
        tipOffsetX = x
        tipOffsetY = y
        invalidate()
    }

    /** 笔画开始/结束回调: 宿主用它临时禁用滚动容器, 避免手势被父级抢走 */
    var onStrokeActiveChanged: ((Boolean) -> Unit)? = null

    private var strokeActive = false

    private fun setStrokeActive(active: Boolean) {
        if (strokeActive == active) return
        strokeActive = active
        onStrokeActiveChanged?.invoke(active)
    }

    /** 清空面板: 抹掉墨迹与光标标记 */
    fun resetTestPad() {
        inkBitmap?.eraseColor(Color.TRANSPARENT)
        lastX = Float.NaN
        lastY = Float.NaN
        ringX = Float.NaN
        ringY = Float.NaN
        rawX = Float.NaN
        rawY = Float.NaN
        invalidate()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width <= 0 || height <= 0) return
        val current = inkBitmap
        if (current != null && current.width == width && current.height == height) return
        current?.recycle()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        inkBitmap = bitmap
        inkCanvas = Canvas(bitmap)
        lastX = Float.NaN
        lastY = Float.NaN
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // 兜底: 笔画中途被系统收走 (切后台/关闭弹窗) 时也要放开手势锁, 否则宿主滚动会一直禁用
        setStrokeActive(false)
        inkBitmap?.recycle()
        inkBitmap = null
        inkCanvas = null
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) setStrokeActive(false)
    }

    /**
     * 找手写笔所在的指针索引 (找不到返回 -1)。
     * 不能硬编码 index 0: 手掌先落屏时笔会是 index 1, 直接取 0 会让笔迹跳到手掌位置。
     * 磁化影响的是 EMR 层, 手指走电容层没有这个固定偏差, 所以同时用它做补偿门控。
     */
    private fun stylusIndex(event: MotionEvent): Int {
        for (i in 0 until event.pointerCount) {
            val toolType = event.getToolType(i)
            if (toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER) {
                return i
            }
        }
        return -1
    }

    private fun endStrokeAndRelease() {
        lastX = Float.NaN
        lastY = Float.NaN
        parent?.requestDisallowInterceptTouchEvent(false)
        setStrokeActive(false)
    }

    private fun strokeTo(x: Float, y: Float) {
        val canvas = inkCanvas ?: return
        if (!lastX.isFinite() || !lastY.isFinite()) {
            lastX = x
            lastY = y
            return
        }
        canvas.drawLine(lastX, lastY, x, y, inkPaint)
        lastX = x
        lastY = y
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.pointerCount <= 0) return false
        val stylusIdx = stylusIndex(event)
        val idx = if (stylusIdx >= 0) stylusIdx else 0
        val dx = if (stylusIdx >= 0) tipOffsetX.toFloat() else 0f
        val dy = if (stylusIdx >= 0) tipOffsetY.toFloat() else 0f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 弹窗内容在滚动容器里: 不锁定手势的话, 笔一竖划就被父级判定为滚动并收到
                // ACTION_CANCEL —— 表现是"线画到一半断开"。这里同时锁父级并通知宿主停滚动。
                parent?.requestDisallowInterceptTouchEvent(true)
                setStrokeActive(true)
                lastX = Float.NaN
                strokeTo(event.getX(idx) + dx, event.getY(idx) + dy)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                for (h in 0 until event.historySize) {
                    strokeTo(event.getHistoricalX(idx, h) + dx, event.getHistoricalY(idx, h) + dy)
                }
                strokeTo(event.getX(idx) + dx, event.getY(idx) + dy)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // 只有抬起的正是手写笔才结束笔画; 手掌/其他手指抬起不应中断运笔
                if (stylusIdx < 0 || event.actionIndex == stylusIdx) {
                    strokeTo(event.getX(idx) + dx, event.getY(idx) + dy)
                    endStrokeAndRelease()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                strokeTo(event.getX(idx) + dx, event.getY(idx) + dy)
                endStrokeAndRelease()
            }
        }
        rawX = event.getX(idx)
        rawY = event.getY(idx)
        ringX = rawX + dx
        ringY = rawY + dy
        // 单次 invalidate: Android 会按帧合并, 不会每个事件都重绘
        invalidate()
        return true
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                val stylusIdx = stylusIndex(event)
                val idx = if (stylusIdx >= 0) stylusIdx else 0
                val dx = if (stylusIdx >= 0) tipOffsetX.toFloat() else 0f
                val dy = if (stylusIdx >= 0) tipOffsetY.toFloat() else 0f
                rawX = event.getX(idx)
                rawY = event.getY(idx)
                ringX = rawX + dx
                ringY = rawY + dy
                invalidate()
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> return true
        }
        return super.onHoverEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val width = width.toFloat()
        val height = height.toFloat()
        if (width <= 0f || height <= 0f) return

        if (Color.alpha(padColor) != 0) {
            canvas.drawColor(padColor)
        }

        // 3x3 网格: 给笔尖一个可对齐的视觉基准
        gridPaint.color = gridColor
        for (i in 1..2) {
            val x = width / 3f * i
            val y = height / 3f * i
            canvas.drawLine(x, 0f, x, height, gridPaint)
            canvas.drawLine(0f, y, width, y, gridPaint)
        }

        inkBitmap?.let { bitmap ->
            if (!bitmap.isRecycled) {
                canvas.drawBitmap(bitmap, 0f, 0f, null)
            }
        }

        if (!ringX.isFinite() || !ringY.isFinite()) return

        if (tipOffsetX != 0 || tipOffsetY != 0) {
            connectorPaint.color = hintColor
            canvas.drawLine(rawX, rawY, ringX, ringY, connectorPaint)
            dotPaint.color = hintColor
            canvas.drawCircle(rawX, rawY, dp(2f), dotPaint)
        }
        ringPaint.color = accentColor
        canvas.drawCircle(ringX, ringY, dp(11f), ringPaint)
        dotPaint.color = accentColor
        canvas.drawCircle(ringX, ringY, dp(1f), dotPaint)
    }
}
