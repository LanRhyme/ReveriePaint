/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.brushEraserMode
import com.reverie.paint.core.brushPaintOpId
import com.reverie.paint.model.Tool

/**
 * Dedicated Stylus Adapter for Lenovo ZUI pen haptic feedback (`zui_pen_haptic`).
 *
 * The ZUI Notes app delegates continuous writing haptics, impact haptics and eraser-region
 * masking to a system service. This adapter mirrors that behavior through
 * [ZuiPenHapticClient] reflection, with explicit capability detection so non-ZUI devices and
 * older ROMs remain complete no-ops.
 *
 * Hooks are attached to [StylusFeedbackManager] on stroke start/stop and action confirmations
 * only; no calls happen on the per-move drawing hot path.
 */
class LenovoStylusAdapter : StylusBrandAdapter {
    override val brand: StylusBrand = StylusBrand.LENOVO

    private var currentVm: PaintViewModel? = null
    private var feedbackManager: StylusFeedbackManager? = null
    private var client: ZuiPenHapticClient? = null
    private var contentResolver: ContentResolver? = null
    private var levelObserver: ContentObserver? = null

    @Volatile
    private var hapticLevel: Int = ZuiPenHapticClient.LEVEL_FIRMLY

    private var continuousActive = false
    private var activeTypeId = -1
    private var hooksAttached = false
    private var enrolled = false

    override fun register(
        context: Context,
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ) {
        val appCtx = context.applicationContext
        currentVm = vm
        this.feedbackManager = feedbackManager
        if (hooksAttached) return

        val newClient = ZuiPenHapticClient(appCtx)
        if (!newClient.isAvailable) {
            client = null
            return
        }
        client = newClient
        hapticLevel = readSystemLevel(appCtx)

        feedbackManager.zuiWritingHapticsHook = { enabled, tool ->
            applyWritingHaptics(enabled, tool)
        }
        feedbackManager.zuiActionConfirmationHook = {
            triggerImpact(ZuiPenHapticClient.IMPACT_CLICK)
        }
        feedbackManager.zuiToolSwitchHook = {
            triggerImpact(ZuiPenHapticClient.IMPACT_BRUSH_CHANGE)
        }
        hooksAttached = true

        try {
            val resolver = appCtx.contentResolver
            contentResolver = resolver
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    onSystemLevelChanged(appCtx)
                }
            }
            resolver.registerContentObserver(
                Settings.Global.getUriFor(KEY_PEN_HAPTIC_LEVEL),
                false,
                observer,
            )
            levelObserver = observer
        } catch (t: Throwable) {
            Log.w(TAG, "register pen_haptic_level observer failed: ${t.message}")
        }
    }

    private fun applyWritingHaptics(enabled: Boolean, tool: Tool?) {
        val vm = currentVm ?: return
        val hapticClient = client ?: return
        if (!enabled || !vm.stylusHapticsEnabled || !vm.lenovoZuiHapticsEnabled) {
            stopContinuous(hapticClient)
            return
        }
        if (!hapticClient.isHapticReady()) {
            stopContinuous(hapticClient)
            return
        }
        val penType = resolveLenovoPenHapticType(vm, tool)
        val typeId = penType.id
        if (continuousActive && activeTypeId == typeId) return
        val started = hapticClient.startContinuous(
            typeId = typeId,
            levelId = hapticLevel,
            friction = true,
        )
        continuousActive = started
        activeTypeId = if (started) typeId else -1
    }

    private fun stopContinuous(hapticClient: ZuiPenHapticClient) {
        if (!continuousActive && activeTypeId < 0) return
        continuousActive = false
        activeTypeId = -1
        hapticClient.stopContinuous()
    }

    private fun triggerImpact(impactId: Int) {
        val vm = currentVm ?: return
        val hapticClient = client ?: return
        if (!vm.stylusHapticsEnabled || !vm.lenovoZuiHapticsEnabled) return
        if (!hapticClient.isHapticReady()) return
        hapticClient.triggerImpact(
            impactId = impactId,
            levelId = hapticLevel,
            times = 1,
            cutoffMs = 0,
        )
    }

    private fun onSystemLevelChanged(context: Context) {
        val newLevel = readSystemLevel(context)
        if (newLevel == hapticLevel) return
        hapticLevel = newLevel
        val hapticClient = client ?: return
        // Writing haptics may be active at the stale level: stop; next stroke uses the new level.
        if (continuousActive || activeTypeId >= 0) {
            stopContinuous(hapticClient)
        }
    }

    private fun readSystemLevel(context: Context): Int {
        return try {
            val raw = Settings.Global.getInt(
                context.contentResolver,
                KEY_PEN_HAPTIC_LEVEL,
                ZuiPenHapticClient.LEVEL_FIRMLY,
            )
            ZuiPenHapticClient.levelFromSystemSetting(raw)
        } catch (_: Throwable) {
            ZuiPenHapticClient.LEVEL_FIRMLY
        }
    }

    override fun syncSettings(vm: PaintViewModel, feedbackManager: StylusFeedbackManager) {
        val hapticClient = client ?: return
        val enabled = vm.stylusHapticsEnabled && vm.lenovoZuiHapticsEnabled
        if (!enabled) {
            if (enrolled) {
                enrolled = false
                hapticClient.setUseHaptic(false)
            }
            stopContinuous(hapticClient)
            return
        }
        if (!enrolled) {
            enrolled = true
            hapticClient.setUseHaptic(true)
        }
    }

    override fun onActivityPause(activity: android.app.Activity) {
        client?.let { stopContinuous(it) }
    }

    override fun detect(context: Context, vm: PaintViewModel): StylusDeviceDetected? {
        val hapticClient = client ?: return null
        val penStatus = readPenStatus(context)
        val ready = hapticClient.isHapticReady()
        return StylusDeviceDetected(
            brand = StylusBrand.LENOVO,
            isCurrentDeviceSupported = true,
            isConnected = resolveLenovoStylusConnected(
                penStatus = penStatus,
                hapticReady = ready,
                hasExternalStylus = hasConnectedStylus(context),
            ),
            deviceName = buildDeviceName(context),
        )
    }

    private fun readPenStatus(context: Context): Int {
        return try {
            Settings.Global.getInt(context.contentResolver, KEY_PEN_STATUS, PEN_STATUS_UNKNOWN)
        } catch (_: Throwable) {
            PEN_STATUS_UNKNOWN
        }
    }

    private fun hasConnectedStylus(context: Context): Boolean {
        return try {
            val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return false
            for (id in inputManager.inputDeviceIds) {
                val device = inputManager.getInputDevice(id) ?: continue
                val isExternal = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || device.isExternal
                if (isConnectedLenovoStylus(device.sources, device.name, isExternal)) return true
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun buildDeviceName(context: Context): String {
        val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: Build.DEVICE.orEmpty()
        return if (model.isBlank()) {
            context.getString(R.string.stylus_lenovo_title)
        } else {
            context.getString(R.string.stylus_lenovo_device_name, model)
        }
    }

    override fun unregister(context: Context) {
        teardown()
    }

    override fun release() {
        teardown()
    }

    private fun teardown() {
        levelObserver?.let { observer ->
            try {
                contentResolver?.unregisterContentObserver(observer)
            } catch (_: Throwable) {
            }
        }
        levelObserver = null
        contentResolver = null
        if (hooksAttached) {
            feedbackManager?.let { manager ->
                manager.zuiWritingHapticsHook = null
                manager.zuiActionConfirmationHook = null
                manager.zuiToolSwitchHook = null
            }
        }
        hooksAttached = false
        client?.let { hapticClient ->
            stopContinuous(hapticClient)
            if (enrolled) {
                enrolled = false
                hapticClient.setUseHaptic(false)
            }
        }
        enrolled = false
        client = null
        currentVm = null
        feedbackManager = null
    }

    companion object {
        private const val TAG = "ReverieLenovoStylus"
        const val KEY_PEN_HAPTIC_LEVEL = "pen_haptic_level"
        const val KEY_PEN_STATUS = "lenovo_pen_status"
        private const val PEN_STATUS_UNKNOWN = -1
    }
}

/**
 * 仅当 ZUI 服务可用且总开关/联想开关均开启后才会调用, 解析当前笔刷对应的连续触觉笔型。
 * 放在适配器侧按需执行, 避免非 ZUI 设备或关闭反馈时每次起笔都遍历预设与匹配字符串。
 */
internal fun resolveLenovoPenHapticType(
    vm: PaintViewModel,
    tool: Tool?,
): LenovoPenHapticType {
    val effectiveTool = tool ?: Tool.fromId(vm.currentToolId)
    val preset = vm.brushPresets.firstOrNull { it.index == vm.brushPresetIndex }
    return mapLenovoPenHapticType(
        isEraser = effectiveTool == Tool.ERASER || vm.isEraserMode,
        toolId = effectiveTool.id,
        paintOpId = vm.brushPaintOpId,
        brushGroup = preset?.group.orEmpty(),
        brushName = preset?.name.orEmpty(),
        eraserMode = vm.brushEraserMode,
    )
}

/**
 * ZUI global `lenovo_pen_status`: 0=disconnected, 1..4=connected pen families
 * (Picasso/Parker/Sheaffer/OMAS, matching the system ZuiPenService mapping).
 */
internal fun isLenovoPenStatusConnected(status: Int): Boolean = status in 1..4

/**
 * Prefer the ZUI system pen status once present because it reflects the actual Bluetooth pen
 * connection. Fall back to haptic readiness / external stylus devices only when the setting is
 * unavailable.
 */
internal fun resolveLenovoStylusConnected(
    penStatus: Int,
    hapticReady: Boolean,
    hasExternalStylus: Boolean,
): Boolean {
    if (penStatus >= 0) return isLenovoPenStatusConnected(penStatus)
    return hapticReady || hasExternalStylus
}

/**
 * InputDevice.sources 完整掩码匹配, 并排除内置触摸屏笔控制器 (例如常驻的
 * NVTCapacitivePen), 避免 SOURCE_CLASS_POINTER 共享位或设备名含 pen 造成误判。
 */
internal fun isConnectedLenovoStylus(
    sources: Int,
    deviceName: String,
    isExternal: Boolean,
): Boolean {
    if (!isExternal) return false
    val hasStylusSource = (sources and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS ||
        (sources and InputDevice.SOURCE_BLUETOOTH_STYLUS) == InputDevice.SOURCE_BLUETOOTH_STYLUS
    if (!hasStylusSource) return false
    val name = deviceName.lowercase()
    return name.contains("lenovo") || name.contains("zui") || name.contains("stylus") ||
        name.contains("pen") || name.contains("pencil")
}
