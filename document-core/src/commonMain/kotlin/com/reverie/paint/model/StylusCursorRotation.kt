/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * 笔刷光标方向角的唯一来源 (issue #262)。
 *
 * 端口: 光标必须与笔迹取**同一角度源**, 否则会出现"侧旋只转笔迹、不转光标":
 * 笔迹角度 = 笔刷静态角度 + 笔刷旋转 + 实时侧旋 roll (+ 运笔方向) + 画布旋转。
 *
 * 关键约定: [barrelRoll] **无条件**参与。
 * 当笔刷的 rotation sensor 选的是 "rotation" 时, 引擎按动态曲线逐落印取角, 不再写
 * `setBrushAngle`, 但 `appliedBarrelRoll` 依然是最新的实时侧旋值; 用户感知是"墨迹随笔身转动",
 * 光标必须跟着转。历史实现在该分支把 roll 置零, 正是"转笔光标不转"的直接原因。
 *
 * 注意这是 1:1 映射: 若笔刷对旋转传感器配了增益/曲线, 光标朝向与真实落印角度会有
 * 与曲线相关的偏差 —— 这是"不做逐落印几何反解"的折中, 视觉上仍同步转向。
 */
object StylusCursorRotation {

    /**
     * @param brushAngle 笔刷静态角度 (deg)
     * @param brushRotation 笔刷自身的旋转偏移 (deg)
     * @param barrelRoll 最近一次已应用的笔身侧旋 (deg)
     * @param motionDegrees 运笔方向角 (仅"跟随方向"/drawingangle 传感器时非 0)
     * @param canvasRotation 画布旋转 (deg)
     */
    fun degrees(
        brushAngle: Double,
        brushRotation: Double,
        barrelRoll: Double,
        motionDegrees: Float,
        canvasRotation: Float,
    ): Float = (brushAngle + brushRotation + barrelRoll + motionDegrees).toFloat() + canvasRotation
}
