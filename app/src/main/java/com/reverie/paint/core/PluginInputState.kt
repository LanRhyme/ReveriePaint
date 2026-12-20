/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.hardware.input.InputManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.reverie.paint.core.plugin.PluginEvents
import com.reverie.paint.model.GamepadHistory
import com.reverie.paint.model.PluginShortcutRepeats

/** Foreground window only. All methods run on the main thread, never on the stroke or script thread. */
internal class PluginInputState(private val vm: PaintViewModel) : InputManager.InputDeviceListener {
    val repeats = PluginShortcutRepeats()
    val axes = GamepadHistory()
    private var manager: InputManager? = null
    private var listening = false
    private var windowFocused = false
    val focused: Boolean get() = manager != null && windowFocused
    private var enabled = false
    private var scheduled = false
    private var hatDown = false
    private var compare: ((Boolean) -> Unit)? = null

    private val notifyAxes = Runnable {
        scheduled = false
        if (enabled && focused) PluginEvents.post(AXES_CHANGED)
    }

    private val releaseCompare = Runnable {
        val old = compare
        compare = null
        if (old != null && vm.shortcutInput.compare === old && vm.shortcutInput.compareCode < 0) old(false)
    }

    /** Keyboard comparison uses a key-up event. Script calls are one-shot with a bounded release. */
    fun compareFilter(): Boolean {
        val callback = vm.shortcutInput.compare ?: return false
        if (vm.shortcutInput.compareCode >= 0 || compare != null) return false
        compare = callback
        callback(true)
        vm.mainHandler.postDelayed(releaseCompare, 500L)
        return true
    }

    fun resume(inputManager: InputManager, hasFocus: Boolean) {
        manager = inputManager
        windowFocused = hasFocus
    }

    fun pause() {
        focus(false)
        manager = null
    }

    fun focus(hasFocus: Boolean) {
        windowFocused = hasFocus
        if (!hasFocus) cancelInput()
    }

    fun cancelInput() {
        if (listening) {
            manager?.unregisterInputDeviceListener(this)
            listening = false
        }
        vm.mainHandler.removeCallbacks(notifyAxes)
        scheduled = false
        hatDown = false
        axes.release(SystemClock.uptimeMillis())
        vm.mainHandler.removeCallbacks(releaseCompare)
        releaseCompare.run()
    }

    fun reset() {
        // A callback belonging to the outgoing filter cannot safely touch the next document.
        compare = null
        cancelInput()
        axes.clear()
        repeats.clear()
    }

    fun setEnabled(value: Boolean) {
        if (enabled && !value) {
            cancelInput()
            axes.clear()
            repeats.clear()
        }
        enabled = value
    }

    override fun onInputDeviceAdded(deviceId: Int) = Unit
    override fun onInputDeviceChanged(deviceId: Int) = onInputDeviceRemoved(deviceId)
    override fun onInputDeviceRemoved(deviceId: Int) {
        if (deviceId == axes.deviceId && axes.release(SystemClock.uptimeMillis())) {
            hatDown = false
            scheduleNotification()
        }
    }

    // One trailing notification per 50 ms. Polling always sees the latest state, including a quick release.
    private fun scheduleNotification() {
        if (!scheduled) {
            scheduled = vm.mainHandler.postDelayed(notifyAxes, 50L)
        }
    }

    /** Called AFTER the Xiaomi posture adapter. Never interpret a stylus or remapped tablet as a gamepad. */
    fun motion(event: MotionEvent): Boolean {
        if (!enabled || !focused ||
            !(event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.isFromSource(InputDevice.SOURCE_GAMEPAD))
        ) return false
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            onInputDeviceRemoved(event.deviceId)
            return false
        }
        if (event.actionMasked != MotionEvent.ACTION_MOVE || event.pointerCount == 0 ||
            vm.currentPage != Page.PAINTING || vm.isTextInputActive || vm.isShortcutRecordingActive
        ) return false
        val device = event.device
        if (!isController(event, device)) return false
        if (!listening) {
            manager?.registerInputDeviceListener(this, vm.mainHandler)
            listening = true
        }
        val rightX = axis(device, MotionEvent.AXIS_Z, MotionEvent.AXIS_RX)
        val rightY = axis(device, MotionEvent.AXIS_RZ, MotionEvent.AXIS_RY)
        val lt = axis(device, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE)
        val rt = axis(device, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS)
        val wasMoving = !axes.neutral
        var changed = false
        val size = event.historySize
        for (h in 0..size) {
            val recorded = axes.record(
                if (h == size) event.eventTime else event.getHistoricalEventTime(h),
                event.deviceId,
                event.sample(MotionEvent.AXIS_X, h, size),
                event.sample(MotionEvent.AXIS_Y, h, size),
                event.sample(rightX, h, size),
                event.sample(rightY, h, size),
                event.sample(lt, h, size),
                event.sample(rt, h, size),
            )
            if (recorded) changed = true
        }
        if (changed) scheduleNotification()

        // Unhandled X/Y can become synthetic D-pad keys. Only take over analog motion when opted in.
        val wasHatDown = hatDown
        hatDown = event.getAxisValue(MotionEvent.AXIS_HAT_X) != 0f || event.getAxisValue(MotionEvent.AXIS_HAT_Y) != 0f
        return !wasHatDown && !hatDown && (wasMoving || !axes.neutral || changed) &&
            AXES_CHANGED in vm.pluginListenersState.registeredPluginListeners
    }

    private fun isController(event: MotionEvent, device: InputDevice?): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_STYLUS) ||
            event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS || event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER
        ) return false
        if (event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
            device?.supportsSource(InputDevice.SOURCE_GAMEPAD) == true
        ) return true
        if (device?.supportsSource(InputDevice.SOURCE_STYLUS) == true) return false
        if (device?.getMotionRange(MotionEvent.AXIS_X) != null) return true
        // Virtual controllers may have no InputDevice. A lone LTRIGGER can be Xiaomi pen roll.
        return (listening && event.deviceId == axes.deviceId) || event.x != 0f || event.y != 0f ||
            event.getAxisValue(MotionEvent.AXIS_Z) != 0f || event.getAxisValue(MotionEvent.AXIS_RZ) != 0f
    }

    private fun axis(device: InputDevice?, primary: Int, fallback: Int): Int =
        if (device?.getMotionRange(primary) == null && device?.getMotionRange(fallback) != null) fallback else primary

    private fun MotionEvent.sample(axis: Int, h: Int, size: Int): Float =
        if (h == size) getAxisValue(axis) else getHistoricalAxisValue(axis, 0, h)

    private companion object {
        const val AXES_CHANGED = "gamepad.axes.changed"
    }
}
