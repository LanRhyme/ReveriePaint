/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.reverie.paint.core.*
import com.reverie.paint.model.*
import com.reverie.paint.ui.theme.parseColor
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

// 拆分自 CanvasTouchView.kt: 同域实现集中于此 (AGENTS.md §6 单文件行数上限)

internal fun CanvasTouchView.getOrCreateStylusDriver(): com.reverie.paint.core.stylus.StylusDriver? {
    val cached = cachedDriver
    if (cached != null) return cached
    val v = vm ?: return null
    val driver = v.getOrCreateStylusDriver(context)
    cachedDriver = driver
    return driver
}

internal fun CanvasTouchView.setLocalCursorPos(x: Float, y: Float) {
    localCursorX = x
    localCursorY = y
}

internal fun CanvasTouchView.clearLocalCursorPos() {
    localCursorX = Float.NaN
    localCursorY = Float.NaN
}

internal fun CanvasTouchView.clearTouchCursor(
    clearHover: Boolean = true,
    triggerInvalidate: Boolean = false,
) {
    removeCallbacks(stylusPostUpHoverGuardRunnable)
    val hadCursor = hasLocalCursorPos || localIsTouching || (clearHover && localIsHovering)
    localIsTouching = false
    if (clearHover) {
        hoverPrediction.reset()
        localIsHovering = false
    }
    clearLocalCursorPos()
    smoothedCursorPressure = -1f
    if (!realInk.held) {
        realInk.cursorR = 0f
        realInk.symCursorCount = 0
    }
    if (triggerInvalidate && hadCursor) {
        invalidate()
    }
}

internal fun CanvasTouchView.updateCursorAngleFromDocMove(docX: Float, docY: Float, isDown: Boolean) {
    if (isDown) {
        lastCursorMoveDocX = docX
        lastCursorMoveDocY = docY
    } else if (!lastCursorMoveDocX.isNaN() && !lastCursorMoveDocY.isNaN()) {
        val dX = docX - lastCursorMoveDocX
        val dY = docY - lastCursorMoveDocY
        if (hypot(dX, dY) > 1.5f) {
            localCursorAngle = Math.toDegrees(kotlin.math.atan2(dY.toDouble(), dX.toDouble())).toFloat()
            lastCursorMoveDocX = docX
            lastCursorMoveDocY = docY
        }
    } else {
        lastCursorMoveDocX = docX
        lastCursorMoveDocY = docY
    }
}

internal fun CanvasTouchView.safeBeginSymmetryUndoMacro() {
    if (!isSymmetryUndoMacroOpen) {
        vm?.runCore(render = false) {
            ReverieCoreBridge.beginUndoMacro("Symmetry Stroke")
        }
        isSymmetryUndoMacroOpen = true
    }
}

internal fun CanvasTouchView.safeEndSymmetryUndoMacro() {
    if (isSymmetryUndoMacroOpen) {
        vm?.runCore(render = false) {
            ReverieCoreBridge.endUndoMacro()
        }
        isSymmetryUndoMacroOpen = false
    }
}

/**
 * Android 13+ 多触点手掌防误触判定:
 * 系统除发整组 `ACTION_CANCEL` 外, 对多指中被拒绝的手掌指针会发 `ACTION_POINTER_UP + FLAG_CANCELED`。
 */
internal fun isPointerCanceledEvent(event: MotionEvent): Boolean =
    GenericStylusProtocol.isPointerCanceled(event.actionMasked, event.flags, android.os.Build.VERSION.SDK_INT)

/**
 * 统一尝试 OEM 硬件前向预测链: Huawei -> Xiaomi, 全部为厂商 SDK 反射包装, 失败仅回落。
 *
 * 刻意不接入 Android 官方的 android.view.MotionPredictor / Jetpack MotionEventPredictor:
 * 其 native 实现 (libinput MotionPredictor) 在未内置预测模型的机型上以 LOG_ALWAYS_FATAL
 * 直接 abort() 整个进程 (本仓库已两次踩坑: v1.4.0 `dcb5af0a`、v1.11.4), try/catch 无法拦截。
 * 详见 docs/incidents/INCIDENT-1.11.4-MOTIONPREDICTOR-ABORT.md。
 *
 * @return true 表示已写入有效预测屏幕点与压感; false 表示由调用方回落至通用卡尔曼预测。
 */
internal fun CanvasTouchView.tryOemOrSystemPrediction(event: MotionEvent, pointerIndex: Int): Boolean {
    if (pointerIndex !in 0 until event.pointerCount) return false
    val curX = event.getX(pointerIndex)
    val curY = event.getY(pointerIndex)

    fun acceptPredicted(px: Float, py: Float, pp: Float): Boolean {
        if (!px.isFinite() || !py.isFinite() || (px == 0f && py == 0f) || (px == curX && py == curY)) {
            return false
        }
        setPredictedScreenPoint(px, py)
        predictedPressure = if (pp.isFinite()) pp.coerceIn(0.01f, 1f) else 1f
        return true
    }

    val hp = huaweiPredictor
    if (hp != null && hp.isValid) {
        try {
            if (hp.predictPoint(event, pointerIndex, tempOemPoint) &&
                acceptPredicted(tempOemPoint[0], tempOemPoint[1], tempOemPoint[2])
            ) {
                return true
            }
        } catch (_: Throwable) {}
    }

    val xp = xiaomiPredictor
    if (xp != null && xp.isValid) {
        try {
            if (xp.predictPoint(event, pointerIndex, tempOemPoint) &&
                acceptPredicted(tempOemPoint[0], tempOemPoint[1], tempOemPoint[2])
            ) {
                return true
            }
        } catch (_: Throwable) {}
    }

    return false
}
