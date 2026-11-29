/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

import android.content.Context
import android.os.Build
import android.util.Log
import android.view.MotionEvent
import android.view.MotionPredictor
import android.view.View
import androidx.input.motionprediction.MotionEventPredictor

/**
 * Android 14+ 官方 Jetpack [MotionEventPredictor] 封装:
 * 仅当系统原生 `MotionPredictor.isPredictionAvailable(deviceId, source)` 确认硬件/HAL
 * 支持时启用系统前向预测; 否则放行给项目自研的 144Hz [UniversalKalmanPredictor] 处理。
 */
internal class AndroidXMotionPredictor(view: View) {
    companion object {
        private const val TAG = "ReverieAndroidXPred"
    }

    private val context: Context = view.context.applicationContext
    private val predictor: MotionEventPredictor? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                MotionEventPredictor.newInstance(view)
            } catch (t: Throwable) {
                Log.w(TAG, "MotionEventPredictor init failed: ${t.message}")
                null
            }
        } else {
            null
        }
    private val systemCheck: MotionPredictor? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                MotionPredictor(context)
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }

    private var cachedDeviceId: Int = Int.MIN_VALUE
    private var cachedSource: Int = Int.MIN_VALUE
    private var cachedHardwareSupported: Boolean = false

    fun record(event: MotionEvent) {
        val p = predictor ?: return
        if (!isHardwareAvailable(event)) return
        try {
            p.record(event)
        } catch (_: Throwable) {}
    }

    fun predictPoint(event: MotionEvent, pointerIndex: Int, outPoint: FloatArray): Boolean {
        if (outPoint.size < 3) return false
        val p = predictor ?: return false
        if (!isHardwareAvailable(event)) return false
        if (pointerIndex !in 0 until event.pointerCount) return false

        val targetPointerId = event.getPointerId(pointerIndex)
        val predicted = try {
            p.predict()
        } catch (_: Throwable) {
            null
        } ?: return false

        return try {
            val predIdx = predicted.findPointerIndex(targetPointerId)
                .takeIf { it >= 0 } ?: 0
            if (predIdx !in 0 until predicted.pointerCount) return false
            val px = predicted.getX(predIdx)
            val py = predicted.getY(predIdx)
            val pp = predicted.getPressure(predIdx)
            if (!px.isFinite() || !py.isFinite()) return false
            outPoint[0] = px
            outPoint[1] = py
            outPoint[2] = if (pp.isFinite()) pp.coerceIn(0.01f, 1f) else 1f
            true
        } finally {
            try {
                predicted.recycle()
            } catch (_: Throwable) {}
        }
    }

    private fun isHardwareAvailable(event: MotionEvent): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        val sys = systemCheck ?: return false
        val devId = event.deviceId
        val src = event.source
        if (devId != cachedDeviceId || src != cachedSource) {
            cachedDeviceId = devId
            cachedSource = src
            cachedHardwareSupported = try {
                sys.isPredictionAvailable(devId, src)
            } catch (_: Throwable) {
                false
            }
        }
        return cachedHardwareSupported
    }
}
