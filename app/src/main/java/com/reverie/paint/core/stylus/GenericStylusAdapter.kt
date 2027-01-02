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
import com.reverie.paint.model.BUTTON_DOUBLE_MS
import com.reverie.paint.model.Tool
import com.reverie.paint.model.WacomPenButtons
import java.util.EnumMap
import java.util.EnumSet

/**
 * 通用触控手写笔协议适配器:
 * 支持标准 Android / Wacom EMR / Ugee / XP-Pen / Huion / USI / 蓝牙 HID 手写笔。
 *
 * 完整支持:
 * - 三个侧键 (KeyEvent 与 MotionEvent 双通道自动防重) 和独立尾键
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
    private val pending = EnumMap<GenericButtonKind, Runnable>(GenericButtonKind::class.java)
    private val keyDown = EnumSet.noneOf(GenericButtonKind::class.java)
    private val wacom = WacomPenButtons()
    private var wacomDeviceId = Int.MIN_VALUE
    private var isWacomPen = false
    private var namedProPen = false
    private var detectedPenName: String? = null
    private var hoverExit: Runnable? = null
    private var lastStylusChannelDeviceId: Int = Int.MIN_VALUE
    private var rememberedStylusChannel: Boolean = false
    private var lastDoubleTapKeyTime: Long = 0L

    companion object {
        private const val DOUBLE_TAP_KEY_DEDUP_MS = 180L
    }

    private fun usesWacomButtons(id: Int): Boolean {
        if (id != wacomDeviceId) {
            val name = InputDevice.getDevice(id)?.name
            wacomDeviceId = id
            namedProPen = WacomPenButtons.isProPen(name)
            isWacomPen = WacomPenButtons.matches(name, Build.MODEL, detectedPenName)
        }
        return isWacomPen
    }

    private fun usesWacomButtons(event: MotionEvent): Boolean {
        if (!usesWacomButtons(event.deviceId)) return false
        // A named pen can use mouse reports. An anonymous source must also identify itself as a pen.
        if (namedProPen) return true
        if (event.pointerCount == 0) return false
        val tool = event.getToolType(0)
        return tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER ||
            event.isFromSource(InputDevice.SOURCE_STYLUS)
    }

    override val isSideButtonPressed: Boolean
        get() = trackers.values.any { it.isDown }

    private fun trackerFor(kind: GenericButtonKind): GenericSideButtonTracker =
        trackers[kind] ?: GenericSideButtonTracker().also { trackers[kind] = it }

    override fun detect(context: Context, vm: PaintViewModel): StylusDeviceDetected {
        val hw = StylusHardwareInspector.inspect(context)
        val connectedPenName = hw.deviceName
        if (detectedPenName != connectedPenName) {
            detectedPenName = connectedPenName
            wacomDeviceId = Int.MIN_VALUE
        }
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
            GenericStylusSlot.TAIL -> GenericButtonKind.TAIL
            GenericStylusSlot.DOUBLE_TAP -> return false
        }
        if (event.keyCode in KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY..KeyEvent.KEYCODE_STYLUS_BUTTON_TERTIARY &&
            usesWacomButtons(event.deviceId)
        ) {
            if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return false
            val previous = wacom.active
            if (event.isCanceled) wacom.reset()
            else wacom.onKey(event.keyCode, event.action == KeyEvent.ACTION_DOWN)
            return updateWacom(previous, null, event.isCanceled, vm, feedbackManager)
        }
        val tracker = trackerFor(kind)
        if (!shouldIntercept(kind, tracker, vm)) return false

        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                keyDown.add(kind)
                if (event.repeatCount == 0 && tracker.onPressed(now)) {
                    val actionId = actionIdForKind(kind, vm)
                    if (vm.isStylusHoldActionId(actionId)) {
                        vm.beginStylusHoldActionId(actionId, "stylus:generic_${kind.name}")
                    }
                }
                true
            }
            KeyEvent.ACTION_UP -> {
                keyDown.remove(kind)
                if (event.isCanceled) {
                    vm.endStylusHoldActionId("stylus:generic_${kind.name}")
                    cancelPending(kind)
                    tracker.resetAll()
                    true
                } else {
                    handleButtonReleased(kind, tracker, now, vm, feedbackManager)
                }
            }
            else -> false
        }
    }

    private fun updateWacom(
        previous: GenericButtonKind?,
        event: MotionEvent?,
        canceled: Boolean,
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ): Boolean {
        val current = wacom.active
        val now = SystemClock.uptimeMillis()
        var handled = false
        if (previous != null && previous != current) {
            val tracker = trackerFor(previous)
            if (tracker.isDown) {
                if (canceled || current == GenericButtonKind.TERTIARY) {
                    // The first edge was part of the chord. Never dispatch its release binding.
                    vm.endStylusHoldActionId("stylus:generic_${previous.name}")
                    tracker.cancelPress()
                    handled = true
                } else {
                    handled = handleButtonReleased(previous, tracker, now, vm, feedbackManager)
                }
            }
        }
        if (current == null) return handled
        val tracker = trackerFor(current)
        if (current != previous && shouldIntercept(current, tracker, vm) && tracker.onPressed(now)) {
            val actionId = actionIdForKind(current, vm)
            if (vm.isStylusHoldActionId(actionId)) {
                vm.beginStylusHoldActionId(actionId, "stylus:generic_${current.name}")
            }
        }
        if (event != null && event.pointerCount > 0 && tracker.isDown) {
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_DOWN) {
                val tool = event.getToolType(0)
                val contact = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
                tracker.recordTouchMove(event.x, event.y, event.pressure, contact)
            }
            if ((action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) &&
                event.getToolType(event.actionIndex) == MotionEvent.TOOL_TYPE_STYLUS
            ) tracker.markToolContact()
        }
        // Let continuous hover and contact events reach the canvas between button edges.
        return handled || (tracker.isDown && (event == null || current != previous))
    }

    override fun onStylusMotionEvent(
        event: MotionEvent,
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ): Boolean {
        if (!vm.genericStylusEnabled) return false

        hoverExit?.let { handler.removeCallbacks(it) }
        hoverExit = null
        val buttonState = event.buttonState
        val action = event.actionMasked
        val actionBtn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) event.actionButton else 0

        if (usesWacomButtons(event)) {
            val previous = wacom.active
            val canceled = action == MotionEvent.ACTION_CANCEL
            if (canceled) wacom.reset() else wacom.onMotion(buttonState, action, actionBtn)
            if (wacom.active != null || previous != null) {
                return updateWacom(previous, event, canceled, vm, feedbackManager)
            }
        }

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
            if (kind == wacom.active) continue
            val isBtnDown = kind in keyDown || GenericStylusProtocol.isMotionButtonDown(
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
            }
            if ((action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) &&
                event.getToolType(event.actionIndex) == MotionEvent.TOOL_TYPE_STYLUS
            ) {
                tracker.markToolContact()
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
        if (!tracker.isDown) return true
        val holdSource = "stylus:generic_${kind.name}"
        if (vm.endStylusHoldActionId(holdSource)) {
            tracker.onReleased(now, holdToEraseEnabled = false, supportsDoubleClick = false, supportsLongPress = false)
            cancelPending(kind)
            return true
        }
        val binding = vm.physicalButtons.pen(kind)
        val outcome = tracker.onReleased(
            now = now,
            holdToEraseEnabled = binding.temporaryTool != null,
            supportsDoubleClick = !isNoneAction(binding.doubleClick),
            supportsLongPress = !isNoneAction(binding.hover) && !tracker.strokeHappened,
        )
        if (outcome == GenericButtonReleaseOutcome.IGNORED_DEBOUNCE) return true
        cancelPending(kind)
        when (outcome) {
            GenericButtonReleaseOutcome.LONG_PRESS -> dispatchAction(binding.hover, vm, feedbackManager)
            GenericButtonReleaseOutcome.DOUBLE_CLICK -> dispatchAction(binding.doubleClick, vm, feedbackManager)
            GenericButtonReleaseOutcome.SINGLE_CLICK -> dispatchAction(binding.click, vm, feedbackManager)
            GenericButtonReleaseOutcome.PENDING_SINGLE_CLICK -> {
                val task = Runnable {
                    pending.remove(kind)
                    if (tracker.consumePendingSingleClick() && vm.genericStylusEnabled) {
                        dispatchAction(binding.click, vm, feedbackManager)
                    }
                }
                pending[kind] = task
                handler.postDelayed(task, BUTTON_DOUBLE_MS)
            }
            else -> Unit
        }
        return true
    }

    private fun actionIdForKind(kind: GenericButtonKind, vm: PaintViewModel): String = when (kind) {
        GenericButtonKind.PRIMARY -> vm.genericPrimaryButtonAction
        GenericButtonKind.SECONDARY -> vm.genericSecondaryButtonAction
        GenericButtonKind.TERTIARY -> vm.genericTertiaryButtonAction
        GenericButtonKind.TAIL -> vm.physicalButtons.pen(kind).click
    }

    private fun cancelPending(kind: GenericButtonKind) {
        pending.remove(kind)?.let { handler.removeCallbacks(it) }
    }

    override fun flushPendingSingleClickOnTouchDown(
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ): Boolean {
        var handled = false
        for (kind in GenericButtonKind.entries) {
            val tracker = trackerFor(kind)
            if (tracker.isDown || !tracker.consumePendingSingleClick()) continue
            cancelPending(kind)
            if (dispatchAction(actionIdForKind(kind, vm), vm, feedbackManager)) handled = true
        }
        return handled
    }

    internal fun heldTool(event: MotionEvent, vm: PaintViewModel): Tool? {
        if (usesWacomButtons(event)) {
            wacom.preview(event.buttonState, event.actionMasked, event.actionButton)?.let {
                return vm.physicalButtons.hold(it)
            }
        }
        val stylus = GenericStylusProtocol.isStylusSpecificChannel(
            event.buttonState, 0, rememberedStylusChannel && event.deviceId == lastStylusChannelDeviceId,
        )
        for (kind in GenericButtonKind.entries) {
            val tool = vm.physicalButtons.hold(kind) ?: continue
            if (kind in keyDown ||
                GenericStylusProtocol.isMotionButtonDown(kind, event.buttonState, event.actionMasked, 0, stylus)
            ) return tool
        }
        return null
    }

    private fun shouldIntercept(
        kind: GenericButtonKind,
        tracker: GenericSideButtonTracker,
        vm: PaintViewModel,
    ): Boolean {
        if (tracker.isDown || vm.physicalButtons.hold(kind) != null) return true
        val binding = vm.physicalButtons.pen(kind)
        return !isNoneAction(binding.click) || !isNoneAction(binding.doubleClick) || !isNoneAction(binding.hover)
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
        // Android also sends HOVER_EXIT immediately before tip-down.
        hoverExit?.let { handler.removeCallbacks(it) }
        if (!isSideButtonPressed && wacom.active == null) return
        val task = Runnable {
            hoverExit = null
            wacom.active?.let { previous ->
                wacom.onMotion(0)
                updateWacom(previous, null, false, vm, feedbackManager)
            }
            for (kind in GenericButtonKind.entries) {
                if (kind !in keyDown && kind != wacom.active) {
                    handleButtonReleased(kind, trackerFor(kind), SystemClock.uptimeMillis(), vm, feedbackManager)
                }
            }
        }
        hoverExit = task
        handler.postDelayed(task, 80L)
    }

    override fun onActivityPause(activity: android.app.Activity) = resetState()

    override fun onWindowFocusChanged(activity: android.app.Activity, hasFocus: Boolean) {
        if (!hasFocus) resetState()
    }

    private fun resetState() {
        hoverExit?.let { handler.removeCallbacks(it) }
        hoverExit = null
        wacom.reset()
        wacomDeviceId = Int.MIN_VALUE
        keyDown.clear()
        GenericButtonKind.entries.forEach(::cancelPending)
        trackers.values.forEach { it.resetAll() }
        lastStylusChannelDeviceId = Int.MIN_VALUE
        rememberedStylusChannel = false
        lastDoubleTapKeyTime = 0L
    }

    override fun release() {
        resetState()
    }
}
