/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * 笔尖落点校准: 系统上报位置与真实笔尖之间的**固定偏差补偿** (单位: 屏幕 px)。
 *
 * 为什么需要它:
 * 平板长期吸附磁吸保护壳、或笔身被磁化后, 数字化仪的坐标标定会被附近的磁场整体拉偏,
 * 于是系统上报的位置 p_raw 与用户真正想点的笔尖位置 p_physical 之间出现一个**常量**矢量偏差
 * b = p_raw - p_physical。表现就是"落笔点与笔尖错开, 不开光标根本估不准落点"。
 * 本类型表达的是要叠加到 p_raw 上的修正量 (即 -b): p_corrected = p_raw + offset。
 *
 * 坐标系约定:
 * [x]/[y] 始终以**设备自然方向 (display rotation 0) 的屏幕坐标系**存储, 不随 App 旋转变化。
 * 上报坐标的偏差矢量固定在数字化仪自身的物理坐标系里, 屏幕旋转后它在当前 display 坐标系中的
 * 分量会跟着转 90° 的整数倍; 因此存储用自然坐标系、应用时用 [toDisplay] 转换到当前朝向,
 * 避免"横屏校准完、竖屏反而更偏"。
 */
data class StylusTipOffset(val x: Int = 0, val y: Int = 0) {

    companion object {
        /** 单轴修正量上限 (px)。磁化偏移通常在几十 px 量级, 200px 已覆盖强磁化/高 DPI 的极端情况。 */
        const val MAX_PX = 200

        val ZERO = StylusTipOffset(0, 0)

        /** 由一次"瞄准目标点却落在了 [tapX],[tapY]"的测量反解出修正量 (绝对量, 与当前 offset 无关)。 */
        fun fromMissTap(targetX: Float, targetY: Float, tapX: Float, tapY: Float): StylusTipOffset {
            val dx = targetX - tapX
            val dy = targetY - tapY
            if (!dx.isFinite() || !dy.isFinite()) return ZERO
            return StylusTipOffset(
                dx.roundToIntSafe(),
                dy.roundToIntSafe(),
            ).clamped()
        }

        private fun Float.roundToIntSafe(): Int =
            kotlin.math.round(this).toInt().coerceIn(-MAX_PX, MAX_PX)
    }

    val isZero: Boolean get() = x == 0 && y == 0

    /** 越界输入 (旧版本偏好/异常值) 收敛到合法区间 */
    fun clamped(): StylusTipOffset = if (x in -MAX_PX..MAX_PX && y in -MAX_PX..MAX_PX) {
        this
    } else {
        StylusTipOffset(x.coerceIn(-MAX_PX, MAX_PX), y.coerceIn(-MAX_PX, MAX_PX))
    }

    /** 在当前朝向的坐标系里平移修正量 (方向键/拖拽微调用) */
    fun nudged(dx: Int, dy: Int): StylusTipOffset = StylusTipOffset(x + dx, y + dy).clamped()

    /**
     * 把向量在 display 坐标系内旋转 [quarterTurns] 个 90° (正数 = display rotation 递增一格)。
     * rotation 1 (90°) 时: display = (natural.y, -natural.x), 见 [toDisplay] 的推导。
     */
    fun rotatedBy(quarterTurns: Int): StylusTipOffset {
        return when (((quarterTurns % 4) + 4) % 4) {
            1 -> StylusTipOffset(y, -x)
            2 -> StylusTipOffset(-x, -y)
            3 -> StylusTipOffset(-y, x)
            else -> this
        }
    }

    /** 自然方向存储值 → 指定 display rotation 下的实际修正量 */
    fun toDisplay(displayRotation: Int): StylusTipOffset = rotatedBy(displayRotation)

    /** 指定 display rotation 下测得的修正量 → 自然方向存储值 */
    fun toNatural(displayRotation: Int): StylusTipOffset = rotatedBy(-displayRotation)

    /** 调试/埋点用的紧凑文本, 例如 "(+12, -4)" */
    fun formatPair(): String = "(${signed(x)}, ${signed(y)})"

    private fun signed(v: Int): String = if (v > 0) "+$v" else v.toString()
}
