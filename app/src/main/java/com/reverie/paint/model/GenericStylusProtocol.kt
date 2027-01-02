/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * 通用触控手写笔逻辑输入槽位:
 * - [PRIMARY]: 第一侧键 (下侧键 / Barrel 1)
 * - [SECONDARY]: 第二侧键 (上侧键 / Barrel 2)
 * - [TERTIARY]: 第三侧键 (Barrel 3)
 * - [TAIL]: 独立尾键
 * - [DOUBLE_TAP]: 独立硬件笔身双击手势键码
 */
enum class GenericStylusSlot {
    PRIMARY,
    SECONDARY,
    TERTIARY,
    DOUBLE_TAP,
    TAIL,
}

/** 物理按键追踪通道 (与按钮状态机一一对应)。 */
enum class GenericButtonKind {
    PRIMARY,
    SECONDARY,
    TERTIARY,
    TAIL,
}

/**
 * 通用 Android / EMR / HID 手写笔按键与 MotionEvent 位掩码解析规则 (纯 Kotlin, 无 Android 依赖)。
 *
 * 数值常量与 Android SDK `MotionEvent` / `KeyEvent` 一一对应:
 * - `BUTTON_PRIMARY = 1` (笔尖触屏, 绝不能当作侧键)
 * - `BUTTON_SECONDARY = 2` / `BUTTON_TERTIARY = 4` / `BUTTON_BACK = 8` / `BUTTON_FORWARD = 16`
 * - `BUTTON_STYLUS_PRIMARY = 32` / `BUTTON_STYLUS_SECONDARY = 64`
 */
object GenericStylusProtocol {
    const val BUTTON_PRIMARY = 1
    const val BUTTON_SECONDARY = 2
    const val BUTTON_TERTIARY = 4
    const val BUTTON_BACK = 8
    const val BUTTON_FORWARD = 16
    const val BUTTON_STYLUS_PRIMARY = 32
    const val BUTTON_STYLUS_SECONDARY = 64

    const val STYLUS_SPECIFIC_MASK = BUTTON_STYLUS_PRIMARY or BUTTON_STYLUS_SECONDARY
    const val MOUSE_EXTRA_MASK = BUTTON_BACK or BUTTON_FORWARD
    const val ALL_SIDE_BUTTON_MASK =
        STYLUS_SPECIFIC_MASK or BUTTON_SECONDARY or BUTTON_TERTIARY or MOUSE_EXTRA_MASK

    const val ACTION_BUTTON_PRESS = 11
    const val ACTION_BUTTON_RELEASE = 12
    const val ACTION_POINTER_DOWN = 5
    const val ACTION_POINTER_UP = 6
    const val ACTION_CANCEL = 3
    const val FLAG_CANCELED = 32
    const val API_TIRAMISU = 33

    /**
     * Android 13+ 多触点手掌防误触判定:
     * 除整组 `ACTION_CANCEL` 外, `ACTION_POINTER_UP` 附带 `MotionEvent.FLAG_CANCELED` 同样表示系统拒绝了该触点。
     */
    fun isPointerCanceled(actionMasked: Int, flags: Int, sdkInt: Int): Boolean =
        actionMasked == ACTION_CANCEL ||
            (actionMasked == ACTION_POINTER_UP && sdkInt >= API_TIRAMISU && (flags and FLAG_CANCELED) != 0)

    /** A palm landing or being rejected must not cancel the pen that is still in contact. */
    fun interruptsStroke(action: Int, actionIndex: Int, stylusIndex: Int, flags: Int, sdkInt: Int): Boolean =
        action == ACTION_CANCEL ||
            ((stylusIndex < 0 || actionIndex == stylusIndex) &&
                (action == ACTION_POINTER_DOWN || isPointerCanceled(action, flags, sdkInt)))

    // KeyEvent 常量数值 (经 Android SDK 核对)
    const val KEYCODE_CAMERA = 27
    const val KEYCODE_MEDIA_PLAY_PAUSE = 85
    const val KEYCODE_BUTTON_A = 96
    const val KEYCODE_BUTTON_B = 97
    const val KEYCODE_BUTTON_C = 98
    const val KEYCODE_BUTTON_X = 99
    const val KEYCODE_BUTTON_Z = 101
    const val KEYCODE_FORWARD = 125
    const val KEYCODE_BUTTON_1 = 188
    const val KEYCODE_BUTTON_2 = 189
    const val KEYCODE_BUTTON_3 = 190
    const val KEYCODE_BUTTON_4 = 191
    const val KEYCODE_STYLUS_BUTTON_PRIMARY = 308
    const val KEYCODE_STYLUS_BUTTON_SECONDARY = 309
    const val KEYCODE_STYLUS_BUTTON_TERTIARY = 310
    const val KEYCODE_STYLUS_BUTTON_TAIL = 311
    const val KEYCODE_F19 = 332
    const val KEYCODE_F20 = 333
    const val KEYCODE_F21 = 334
    const val KEYCODE_F22 = 335

    // 部分 Linux / HID 驱动历史遗留键码
    const val KEYCODE_LINUX_STYLUS_ALT_1 = 304
    const val KEYCODE_LINUX_STYLUS_ALT_2 = 305

    /**
     * 判断当前设备是否采用标准手写笔专用位 (`BUTTON_STYLUS_PRIMARY/SECONDARY`):
     * 一旦同一支笔在当前会话中出现过手写笔专用位 ([rememberedStylusChannel] = true),
     * 后续单独按下 `BUTTON_TERTIARY` (第 3 侧键) 时仍维持手写笔专用通道口径, 不回落成第 2 侧键。
     */
    fun isStylusSpecificChannel(
        buttonState: Int,
        actionButton: Int,
        rememberedStylusChannel: Boolean,
    ): Boolean {
        if (rememberedStylusChannel) return true
        return (buttonState and STYLUS_SPECIFIC_MASK) != 0 ||
            actionButton == BUTTON_STYLUS_PRIMARY ||
            actionButton == BUTTON_STYLUS_SECONDARY
    }

    /**
     * 判断在当前 `MotionEvent` 中指定按键槽位是否处于按下状态。
     * 注意: 绝不将 `BUTTON_PRIMARY` (1) 视作任何侧键。
     */
    fun isMotionButtonDown(
        kind: GenericButtonKind,
        buttonState: Int,
        actionMasked: Int,
        actionButton: Int,
        useStylusChannel: Boolean,
    ): Boolean {
        val isPressAction = actionMasked == ACTION_BUTTON_PRESS
        return when (kind) {
            GenericButtonKind.TAIL -> false // Key 311 only. The eraser tip is a tool, not a button.
            GenericButtonKind.PRIMARY -> if (useStylusChannel) {
                (buttonState and BUTTON_STYLUS_PRIMARY) != 0 ||
                    (isPressAction && actionButton == BUTTON_STYLUS_PRIMARY)
            } else {
                (buttonState and BUTTON_SECONDARY) != 0 ||
                    (isPressAction && actionButton == BUTTON_SECONDARY)
            }

            GenericButtonKind.SECONDARY -> if (useStylusChannel) {
                (buttonState and BUTTON_STYLUS_SECONDARY) != 0 ||
                    (isPressAction && actionButton == BUTTON_STYLUS_SECONDARY)
            } else {
                (buttonState and BUTTON_TERTIARY) != 0 ||
                    (isPressAction && actionButton == BUTTON_TERTIARY)
            }

            GenericButtonKind.TERTIARY -> if (useStylusChannel) {
                (buttonState and (BUTTON_TERTIARY or MOUSE_EXTRA_MASK)) != 0 ||
                    (isPressAction && (actionButton == BUTTON_TERTIARY ||
                        actionButton == BUTTON_BACK ||
                        actionButton == BUTTON_FORWARD))
            } else {
                (buttonState and MOUSE_EXTRA_MASK) != 0 ||
                    (isPressAction && (actionButton == BUTTON_BACK ||
                        actionButton == BUTTON_FORWARD))
            }
        }
    }

    /** 判断 `ACTION_BUTTON_RELEASE` 事件释放的是否为指定按键槽位。 */
    fun isMotionButtonRelease(
        kind: GenericButtonKind,
        actionMasked: Int,
        actionButton: Int,
        useStylusChannel: Boolean,
    ): Boolean {
        if (actionMasked != ACTION_BUTTON_RELEASE) return false
        return when (kind) {
            GenericButtonKind.TAIL -> false
            GenericButtonKind.PRIMARY -> if (useStylusChannel) {
                actionButton == BUTTON_STYLUS_PRIMARY
            } else {
                actionButton == BUTTON_SECONDARY
            }

            GenericButtonKind.SECONDARY -> if (useStylusChannel) {
                actionButton == BUTTON_STYLUS_SECONDARY
            } else {
                actionButton == BUTTON_TERTIARY
            }

            GenericButtonKind.TERTIARY -> if (useStylusChannel) {
                actionButton == BUTTON_TERTIARY ||
                    actionButton == BUTTON_BACK ||
                    actionButton == BUTTON_FORWARD
            } else {
                actionButton == BUTTON_BACK || actionButton == BUTTON_FORWARD
            }
        }
    }

    /** 任意手写笔侧键/额外按键掩码检查 (绝不包含 `BUTTON_PRIMARY = 1`)。 */
    fun hasAnySideButtonBit(buttonState: Int): Boolean =
        (buttonState and ALL_SIDE_BUTTON_MASK) != 0

    /**
     * 将 `KeyEvent.keyCode` 分类到逻辑槽位:
     * - [isStylusDevice] 为 true 时, 额外支持硬件笔身双击扩展键码 (`F19..F22`, `CAMERA`, `PLAY_PAUSE`)
     *   以及手写笔专用 `FORWARD`/`BUTTON_Z`, 避免误拦截常规键盘或遥控器。
     */
    fun classifyKeyCode(keyCode: Int, isStylusDevice: Boolean): GenericStylusSlot? = when (keyCode) {
        KEYCODE_STYLUS_BUTTON_PRIMARY,
        KEYCODE_BUTTON_1,
        KEYCODE_BUTTON_A,
        KEYCODE_LINUX_STYLUS_ALT_1,
        -> GenericStylusSlot.PRIMARY

        KEYCODE_STYLUS_BUTTON_SECONDARY,
        KEYCODE_BUTTON_2,
        KEYCODE_BUTTON_B,
        KEYCODE_LINUX_STYLUS_ALT_2,
        -> GenericStylusSlot.SECONDARY

        KEYCODE_STYLUS_BUTTON_TAIL -> GenericStylusSlot.TAIL

        KEYCODE_STYLUS_BUTTON_TERTIARY,
        KEYCODE_BUTTON_3,
        KEYCODE_BUTTON_4,
        KEYCODE_BUTTON_C,
        KEYCODE_BUTTON_X,
        -> GenericStylusSlot.TERTIARY

        KEYCODE_FORWARD,
        KEYCODE_BUTTON_Z,
        -> if (isStylusDevice) GenericStylusSlot.TERTIARY else null

        KEYCODE_F19,
        KEYCODE_F20,
        KEYCODE_F21,
        KEYCODE_F22,
        KEYCODE_CAMERA,
        KEYCODE_MEDIA_PLAY_PAUSE,
        -> if (isStylusDevice) GenericStylusSlot.DOUBLE_TAP else null

        else -> null
    }
}

/** 松开按键后状态机的纯决策结果。 */
enum class GenericButtonReleaseOutcome {
    /** 忽略 (短时重复上报/未曾按下) */
    IGNORED_DEBOUNCE,
    /** 此次按压期间已执行过按住擦除笔画, 抑制快捷键动作 */
    SUPPRESSED_BY_ERASE_STROKE,
    /** 触发单击动作 (无延迟即时派发) */
    SINGLE_CLICK,
    /** 进入双击等待窗口, 需要调度超时任务在未连按时派发单击 */
    PENDING_SINGLE_CLICK,
    /** 连续两次短间隔释放, 触发双击动作 */
    DOUBLE_CLICK,
    /** 长按超过阈值且未发生画布笔画, 触发长按动作 */
    LONG_PRESS,
}

/**
 * 单个物理侧键的状态追踪与单/双/长按判定 (纯 Kotlin, 可在 JVM 单测直接覆盖时间边界)。
 */
class GenericSideButtonTracker(
    private val minClickIntervalMs: Long = 80L,
    private val doubleClickTimeoutMs: Long = BUTTON_DOUBLE_MS,
    private val longPressTimeoutMs: Long = BUTTON_HOLD_MS,
    private val strokeDragThresholdPx: Float = 24f,
) {
    var isDown: Boolean = false
        private set
    var downTime: Long = 0L
        private set
    var downX: Float = Float.NaN
        private set
    var downY: Float = Float.NaN
        private set
    var strokeHappened: Boolean = false
        private set
    var lastReleaseTime: Long = 0L
        private set
    var clickCount: Int = 0
        private set

    fun onPressed(now: Long, x: Float = Float.NaN, y: Float = Float.NaN): Boolean {
        if (isDown) return false
        if (now - lastReleaseTime < minClickIntervalMs) return false
        isDown = true
        downTime = now
        downX = x
        downY = y
        strokeHappened = false
        return true
    }

    /**
     * 更新笔尖拖动距离判定。若按压最初由 `KeyEvent` 触发 (坐标为 NaN),
     * 在首个带压感的移动点处补录起点, 修复原先以 `(0, 0)` 计算位移导致的误判。
     */
    fun recordTouchMove(x: Float, y: Float, pressure: Float, isContact: Boolean) {
        if (!isDown || !isContact || pressure <= 0.01f) return
        if (downX.isNaN() || downY.isNaN()) {
            downX = x
            downY = y
            return
        }
        val dx = x - downX
        val dy = y - downY
        if (kotlin.math.hypot(dx, dy) > strokeDragThresholdPx) {
            strokeHappened = true
        }
    }

    fun onReleased(
        now: Long,
        holdToEraseEnabled: Boolean,
        supportsDoubleClick: Boolean,
        supportsLongPress: Boolean,
    ): GenericButtonReleaseOutcome {
        if (!isDown && now - lastReleaseTime < minClickIntervalMs) {
            return GenericButtonReleaseOutcome.IGNORED_DEBOUNCE
        }
        isDown = false
        if (now - lastReleaseTime < minClickIntervalMs) {
            return GenericButtonReleaseOutcome.IGNORED_DEBOUNCE
        }

        val pressDuration = if (downTime > 0L) now - downTime else 0L
        val sinceLastRelease = now - lastReleaseTime
        lastReleaseTime = now

        if (strokeHappened && holdToEraseEnabled) {
            resetClickSequence()
            return GenericButtonReleaseOutcome.SUPPRESSED_BY_ERASE_STROKE
        }
        strokeHappened = false

        if (supportsLongPress && downTime > 0L && pressDuration >= longPressTimeoutMs) {
            resetClickSequence()
            return GenericButtonReleaseOutcome.LONG_PRESS
        }

        if (supportsDoubleClick) {
            if (clickCount == 1 && sinceLastRelease <= doubleClickTimeoutMs) {
                resetClickSequence()
                return GenericButtonReleaseOutcome.DOUBLE_CLICK
            }
            clickCount = 1
            return GenericButtonReleaseOutcome.PENDING_SINGLE_CLICK
        }

        resetClickSequence()
        return GenericButtonReleaseOutcome.SINGLE_CLICK
    }

    /** 双击窗口超时后确认作为单击消费; 返回 true 表示仍处于待定状态应执行单击。 */
    fun consumePendingSingleClick(): Boolean {
        if (clickCount != 1) return false
        resetClickSequence()
        return true
    }

    /** A deliberate tip-down with a temporary tool counts even for a single dot. */
    fun markToolContact() {
        if (isDown) strokeHappened = true
    }

    fun clearStrokeFlag() {
        strokeHappened = false
    }

    fun resetClickSequence() {
        clickCount = 0
    }

    /** Discard a provisional press without losing an earlier pending single click. */
    internal fun cancelPress() {
        isDown = false
        downTime = 0L
        downX = Float.NaN
        downY = Float.NaN
        strokeHappened = false
    }

    fun resetAll() {
        cancelPress()
        lastReleaseTime = 0L
        clickCount = 0
    }
}
