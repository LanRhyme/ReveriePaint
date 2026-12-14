/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPointerTracker.kt - 画笔/指针位置与悬停状态零分配追踪器
 *
 * 与 PluginStrokeEvents 同构:
 * - record() 在主线程触摸/悬停热路径执行, 只写基本类型数组与标量, 绝不创建对象或字符串
 * - hover/move 写入环形队列自带 32ms 节流, 但最新快照 (latest*) 始终实时更新, 供 pointer.current 与
 *   cursor 锚点定位实时读取
 * - 换文档时随 resetPluginRuntimeState 清空
 */
package com.reverie.paint.core.plugin

import android.os.SystemClock
import android.view.MotionEvent
import org.json.JSONArray
import org.json.JSONObject

internal object PluginPointerTracker {

    const val PHASE_NONE = 0
    const val PHASE_HOVER = 1
    const val PHASE_DOWN = 2
    const val PHASE_MOVE = 3
    const val PHASE_UP = 4
    const val PHASE_EXIT = 5

    private const val CAP = 256
    private const val THROTTLE_MS = 32L

    private val seqs = LongArray(CAP)
    private val phases = IntArray(CAP)
    private val canvasXs = FloatArray(CAP)
    private val canvasYs = FloatArray(CAP)
    private val screenXs = FloatArray(CAP)
    private val screenYs = FloatArray(CAP)
    private val pressures = FloatArray(CAP)
    private val tilts = FloatArray(CAP)
    private val orientations = FloatArray(CAP)
    private val toolTypes = IntArray(CAP)
    private val buttonStates = IntArray(CAP)
    private val timeMs = LongArray(CAP)

    private val lock = Any()
    private var writeIdx = 0
    private var seq = 0L
    private var lastSampleMs = 0L

    private var curHasPosition = false
    private var curPhase = PHASE_NONE
    private var curCanvasX = 0f
    private var curCanvasY = 0f
    private var curScreenX = 0f
    private var curScreenY = 0f
    private var curPressure = 0f
    private var curTilt = 0f
    private var curOrientation = 0f
    private var curToolType = MotionEvent.TOOL_TYPE_UNKNOWN
    private var curButtonState = 0
    private var curTimeMs = 0L

    /**
     * 热路径写入 (主线程): 零分配记录指针位置与笔态。
     */
    fun record(
        phase: Int,
        screenX: Float,
        screenY: Float,
        canvasX: Float,
        canvasY: Float,
        pressure: Float,
        tilt: Float,
        orientation: Float,
        toolType: Int,
        buttonState: Int,
    ) {
        val now = SystemClock.uptimeMillis()
        synchronized(lock) {
            if (phase == PHASE_EXIT) {
                curPhase = PHASE_EXIT
                curPressure = 0f
                curButtonState = 0
                curTimeMs = now
                writeLocked(
                    PHASE_EXIT,
                    curCanvasX,
                    curCanvasY,
                    curScreenX,
                    curScreenY,
                    0f,
                    curTilt,
                    curOrientation,
                    curToolType,
                    0,
                    now,
                )
                return
            }
            curHasPosition = true
            curPhase = phase
            curCanvasX = canvasX
            curCanvasY = canvasY
            curScreenX = screenX
            curScreenY = screenY
            curPressure = pressure
            curTilt = tilt
            curOrientation = orientation
            curToolType = toolType
            curButtonState = buttonState
            curTimeMs = now

            if (phase == PHASE_HOVER || phase == PHASE_MOVE) {
                if (now - lastSampleMs < THROTTLE_MS) return
                lastSampleMs = now
            } else if (phase == PHASE_DOWN) {
                lastSampleMs = 0L
            }
            writeLocked(
                phase,
                canvasX,
                canvasY,
                screenX,
                screenY,
                pressure,
                tilt,
                orientation,
                toolType,
                buttonState,
                now,
            )
        }
    }

    private fun writeLocked(
        phase: Int,
        canvasX: Float,
        canvasY: Float,
        screenX: Float,
        screenY: Float,
        pressure: Float,
        tilt: Float,
        orientation: Float,
        toolType: Int,
        buttonState: Int,
        nowMs: Long,
    ) {
        seq++
        val i = writeIdx
        seqs[i] = seq
        phases[i] = phase
        canvasXs[i] = canvasX
        canvasYs[i] = canvasY
        screenXs[i] = screenX
        screenYs[i] = screenY
        pressures[i] = pressure
        tilts[i] = tilt
        orientations[i] = orientation
        toolTypes[i] = toolType
        buttonStates[i] = buttonState
        timeMs[i] = nowMs
        writeIdx = if (i + 1 == CAP) 0 else i + 1
    }

    /** 返回最近一次有效指针在画布视口内的屏幕坐标 (px) */
    fun latestScreenPos(): Pair<Float, Float>? = synchronized(lock) {
        if (!curHasPosition) null else (curScreenX to curScreenY)
    }

    fun latestSeq(): Long = synchronized(lock) { seq }

    fun clear() {
        synchronized(lock) {
            writeIdx = 0
            seq = 0L
            lastSampleMs = 0L
            curHasPosition = false
            curPhase = PHASE_NONE
            curCanvasX = 0f
            curCanvasY = 0f
            curScreenX = 0f
            curScreenY = 0f
            curPressure = 0f
            curTilt = 0f
            curOrientation = 0f
            curToolType = MotionEvent.TOOL_TYPE_UNKNOWN
            curButtonState = 0
            curTimeMs = 0L
            seqs.fill(0L)
        }
    }

    fun snapshot(density: Float, hostWidthPx: Float, hostHeightPx: Float): JSONObject {
        val safeDensity = density.coerceAtLeast(0.5f)
        val hasPos: Boolean
        val phase: Int
        val cx: Float
        val cy: Float
        val sx: Float
        val sy: Float
        val pr: Float
        val tilt: Float
        val orient: Float
        val tool: Int
        val btn: Int
        val tMs: Long
        val s: Long
        synchronized(lock) {
            hasPos = curHasPosition
            phase = curPhase
            cx = curCanvasX
            cy = curCanvasY
            sx = curScreenX
            sy = curScreenY
            pr = curPressure
            tilt = curTilt
            orient = curOrientation
            tool = curToolType
            btn = curButtonState
            tMs = curTimeMs
            s = seq
        }
        return buildEntryJson(
            seq = s,
            hasPosition = hasPos,
            phase = phase,
            canvasX = cx,
            canvasY = cy,
            screenX = sx,
            screenY = sy,
            pressure = pr,
            tilt = tilt,
            orientation = orient,
            toolType = tool,
            buttonState = btn,
            timeMs = tMs,
            density = safeDensity,
            hostWidthPx = hostWidthPx,
            hostHeightPx = hostHeightPx,
        )
    }

    fun poll(
        sinceSeq: Long,
        max: Int,
        density: Float,
        hostWidthPx: Float,
        hostHeightPx: Float,
    ): JSONArray {
        val safeDensity = density.coerceAtLeast(0.5f)
        val limit = max.coerceIn(1, CAP)
        val since = sinceSeq.coerceAtLeast(0L)
        val pSeq = LongArray(limit)
        val pPhase = IntArray(limit)
        val pCx = FloatArray(limit)
        val pCy = FloatArray(limit)
        val pSx = FloatArray(limit)
        val pSy = FloatArray(limit)
        val pPr = FloatArray(limit)
        val pTilt = FloatArray(limit)
        val pOrient = FloatArray(limit)
        val pTool = IntArray(limit)
        val pBtn = IntArray(limit)
        val pTime = LongArray(limit)
        var n = 0
        synchronized(lock) {
            var i = writeIdx
            var scanned = 0
            while (scanned < CAP && n < limit) {
                val s = seqs[i]
                if (s > since) {
                    pSeq[n] = s
                    pPhase[n] = phases[i]
                    pCx[n] = canvasXs[i]
                    pCy[n] = canvasYs[i]
                    pSx[n] = screenXs[i]
                    pSy[n] = screenYs[i]
                    pPr[n] = pressures[i]
                    pTilt[n] = tilts[i]
                    pOrient[n] = orientations[i]
                    pTool[n] = toolTypes[i]
                    pBtn[n] = buttonStates[i]
                    pTime[n] = timeMs[i]
                    n++
                }
                i = if (i + 1 == CAP) 0 else i + 1
                scanned++
            }
        }
        val arr = JSONArray()
        for (k in 0 until n) {
            arr.put(
                buildEntryJson(
                    seq = pSeq[k],
                    hasPosition = true,
                    phase = pPhase[k],
                    canvasX = pCx[k],
                    canvasY = pCy[k],
                    screenX = pSx[k],
                    screenY = pSy[k],
                    pressure = pPr[k],
                    tilt = pTilt[k],
                    orientation = pOrient[k],
                    toolType = pTool[k],
                    buttonState = pBtn[k],
                    timeMs = pTime[k],
                    density = safeDensity,
                    hostWidthPx = hostWidthPx,
                    hostHeightPx = hostHeightPx,
                ),
            )
        }
        return arr
    }

    private fun buildEntryJson(
        seq: Long,
        hasPosition: Boolean,
        phase: Int,
        canvasX: Float,
        canvasY: Float,
        screenX: Float,
        screenY: Float,
        pressure: Float,
        tilt: Float,
        orientation: Float,
        toolType: Int,
        buttonState: Int,
        timeMs: Long,
        density: Float,
        hostWidthPx: Float,
        hostHeightPx: Float,
    ): JSONObject {
        val screenXDp = if (hasPosition) (screenX / density).toDouble() else 0.0
        val screenYDp = if (hasPosition) (screenY / density).toDouble() else 0.0
        val normX = if (hasPosition && hostWidthPx > 0f) (screenX / hostWidthPx).toDouble() else 0.0
        val normY = if (hasPosition && hostHeightPx > 0f) (screenY / hostHeightPx).toDouble() else 0.0
        return JSONObject()
            .put("seq", seq)
            .put("active", hasPosition && phase != PHASE_NONE && phase != PHASE_EXIT)
            .put("phase", phaseName(phase))
            .put("hovering", phase == PHASE_HOVER)
            .put("canvasX", canvasX.toDouble())
            .put("canvasY", canvasY.toDouble())
            .put("screenX", screenXDp)
            .put("screenY", screenYDp)
            .put("viewportX", normX)
            .put("viewportY", normY)
            .put("pressure", pressure.toDouble())
            .put("tilt", tilt.toDouble())
            .put("orientation", orientation.toDouble())
            .put("toolType", toolTypeName(toolType))
            .put("buttonState", buttonState)
            .put("primaryButton", (buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0)
            .put("secondaryButton", (buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0)
            .put("timestamp", timeMs)
    }

    private fun phaseName(phase: Int): String = when (phase) {
        PHASE_HOVER -> "hover"
        PHASE_DOWN -> "down"
        PHASE_MOVE -> "move"
        PHASE_UP -> "up"
        PHASE_EXIT -> "exit"
        else -> "none"
    }

    private fun toolTypeName(toolType: Int): String = when (toolType) {
        MotionEvent.TOOL_TYPE_STYLUS -> "stylus"
        MotionEvent.TOOL_TYPE_ERASER -> "eraser"
        MotionEvent.TOOL_TYPE_FINGER -> "finger"
        MotionEvent.TOOL_TYPE_MOUSE -> "mouse"
        else -> "unknown"
    }
}
