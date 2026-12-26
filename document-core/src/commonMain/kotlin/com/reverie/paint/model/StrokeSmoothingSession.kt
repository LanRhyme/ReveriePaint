// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

private const val SMOOTHING_HISTORY_CAPACITY = 128

/** 每个绘制区域独立持有笔画历史，试画不会改变画布的滤波状态。 */
class StrokeSmoothingSession {
    // Krita Gaussian Weighted Smoothing history buffer (zero allocation)
    private val smoothingHistX = FloatArray(SMOOTHING_HISTORY_CAPACITY)
    private val smoothingHistY = FloatArray(SMOOTHING_HISTORY_CAPACITY)
    private val smoothingHistP = DoubleArray(SMOOTHING_HISTORY_CAPACITY)
    private val smoothingHistDist = DoubleArray(SMOOTHING_HISTORY_CAPACITY)
    private var smoothingHistCount = 0
    private val strokeFilters = StrokeFilters()
    private val strokeStreamline = StrokeStreamline()
    var activeSmoothing = BrushSmoothing()
    private val activeSmoothingType get() = activeSmoothing.mode
    var smoothedStrokeX = 0f
    var smoothedStrokeY = 0f
    var smoothedStrokePressure = 0.0
    var lastInputEventTimeMs: Long = 0L
    var emittedTiltX = 0.0
    var emittedTiltY = 0.0
    var emittedRotation = 0.0

    fun beginStrokeSmoothing(
        startX: Float, startY: Float, effPressure: Double,
        safeTiltX: Double, safeTiltY: Double, safeRotation: Double, inputEventTimeMs: Long,
    ) {
        smoothedStrokeX = startX
        smoothedStrokeY = startY
        smoothedStrokePressure = effPressure
        smoothingHistX[0] = startX
        smoothingHistY[0] = startY
        smoothingHistP[0] = effPressure
        smoothingHistDist[0] = 0.0
        smoothingHistCount = 1
        if (activeSmoothingType == BrushSmoothing.BASIC) strokeStreamline.begin(startX, startY)
        if (activeSmoothingType >= BrushSmoothing.DYNAMIC) {
            val samples = if (activeSmoothingType == BrushSmoothing.STABILIZER) activeSmoothing.options.samples else 1
            strokeFilters.begin(startX, startY, effPressure, safeTiltX, safeTiltY, safeRotation, samples)
        }
        lastInputEventTimeMs = if (activeSmoothingType == BrushSmoothing.DYNAMIC) inputEventTimeMs else 0L
    }

    fun strokeSampleInterval(inputEventTimeMs: Long): Long {
        // dt 优先用输入事件时间戳: 同一帧内被批处理的多点采样, uptimeMillis 差值会全部坍缩成 1ms,
        // 速度估计被放大 8~16 倍。拿不到事件时间时按 240Hz 取 4ms。
        return if (lastInputEventTimeMs > 0L && inputEventTimeMs > lastInputEventTimeMs) {
            (inputEventTimeMs - lastInputEventTimeMs).coerceIn(1L, 100L)
        } else {
            4L
        }
    }

    fun smoothStrokeSample(
        targetX: Float, targetY: Float, effPressure: Double,
        safeTiltX: Double, safeTiltY: Double, safeRotation: Double,
        inputEventTimeMs: Long, dt: Long, docToDpScale: Float, effectiveZoom: Double,
    ): Boolean {
        val pixel = activeSmoothingType == BrushSmoothing.PIXEL
        var effX = targetX
        var effY = targetY
        var effP = effPressure

        emittedTiltX = safeTiltX
        emittedTiltY = safeTiltY
        emittedRotation = safeRotation
        when (activeSmoothingType) {
            BrushSmoothing.DYNAMIC -> {
                val options = activeSmoothing.options
                strokeFilters.dynamic(targetX, targetY, dt, options.mass, options.drag)
                effX = strokeFilters.x
                effY = strokeFilters.y
                lastInputEventTimeMs = inputEventTimeMs
            }
            BrushSmoothing.PIXEL, BrushSmoothing.STABILIZER -> {
                lastInputEventTimeMs = inputEventTimeMs
                val emit = if (pixel) {
                    strokeFilters.pixel(targetX, targetY, effPressure, safeTiltX, safeTiltY, safeRotation)
                } else {
                    val options = activeSmoothing.options
                    val zoom = effectiveZoom.coerceAtLeast(0.001)
                    strokeFilters.stabilize(
                        targetX, targetY, effPressure, safeTiltX, safeTiltY, safeRotation,
                        options.delay / zoom, options.stabilizeSensors,
                    )
                }
                if (!emit) return false
                effX = strokeFilters.x
                effY = strokeFilters.y
                effP = strokeFilters.pressure
                emittedTiltX = strokeFilters.tiltX
                emittedTiltY = strokeFilters.tiltY
                emittedRotation = strokeFilters.rotation
            }
            BrushSmoothing.OFF -> {
                smoothedStrokeX = targetX
                smoothedStrokeY = targetY
                smoothedStrokePressure = effPressure
                lastInputEventTimeMs = inputEventTimeMs
            }
            BrushSmoothing.WEIGHTED -> {
                val count = smoothingHistCount
                val prevX = smoothingHistX[count - 1]
                val prevY = smoothingHistY[count - 1]
                val curDist = hypot((targetX - prevX).toDouble(), (targetY - prevY).toDouble())

                val lastIdx: Int
                if (count < SMOOTHING_HISTORY_CAPACITY) {
                    lastIdx = count
                    smoothingHistCount = count + 1
                } else {
                    smoothingHistX.copyInto(smoothingHistX, 0, 1, SMOOTHING_HISTORY_CAPACITY)
                    smoothingHistY.copyInto(smoothingHistY, 0, 1, SMOOTHING_HISTORY_CAPACITY)
                    smoothingHistP.copyInto(smoothingHistP, 0, 1, SMOOTHING_HISTORY_CAPACITY)
                    smoothingHistDist.copyInto(smoothingHistDist, 0, 1, SMOOTHING_HISTORY_CAPACITY)
                    lastIdx = SMOOTHING_HISTORY_CAPACITY - 1
                }
                // 严禁把平滑后的输出写回 smoothingHistX/Y (否则 FIR 退化为高滞后 IIR 自回归滤波)
                smoothingHistX[lastIdx] = targetX
                smoothingHistY[lastIdx] = targetY
                smoothingHistP[lastIdx] = effPressure
                smoothingHistDist[lastIdx] = curDist

                if (smoothingHistCount >= 2) {
                    lastInputEventTimeMs = inputEventTimeMs

                    val zoomCoeff = if (activeSmoothing.scalable && effectiveZoom > 0.001) 1.0 / effectiveZoom else 1.0

                    // Normalized speed in range [0.0, 1.0] (0 = slow/fine lines, 1 = rapid sweep)
                    val travel = curDist * (if (activeSmoothing.scalable) effectiveZoom else 1.0)
                    val speed = (travel / dt / activeSmoothing.options.weightedSpeed).coerceIn(0.0, 1.0)
                    val effDist = zoomCoeff * (
                        (1.0 - speed) * activeSmoothing.maxDistance + speed * activeSmoothing.minDistance
                    )
                    val baseSigma = effDist / 3.0
                    // Keep multiple samples even at high speed or on high-DPI screens.
                    val minSigma = maxOf(2.5, curDist * 0.6)
                    val sigma = maxOf(baseSigma, minSigma * (effDist / 40.0).coerceIn(0.3, 1.8))

                    if (sigma > 0.001) {
                        val gaussianWeight = 1.0 / (sqrt(2.0 * PI) * sigma)
                        val gaussianWeight2 = sigma * sigma

                        val w0 = gaussianWeight
                        var scaleSum = w0
                        var weightedX = w0 * smoothingHistX[lastIdx]
                        var weightedY = w0 * smoothingHistY[lastIdx]
                        var weightedP = w0 * smoothingHistP[lastIdx]
                        val baseRate = w0
                        var accumulatedDist = 0.0

                        for (i in lastIdx - 1 downTo 0) {
                            var segDist = smoothingHistDist[i + 1]
                            if (i < lastIdx - 1) {
                                val pressureGrad = smoothingHistP[i] - smoothingHistP[i + 1]
                                val tailAgg = 40.0 * activeSmoothing.tail
                                if (pressureGrad > 0.0) {
                                    segDist += pressureGrad * tailAgg * (1.0 - smoothingHistP[i]) * 3.0 * sigma
                                }
                            }
                            accumulatedDist += segDist

                            val rate = gaussianWeight *
                                exp(-accumulatedDist * accumulatedDist / (2.0 * gaussianWeight2))
                            if (scaleSum > w0 && (rate <= 0.0 || (baseRate / rate) > 100.0)) {
                                break
                            }

                            scaleSum += rate
                            weightedX += rate * smoothingHistX[i]
                            weightedY += rate * smoothingHistY[i]
                            if (activeSmoothing.pressure) {
                                weightedP += rate * smoothingHistP[i]
                            }
                        }

                        if (scaleSum > 0.0) {
                            effX = (weightedX / scaleSum).toFloat()
                            effY = (weightedY / scaleSum).toFloat()
                            effP = if (activeSmoothing.pressure) (weightedP / scaleSum) else effPressure
                            if (activeSmoothing.pressure) {
                                smoothingHistP[lastIdx] = effP
                            }
                        }
                    }
                }
                smoothedStrokeX = effX
                smoothedStrokeY = effY
                smoothedStrokePressure = effP
            }
            else -> {
                lastInputEventTimeMs = inputEventTimeMs
                val stabFactor = activeSmoothing.strength
                val base = strokeStreamline.move(targetX, targetY, stabFactor, docToDpScale)
                effX = strokeStreamline.x.toFloat()
                effY = strokeStreamline.y.toFloat()
                if (activeSmoothing.pressure && stabFactor > 0.0) {
                    val pressureAlpha = maxOf(base * 3.5f, 0.4f).coerceAtMost(1.0f)
                    effP = smoothedStrokePressure + (effPressure - smoothedStrokePressure) * pressureAlpha
                }
            }
        }
        smoothedStrokeX = effX
        smoothedStrokeY = effY
        smoothedStrokePressure = effP
        return true
    }
}
