/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

enum class PickerAfterAction(val id: String) {
    CONTINUE("continue"),
    PREVIOUS("previous"),
    BRUSH("brush");

    /** A null target keeps the picker active. Cancellation only exits a temporary picker. */
    fun targetTool(previous: String, sampled: Boolean, temporary: Boolean): String? {
        if (!sampled && !temporary) return null
        if (sampled && this == CONTINUE) return null
        if (sampled && this == BRUSH) return Tool.BRUSH.id
        return previous.takeUnless { it.isEmpty() || it == Tool.PICKER.id } ?: Tool.BRUSH.id
    }

    companion object {
        fun fromId(id: String?): PickerAfterAction? = entries.firstOrNull { it.id == id }

        // Before a preference is chosen, preserve the original behaviour of each entry point.
        fun defaultFor(temporary: Boolean) = if (temporary) PREVIOUS else CONTINUE
    }
}

enum class EyedropperLoupeStyle(val id: String) {
    /** 圆环中心十字即为实际采样点 (新默认) */
    CENTERED("centered"),
    /** 经典分离式: 色环悬浮在采样点十字上方 */
    CLASSIC("classic"),
    ;

    companion object {
        fun fromId(id: String?): EyedropperLoupeStyle =
            entries.firstOrNull { it.id == id } ?: CENTERED
    }
}

enum class EyedropperOffsetDirection(val id: String) {
    NONE("none"),
    TOP("top"),
    TOP_LEFT("top_left"),
    TOP_RIGHT("top_right"),
    ;

    companion object {
        fun fromId(id: String?): EyedropperOffsetDirection =
            entries.firstOrNull { it.id == id } ?: TOP

        fun migrateFromLegacy(storedId: String?, legacyOffsetEnabled: Boolean): EyedropperOffsetDirection {
            if (!storedId.isNullOrEmpty()) return fromId(storedId)
            return if (legacyOffsetEnabled) TOP else NONE
        }
    }
}

/** 采样点 X 偏移 (dp); 返回原始 Float 避免触摸热路径装箱 */
fun computeEyedropperOffsetXDp(
    direction: EyedropperOffsetDirection,
    isReference: Boolean = false,
): Float {
    val base = if (isReference) 36f else 48f
    return when (direction) {
        EyedropperOffsetDirection.TOP_LEFT -> -base
        EyedropperOffsetDirection.TOP_RIGHT -> base
        EyedropperOffsetDirection.NONE, EyedropperOffsetDirection.TOP -> 0f
    }
}

/** 采样点 Y 偏移 (dp); 返回原始 Float 避免触摸热路径装箱 */
fun computeEyedropperOffsetYDp(
    direction: EyedropperOffsetDirection,
    style: EyedropperLoupeStyle,
    isReference: Boolean = false,
): Float {
    val base = if (isReference) 36f else 48f
    return when (direction) {
        EyedropperOffsetDirection.NONE -> 0f
        EyedropperOffsetDirection.TOP -> when (style) {
            EyedropperLoupeStyle.CENTERED -> if (isReference) -52f else -64f
            EyedropperLoupeStyle.CLASSIC -> -base
        }
        EyedropperOffsetDirection.TOP_LEFT, EyedropperOffsetDirection.TOP_RIGHT -> -base
    }
}

private const val RED_WEIGHT = 0.2126f
private const val GREEN_WEIGHT = 0.7152f
private const val BLUE_WEIGHT = 0.0722f
private const val CROSSHAIR_THRESHOLD = 0.5f

/** 根据下方采样色感知亮度决定中心准星使用黑色(true)还是白色(false); 透明像素默认用黑色 */
fun shouldUseDarkEyedropperCrosshair(r: Float, g: Float, b: Float, a: Float): Boolean {
    if (a <= 0.05f) return true
    val luminance = RED_WEIGHT * r + GREEN_WEIGHT * g + BLUE_WEIGHT * b
    return luminance > CROSSHAIR_THRESHOLD
}

/** Apply the crosshair threshold to opaque, composited pixels. Output clamps to black/white within one 8-bit step. */
internal fun crosshairContrastMatrix(): FloatArray {
    val gain = 255f
    val r = -gain * RED_WEIGHT
    val g = -gain * GREEN_WEIGHT
    val b = -gain * BLUE_WEIGHT
    val bias = 255f * (0.5f + gain * CROSSHAIR_THRESHOLD)
    return floatArrayOf(
        r, g, b, 0f, bias,
        r, g, b, 0f, bias,
        r, g, b, 0f, bias,
        0f, 0f, 0f, 1f, 0f,
    )
}
