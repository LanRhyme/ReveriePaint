/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.abs

/** 外接数位板驱动通道模式。 */
enum class TabletDriverMode(val prefValue: String) {
    /** 自动: 已授权且支持 USB 直连时优先独占直连, 否则回落系统 MotionEvent */
    AUTO("AUTO"),
    /** 强制 USB Host 独占直连 (卸载内核 HID 驱动, 免 Root 绕过 Android 15+ 悬停吞触控) */
    USB_DIRECT("USB_DIRECT"),
    /** 仅走系统 Android MotionEvent 管线 */
    SYSTEM_MOTION("SYSTEM_MOTION");

    companion object {
        fun fromPref(value: String?): TabletDriverMode =
            entries.firstOrNull { it.prefValue.equals(value, ignoreCase = true) } ?: SYSTEM_MOTION
    }
}

/** 外接数位板物理摆放方向 / 旋转角。 */
enum class TabletRotationMode(val prefValue: String, val fixedDegrees: Int?) {
    /** 根据数位板物理长宽比与目标区域横竖状态自动匹配 (不一致时自动旋 90°) */
    AUTO("AUTO", null),
    /** 0° 标准横向 */
    DEG_0("DEG_0", 0),
    /** 90° 顺时针竖向 */
    DEG_90("DEG_90", 90),
    /** 180° 倒置横向 (左手握持常见) */
    DEG_180("DEG_180", 180),
    /** 270° 逆时针竖向 */
    DEG_270("DEG_270", 270);

    companion object {
        fun fromPref(value: String?): TabletRotationMode =
            entries.firstOrNull { it.prefValue.equals(value, ignoreCase = true) } ?: DEG_0
    }
}

/** 数位板映射目标区域范围。 */
enum class TabletMappingScope(val prefValue: String) {
    /** 全窗口映射 (含顶部栏、工具栏与弹窗交互) */
    FULL_WINDOW("FULL_WINDOW"),
    /** 仅映射绘画画布区 (UI 按钮保持手指点击) */
    CANVAS_ONLY("CANVAS_ONLY");

    companion object {
        fun fromPref(value: String?): TabletMappingScope =
            entries.firstOrNull { it.prefValue.equals(value, ignoreCase = true) } ?: FULL_WINDOW
    }
}

/** 数位板长宽比与工作区匹配方式。 */
enum class TabletAspectMode(val prefValue: String) {
    /** 保持数位板有效物理比例居中映射, 两侧/上下留空防笔画扁拉 */
    KEEP_RATIO("KEEP_RATIO"),
    /** 拉伸铺满目标区域 */
    STRETCH_FILL("STRETCH_FILL");

    companion object {
        fun fromPref(value: String?): TabletAspectMode =
            entries.firstOrNull { it.prefValue.equals(value, ignoreCase = true) } ?: STRETCH_FILL
    }
}

/** 映射输出目标点 (使用 FloatArray 供热路径复用以避免堆分配)。 */
object GraphicsTabletMapper {

    /**
     * 解析实际生效的旋转角度 (0 / 90 / 180 / 270):
     * 在 [TabletRotationMode.AUTO] 下, 当数位板原始长宽方向与目标窗口/画布方向不一致时自动旋转 90°。
     */
    fun resolveRotationDegrees(
        mode: TabletRotationMode,
        tabletAspectRatio: Float,
        targetWidth: Float,
        targetHeight: Float,
    ): Int {
        mode.fixedDegrees?.let { return it }
        if (targetWidth <= 0f || targetHeight <= 0f || tabletAspectRatio <= 0f) return 0
        val tabletIsLandscape = tabletAspectRatio >= 1f
        val targetIsLandscape = targetWidth >= targetHeight
        return if (tabletIsLandscape != targetIsLandscape) 90 else 0
    }

    /**
     * 将数位板原始轴坐标映射到目标矩形 `[targetLeft, targetTop, targetWidth, targetHeight]`。
     * @param nx 数位板原始归一化 X (0f..1f)
     * @param ny 数位板原始归一化 Y (0f..1f)
     * @param tiltXDeg 原始倾角 X (度)
     * @param tiltYDeg 原始倾角 Y (度)
     * @param out 长度至少为 4 的复用数组: `[screenX, screenY, rotatedTiltX, rotatedTiltY]`
     */
    fun mapNormalized(
        nx: Float,
        ny: Float,
        tiltXDeg: Float,
        tiltYDeg: Float,
        tabletAspectRatio: Float,
        targetLeft: Float,
        targetTop: Float,
        targetWidth: Float,
        targetHeight: Float,
        rotationMode: TabletRotationMode,
        aspectMode: TabletAspectMode,
        out: FloatArray,
    ) {
        val cnx = nx.coerceIn(0f, 1f)
        val cny = ny.coerceIn(0f, 1f)
        val deg = resolveRotationDegrees(rotationMode, tabletAspectRatio, targetWidth, targetHeight)

        val rx: Float
        val ry: Float
        val rtX: Float
        val rtY: Float
        val rotTabletAspect: Float
        val safeAspect = if (tabletAspectRatio.isFinite() && tabletAspectRatio > 0.05f) tabletAspectRatio else 1.6f

        when (deg) {
            90 -> {
                rx = 1f - cny
                ry = cnx
                rtX = -tiltYDeg
                rtY = tiltXDeg
                rotTabletAspect = 1f / safeAspect
            }
            180 -> {
                rx = 1f - cnx
                ry = 1f - cny
                rtX = -tiltXDeg
                rtY = -tiltYDeg
                rotTabletAspect = safeAspect
            }
            270 -> {
                rx = cny
                ry = 1f - cnx
                rtX = tiltYDeg
                rtY = -tiltXDeg
                rotTabletAspect = 1f / safeAspect
            }
            else -> {
                rx = cnx
                ry = cny
                rtX = tiltXDeg
                rtY = tiltYDeg
                rotTabletAspect = safeAspect
            }
        }

        val w = targetWidth.coerceAtLeast(1f)
        val h = targetHeight.coerceAtLeast(1f)

        val outX: Float
        val outY: Float
        if (aspectMode == TabletAspectMode.KEEP_RATIO) {
            val targetAspect = w / h
            if (abs(targetAspect - rotTabletAspect) < 0.005f) {
                outX = targetLeft + rx * w
                outY = targetTop + ry * h
            } else if (rotTabletAspect > targetAspect) {
                // 旋转后的数位板更宽: 宽度占满, 上下居中留白
                val mappedH = w / rotTabletAspect
                val offsetY = (h - mappedH) * 0.5f
                outX = targetLeft + rx * w
                outY = targetTop + offsetY + ry * mappedH
            } else {
                // 旋转后的数位板更窄高: 高度占满, 左右居中留白
                val mappedW = h * rotTabletAspect
                val offsetX = (w - mappedW) * 0.5f
                outX = targetLeft + offsetX + rx * mappedW
                outY = targetTop + ry * h
            }
        } else {
            outX = targetLeft + rx * w
            outY = targetTop + ry * h
        }

        out[0] = outX
        out[1] = outY
        out[2] = rtX
        out[3] = rtY
    }
}
