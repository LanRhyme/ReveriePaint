/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.beginStylusHoldActionId
import com.reverie.paint.core.endStylusHoldActionId
import com.reverie.paint.core.executeStylusActionId
import com.reverie.paint.core.isStylusHoldActionId
import com.reverie.paint.model.GenericButtonKind
import com.reverie.paint.model.GenericButtonReleaseOutcome
import com.reverie.paint.model.GenericSideButtonTracker
import com.reverie.paint.model.GenericStylusProtocol
import com.reverie.paint.model.GenericStylusSlot
import java.util.EnumMap

/**
 * 通用触控手写笔协议适配器:
 * 支持标准 Android / Wacom EMR / Ugee / XP-Pen / Huion / USI / 蓝牙 HID 手写笔。
 *
 * 完整支持:
 * - 第一、第二、第三侧键 / 尾键 (KeyEvent 与 MotionEvent 双通道自动防重)
 * - 主侧键双击、笔身独立双击手势与悬空长按
 * - 按住侧键临时切换橡皮擦及松键动作抑制
 * - 未映射为本地动作的按键透传全局快捷键系统
 */
class GenericStylusAdapter : StylusBrandAdapter {
    override val brand: StylusBrand = StylusBrand.GENERIC

    private val handler = Handler(Looper.getMainLooper())
    private val trackers = EnumMap<GenericButtonKind, GenericSideButtonTracker>(GenericButtonKind::class.java).apply {
        GenericButtonKind.entries.forEach { put(it, GenericSideButtonTracker()) }
    }
    private var pendingPrimarySingleClickRunnable: Runnable? = null
    private var lastStylusChannelDeviceId: Int = Int.MIN_VALUE
    private var rememberedStylusChannel: Boolean = false
    private var lastDoubleTapKeyTime: Long = 0L

    companion object {
        private const val DOUBLE_CLICK_TIMEOUT_MS = 280L
        private const val DOUBLE_TAP_KEY_DEDUP_MS = 180L
    }

    override val isSideButtonPressed: Boolean
        get() = trackers.values.any { it.isDown }

    private fun trackerFor(kind: GenericButtonKind): GenericSideButtonTracker =
        trackers[kind] ?: GenericSideButtonTracker().also { trackers[kind] = it }

    override fun detect(context: Context, vm: PaintViewModel): StylusDeviceDetected {
        val hw = StylusHardwareInspector.inspect(context)
        val connectedPenName = hw.deviceName
        val batterySuffix = hw.batteryPercent?.let { " · $it%" } ?: ""
        val named = connectedPenName?.let { "$it$batterySuffix" }
        val deviceName = when {
            vm.genericStylusEnabled && named != null ->
                context.getString(R.string.stylus_generic_device_enabled_named, named)
            vm.genericStylusEnabled ->
                context.getString(R.string.stylus_generic_device_enabled)
            named != null ->
                context.getString(R.string.stylus_generic_device_disabled_named, named)
            else ->
                context.getString(R.string.stylus_generic_device_disabled)
        }
        return StylusDeviceDetected(
            brand = StylusBrand.GENERIC,
            isCurrentDeviceSupported = true,
            isConnected = vm.genericStylusEnabled,
            deviceName = deviceName,
        )
    }

    override fun syncSettings(vm: PaintViewModel, feedbackManager: StylusFeedbackManager) {
        if (!vm.genericStylusEnabled) {
            resetState()
        }
    }

    override fun onStylusKeyEvent(
        event: KeyEvent,
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ): Boolean {
        if (!vm.genericStylusEnabled) return false
        val isStylusDev = isStylusInputKeyEvent(event)
        val slot = GenericStylusProtocol.classifyKeyCode(event.keyCode, isStylusDev) ?: return false
        val now = SystemClock.uptimeMillis()

        if (slot == GenericStylusSlot.DOUBLE_TAP) {
            if (isNoneAction(vm.genericDoubleTapAction)) return false
            if (event.action == KeyEvent.ACTION_DOWN) return true
            if (event.action == KeyEvent.ACTION_UP) {
                if (now - lastDoubleTapKeyTime < DOUBLE_TAP_KEY_DEDUP_MS) return true
                lastDoubleTapKeyTime = now
                return dispatchAction(vm.genericDoubleTapAction, vm, feedbackManager)
            }
            return false
        }

        val kind = when (slot) {
            GenericStylusSlot.PRIMARY -> GenericButtonKind.PRIMARY
            GenericStylusSlot.SECONDARY -> GenericButtonKind.SECONDARY
            GenericStylusSlot.TERTIARY -> GenericButtonKind.TERTIARY
            GenericStylusSlot.DOUBLE_TAP -> return false
        }
        val tracker = trackerFor(kind)
        if (!shouldIntercept(kind, tracker, vm)) return false

        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0 && tracker.onPressed(now)) {
                    val actionId = actionIdForKind(kind, vm)
                    if (vm.isStylusHoldActionId(actionId)) {
                        vm.beginStylusHoldActionId(actionId, "stylus:generic_${kind.name}")
                    }
                }
                true
            }
            KeyEvent.ACTION_UP -> handleButtonReleased(kind, tracker, now, vm, feedbackManager)
            else -> false
        }
    }

    override fun onStylusMotionEvent(
        event: MotionEvent,
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ): Boolean {
        if (!vm.genericStylusEnabled) return false

        val buttonState = event.buttonState
        val action = event.actionMasked
        val actionBtn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) event.actionButton else 0

        if (event.deviceId != lastStylusChannelDeviceId) {
            lastStylusChannelDeviceId = event.deviceId
            rememberedStylusChannel = false
        }
        val useStylusChannel = GenericStylusProtocol.isStylusSpecificChannel(
            buttonState = buttonState,
            actionButton = actionBtn,
            rememberedStylusChannel = rememberedStylusChannel,
        )
        if (useStylusChannel) {
            rememberedStylusChannel = true
        }

        val now = SystemClock.uptimeMillis()
        val isContact = event.pointerCount > 0 && (
            event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS ||
                event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER
            )
        val pressure = if (event.pointerCount > 0) event.getPressure(0) else 0f
        var handled = false

        for (kind in GenericButtonKind.entries) {
            val tracker = trackerFor(kind)
            val isBtnDown = GenericStylusProtocol.isMotionButtonDown(
                kind = kind,
                buttonState = buttonState,
                actionMasked = action,
                actionButton = actionBtn,
                useStylusChannel = useStylusChannel,
            )
            if (isBtnDown && !tracker.isDown) {
                if (shouldIntercept(kind, tracker, vm) && tracker.onPressed(now, event.x, event.y)) {
                    val actionId = actionIdForKind(kind, vm)
                    if (vm.isStylusHoldActionId(actionId)) {
                        vm.beginStylusHoldActionId(actionId, "stylus:generic_${kind.name}")
                    }
                    handled = true
                }
            } else if (isBtnDown && tracker.isDown) {
                if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_DOWN) {
                    tracker.recordTouchMove(event.x, event.y, pressure, isContact)
                }
            } else if (!isBtnDown && tracker.isDown) {
                if (handleButtonReleased(kind, tracker, now, vm, feedbackManager)) {
                    handled = true
                }
            } else if (GenericStylusProtocol.isMotionButtonRelease(kind, action, actionBtn, useStylusChannel)) {
                if (shouldIntercept(kind, tracker, vm) &&
                    handleButtonReleased(kind, tracker, now, vm, feedbackManager)
                ) {
                    handled = true
                }
            }
        }

        return handled
    }

    private fun handleButtonReleased(
        kind: GenericButtonKind,
        tracker: GenericSideButtonTracker,
        now: Long,
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ): Boolean {
        val holdSource = "stylus:generic_${kind.name}"
        if (vm.endStylusHoldActionId(holdSource)) {
            tracker.onReleased(now, holdToEraseEnabled = false, supportsDoubleClick = false, supportsLongPress = false)
            if (kind == GenericButtonKind.PRIMARY) cancelPendingSingleClick()
            return true
        }
        val supportsDoubleClick = kind == GenericButtonKind.PRIMARY && !isNoneAction(vm.genericDoubleTapAction)
        val supportsLongPress = kind == GenericButtonKind.PRIMARY && !isNoneAction(vm.genericLongPressAction)
        val outcome = tracker.onReleased(
            now = now,
            holdToEraseEnabled = vm.genericSideButtonErase,
            supportsDoubleClick = supportsDoubleClick,
            supportsLongPress = supportsLongPress,
        )

        return when (outcome) {
            GenericButtonReleaseOutcome.IGNORED_DEBOUNCE -> true
            GenericButtonReleaseOutcome.SUPPRESSED_BY_ERASE_STROKE -> {
                if (kind == GenericButtonKind.PRIMARY) cancelPendingSingleClick()
                true
            }
            GenericButtonReleaseOutcome.LONG_PRESS -> {
                cancelPendingSingleClick()
                dispatchAction(vm.genericLongPressAction, vm, feedbackManager)
            }
            GenericButtonReleaseOutcome.DOUBLE_CLICK -> {
                cancelPendingSingleClick()
                dispatchAction(vm.genericDoubleTapAction, vm, feedbackManager)
            }
            GenericButtonReleaseOutcome.PENDING_SINGLE_CLICK -> {
                schedulePendingPrimarySingleClick(tracker, vm, feedbackManager)
                true
            }
            GenericButtonReleaseOutcome.SINGLE_CLICK -> {
                dispatchAction(actionIdForKind(kind, vm), vm, feedbackManager)
            }
        }
    }

    private fun actionIdForKind(kind: GenericButtonKind, vm: PaintViewModel): String = when (kind) {
        GenericButtonKind.PRIMARY -> vm.genericPrimaryButtonAction
        GenericButtonKind.SECONDARY -> vm.genericSecondaryButtonAction
        GenericButtonKind.TERTIARY -> vm.genericTertiaryButtonAction
    }

    private fun schedulePendingPrimarySingleClick(
        tracker: GenericSideButtonTracker,
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ) {
        cancelPendingSingleClick()
        val runnable = Runnable {
            pendingPrimarySingleClickRunnable = null
            if (tracker.consumePendingSingleClick()) {
                dispatchAction(vm.genericPrimaryButtonAction, vm, feedbackManager)
            }
        }
        pendingPrimarySingleClickRunnable = runnable
        handler.postDelayed(runnable, DOUBLE_CLICK_TIMEOUT_MS)
    }

    private fun cancelPendingSingleClick() {
        pendingPrimarySingleClickRunnable?.let { handler.removeCallbacks(it) }
        pendingPrimarySingleClickRunnable = null
    }

    override fun flushPendingSingleClickOnTouchDown(
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ): Boolean {
        val tracker = trackerFor(GenericButtonKind.PRIMARY)
        if (tracker.isDown) return false
        val runnable = pendingPrimarySingleClickRunnable ?: return false
        handler.removeCallbacks(runnable)
        pendingPrimarySingleClickRunnable = null
        if (!tracker.consumePendingSingleClick()) return false
        return dispatchAction(vm.genericPrimaryButtonAction, vm, feedbackManager)
    }

    private fun shouldIntercept(
        kind: GenericButtonKind,
        tracker: GenericSideButtonTracker,
        vm: PaintViewModel,
    ): Boolean {
        if (tracker.isDown || vm.genericSideButtonErase) return true
        return when (kind) {
            GenericButtonKind.PRIMARY -> !isNoneAction(vm.genericPrimaryButtonAction) ||
                !isNoneAction(vm.genericDoubleTapAction) ||
                !isNoneAction(vm.genericLongPressAction)
            GenericButtonKind.SECONDARY -> !isNoneAction(vm.genericSecondaryButtonAction)
            GenericButtonKind.TERTIARY -> !isNoneAction(vm.genericTertiaryButtonAction)
        }
    }

    private fun dispatchAction(
        actionId: String,
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ): Boolean {
        if (isNoneAction(actionId)) return false
        if (vm.executeStylusActionId(actionId, source = "generic")) {
            if (vm.genericHapticsEnabled) {
                feedbackManager.triggerActionConfirmation()
            }
            return true
        }
        return false
    }

    private fun isStylusInputKeyEvent(event: KeyEvent): Boolean {
        val dev = event.device ?: if (event.deviceId > 0) InputDevice.getDevice(event.deviceId) else null
        if (dev != null && dev.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
            return false
        }
        if ((event.source and (InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_BLUETOOTH_STYLUS)) != 0) {
            return true
        }
        if (dev != null) {
            if ((dev.sources and (InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_BLUETOOTH_STYLUS)) != 0) {
                return true
            }
            val name = dev.name.lowercase()
            if (!name.contains("tablet") && !name.contains("pad")) {
                if (name.contains("stylus") || name.contains("pen") || name.contains("pencil") ||
                    name.contains("wacom") || name.contains("emr") || name.contains("ugee") ||
                    name.contains("xp-pen") || name.contains("huion")
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun isNoneAction(actionId: String): Boolean =
        actionId.trim().isEmpty() || actionId.trim().equals("none", ignoreCase = true)

    override fun onStylusHoverExited(vm: PaintViewModel, feedbackManager: StylusFeedbackManager) {
        val now = SystemClock.uptimeMillis()
        for (kind in GenericButtonKind.entries) {
            val tracker = trackerFor(kind)
            if (tracker.isDown) {
                handleButtonReleased(kind, tracker, now, vm, feedbackManager)
            }
            tracker.clearStrokeFlag()
        }
    }

    private fun resetState() {
        cancelPendingSingleClick()
        trackers.values.forEach { it.resetAll() }
        lastStylusChannelDeviceId = Int.MIN_VALUE
        rememberedStylusChannel = false
        lastDoubleTapKeyTime = 0L
    }

    override fun release() {
        resetState()
    }
}
