/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.math.abs

/** 小米侧旋以圈为单位上报。静态笔尖角度的更新需要限频。 */
internal class BarrelRollState(val inputDeviceId: Int) {
    var sampleDegrees = Double.NaN
        private set
    var appliedDegrees = 0.0
        private set
    private var lastAppliedTime = -50L
    private var zeroSince = -1L
    // 批量触摸采样可能晚于多个姿态事件到达，只记录有变化的角度。
    private val times = LongArray(64)
    private val angles = DoubleArray(times.size)
    private var next = 0
    private var count = 0

    fun sampleAt(deviceId: Int, timeMillis: Long): Double {
        if (deviceId != inputDeviceId) return Double.NaN
        for (age in 1..count) {
            val i = (next - age + times.size) % times.size
            if (times[i] <= timeMillis) return angles[i]
        }
        return Double.NaN
    }

    val nextApplyTime: Long get() = lastAppliedTime + 50L
    val hasPendingChange: Boolean
        get() = sampleDegrees.isFinite() &&
            abs(BarrelRotationPolicy.normalizeDegrees(sampleDegrees - appliedDegrees)) >= 5.0

    fun record(turns: Float, timeMillis: Long) {
        if (!turns.isFinite() || turns < -0.5f || turns > 0.5f) return
        if (count > 0 && timeMillis < times[(next + times.size - 1) % times.size]) return
        // 忽略偶发的零值，持续回到零位时才更新。
        if (turns == 0f) {
            if (zeroSince < 0) zeroSince = timeMillis
            if (timeMillis - zeroSince < 50L) return
        } else {
            zeroSince = -1L
        }
        val degrees = turns.toDouble() * 360.0
        if (degrees != sampleDegrees) {
            sampleDegrees = degrees
            times[next] = timeMillis
            angles[next] = degrees
            next = (next + 1) % times.size
            if (count < times.size) count++
        }
    }

    fun applyPending(timeMillis: Long): Boolean {
        if (!hasPendingChange || timeMillis < nextApplyTime) return false
        appliedDegrees = sampleDegrees
        lastAppliedTime = timeMillis
        return true
    }
}
