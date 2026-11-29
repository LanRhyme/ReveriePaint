/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

import android.content.Context
import android.hardware.BatteryState
import android.hardware.input.InputManager
import android.os.Build
import android.view.InputDevice
import android.view.MotionEvent
import kotlin.math.roundToInt

/**
 * 当前已连接手写笔的硬件能力与电池遥测快照 (遵循 Android 12/14+ 官方 InputDevice 规范)。
 */
internal data class StylusHardwareSnapshot(
    val connected: Boolean,
    val deviceName: String?,
    val batteryPercent: Int?,
    val isCharging: Boolean,
    val hasPressure: Boolean,
    val hasTilt: Boolean,
    val hasOrientation: Boolean,
    val hasBarrelRotation: Boolean,
    val hasHoverDistance: Boolean,
)

internal object StylusHardwareInspector {

    fun inspect(context: Context): StylusHardwareSnapshot {
        val inputManager = try {
            context.getSystemService(Context.INPUT_SERVICE) as? InputManager
        } catch (_: Throwable) {
            null
        } ?: return StylusHardwareSnapshot(
            connected = false,
            deviceName = null,
            batteryPercent = null,
            isCharging = false,
            hasPressure = false,
            hasTilt = false,
            hasOrientation = false,
            hasBarrelRotation = false,
            hasHoverDistance = false,
        )

        var connected = false
        var bestName: String? = null
        var bestBatteryPercent: Int? = null
        var bestCharging = false
        var hasPressure = false
        var hasTilt = false
        var hasOrientation = false
        var hasBarrelRotation = false
        var hasHoverDistance = false

        for (id in inputManager.inputDeviceIds) {
            val dev = try {
                inputManager.getInputDevice(id)
            } catch (_: Throwable) {
                null
            } ?: continue
            val sources = dev.sources
            val isStylus = (sources and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS ||
                (sources and InputDevice.SOURCE_BLUETOOTH_STYLUS) == InputDevice.SOURCE_BLUETOOTH_STYLUS
            if (!isStylus) continue

            connected = true
            val devPressure = dev.getMotionRange(MotionEvent.AXIS_PRESSURE) != null
            val devTilt = dev.getMotionRange(MotionEvent.AXIS_TILT) != null
            val devOrientation = dev.getMotionRange(MotionEvent.AXIS_ORIENTATION) != null
            val devRz = dev.getMotionRange(MotionEvent.AXIS_RZ) != null
            val devDist = dev.getMotionRange(MotionEvent.AXIS_DISTANCE) != null

            hasPressure = hasPressure || devPressure
            hasTilt = hasTilt || devTilt
            hasOrientation = hasOrientation || devOrientation
            hasBarrelRotation = hasBarrelRotation || devRz
            hasHoverDistance = hasHoverDistance || devDist

            val name = dev.name.trim()
            if (name.isNotEmpty() && (bestName == null || devPressure)) {
                bestName = name
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    val bs = dev.batteryState
                    if (bs.isPresent && bs.capacity.isFinite() && bs.capacity >= 0f) {
                        val pct = (bs.capacity * 100f).roundToInt().coerceIn(0, 100)
                        if (bestBatteryPercent == null) {
                            bestBatteryPercent = pct
                            bestCharging = bs.status == BatteryState.STATUS_CHARGING ||
                                bs.status == BatteryState.STATUS_FULL
                        }
                    }
                } catch (_: Throwable) {}
            }
        }

        return StylusHardwareSnapshot(
            connected = connected,
            deviceName = bestName,
            batteryPercent = bestBatteryPercent,
            isCharging = bestCharging,
            hasPressure = hasPressure,
            hasTilt = hasTilt,
            hasOrientation = hasOrientation,
            hasBarrelRotation = hasBarrelRotation,
            hasHoverDistance = hasHoverDistance,
        )
    }
}
