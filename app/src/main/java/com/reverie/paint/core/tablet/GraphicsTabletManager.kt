/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.tablet

import android.app.Activity
import android.content.Context
import android.hardware.input.InputManager
import android.hardware.usb.UsbDevice
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import com.reverie.paint.core.Page
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.getOrCreateStylusDriver
import com.reverie.paint.model.GraphicsTabletMapper
import com.reverie.paint.model.MutableTabletHidFrame
import com.reverie.paint.model.TabletAspectMode
import com.reverie.paint.model.TabletDriverMode
import com.reverie.paint.model.TabletInputRoute
import com.reverie.paint.model.TabletMappingScope
import com.reverie.paint.model.TabletMotionTransform
import com.reverie.paint.model.TabletRotationMode
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * 通用外接数位板总控管理器:
 * - 统一协调「USB Host 独占直连」与「系统 MotionEvent 坐标重映射」双通道
 * - 负责横竖旋转 / 等比映射 / 全窗口虚拟光标与合成 MotionEvent 注入
 * - 将数位板笔侧键与板载按键接入既有 [StylusDriver] 与快捷键系统
 */
internal class GraphicsTabletManager(
    context: Context,
    private val vm: PaintViewModel,
) {
    private val appContext = context.applicationContext
    private var hostActivity: Activity? = null
    private var activityResumed = false

    @Volatile
    var snapshot: ConnectedTabletSnapshot = TabletDeviceDetector.inspect(appContext)
        private set

    /** 由 UI 宿主注入的当前画布窗口边界提供器 `[left, top, width, height]` (保持 `ui -> core` 单向依赖)。 */
    @Volatile
    var canvasBoundsProvider: ((IntArray) -> Boolean)? = null

    /** 由 UI 宿主注入的画布自绘光标激活查询 `(windowX, windowY) -> Boolean`, 防止与全局光标叠加出双光标。 */
    @Volatile
    var isCanvasCursorActiveProvider: CanvasCursorQuery? = null
    var onTabletHoverEnded: (() -> Unit)? = null

    fun interface CanvasCursorQuery {
        fun visibleAt(x: Float, y: Float): Boolean
    }

    private val inputManager = appContext.getSystemService(InputManager::class.java)
    private val inputListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = onInputDevicesChanged()
        override fun onInputDeviceChanged(deviceId: Int) = onInputDevicesChanged()
        override fun onInputDeviceRemoved(deviceId: Int) = onInputDevicesChanged()
    }

    private var syncingSettings = false

    private val usbSession = UsbTabletHostSession(
        context = appContext,
        onStateChanged = ::onUsbSessionChanged,
        onTabletAttached = { if (activityResumed) syncSettings() },
        onPermissionResolved = { granted ->
            if (granted) {
                syncSettings()
            } else {
                refreshSnapshot()
                vm.tabletStatusRevision++
            }
        },
        onFrame = ::handleUsbFrame,
    )

    val isUsbStreaming: Boolean get() = usbSession.isStreaming
    val usbSessionStatusDetail: String? get() = usbSession.lastStatusDetail
    val isDispatchingSynthetic: Boolean get() = syntheticDispatchDepth > 0

    private var syntheticDispatchDepth = 0
    private var systemCursorDevice = -1
    private var systemPenInRange = false
    private val transform = TabletMotionTransform()

    // USB 合成事件流状态
    private var usbDownTime = 0L
    private var wasUsbInRange = false
    private var wasUsbDown = false
    private var prevPadButton = 0
    private val mappedOut = FloatArray(4)
    private val canvasBoundsOut = IntArray(4)
    private val ptrProps = arrayOf(MotionEvent.PointerProperties().apply { id = 0 })
    private val ptrCoords = arrayOf(MotionEvent.PointerCoords().apply {
        size = 0.05f
        touchMajor = 4f
        touchMinor = 4f
    })

    fun onActivityResume(activity: Activity) {
        hostActivity = activity
        if (!activityResumed) inputManager?.registerInputDeviceListener(inputListener, null)
        activityResumed = true
        usbSession.registerReceiver()
        syncSettings()
    }

    fun onActivityPause() {
        if (activityResumed) inputManager?.unregisterInputDeviceListener(inputListener)
        activityResumed = false
        cancelSyntheticUsbStream()
        usbSession.stop()
        resetCursor()
        hostActivity = null
    }

    fun release() {
        onActivityPause()
        usbSession.unregisterReceiver()
    }

    private fun onUsbSessionChanged() {
        if (vm.tabletUsbStreaming != isUsbStreaming) {
            if (!isUsbStreaming) cancelSyntheticUsbStream()
            resetCursor()
        }
        refreshSnapshot()
        vm.tabletUsbStreaming = isUsbStreaming
        vm.tabletStatusRevision++
    }

    private fun onInputDevicesChanged() {
        if (!activityResumed) return
        val old = snapshot
        val fresh = refreshSnapshot()
        // Claiming a USB interface can itself remove its Android input node. Do not restart USB here.
        if (!isUsbStreaming && (old.inputDeviceId != fresh.inputDeviceId ||
                old.motionMinX != fresh.motionMinX || old.motionMaxX != fresh.motionMaxX ||
                old.motionMinY != fresh.motionMinY || old.motionMaxY != fresh.motionMaxY)
        ) resetCursor()
        vm.tabletStatusRevision++
    }

    fun onFocusLost() {
        cancelSyntheticUsbStream()
        resetCursor()
    }

    fun onWindowChanged() {
        onFocusLost()
        onInputDevicesChanged()
    }

    fun resetCursor() {
        if (systemCursorDevice >= 0) onTabletHoverEnded?.invoke()
        systemCursorDevice = -1
        systemPenInRange = false
        vm.tabletGlobalCursorVisible = false
        vm.tabletGlobalCursorPressed = false
    }

    fun refreshSnapshot(): ConnectedTabletSnapshot {
        val fresh = TabletDeviceDetector.inspect(appContext)
        snapshot = fresh
        return fresh
    }

    fun requestUsbPermission(): Boolean {
        val snap = refreshSnapshot()
        val dev: UsbDevice = snap.usbDevice ?: return false
        usbSession.requestPermission(dev)
        return true
    }

    fun syncSettings() {
        if (syncingSettings) return
        syncingSettings = true
        try {
            val snap = refreshSnapshot()
            val mode = TabletDriverMode.fromPref(vm.tabletDriverMode)
            val usbPreferred = mode == TabletDriverMode.USB_DIRECT ||
                (mode == TabletDriverMode.AUTO && !snap.isMotionEventSource)
            val usbDev = snap.usbDevice
            val shouldUseUsb = activityResumed &&
                vm.tabletAdapterEnabled &&
                usbPreferred &&
                usbDev != null &&
                snap.hasUsbPermission

            if (shouldUseUsb) {
                usbSession.start(usbDev)
            } else {
                if (usbSession.isStreaming) {
                    cancelSyntheticUsbStream()
                    usbSession.stop()
                }
                if (!vm.tabletAdapterEnabled) resetCursor()
            }
            vm.tabletUsbStreaming = usbSession.isStreaming
            vm.tabletStatusRevision++
        } finally {
            syncingSettings = false
        }
    }

    private fun route(event: MotionEvent): TabletInputRoute {
        if (isDispatchingSynthetic) return TabletInputRoute.PASS
        val route = snapshot.inputs.route(event.deviceId, vm.tabletAdapterEnabled, isUsbStreaming)
        if (route == TabletInputRoute.PASS || event.pointerCount != 1 ||
            !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER) ||
            event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
        ) return TabletInputRoute.PASS
        // Some drivers multiplex the pen and its mouse mirror on one input node.
        if (systemPenInRange && event.deviceId == systemCursorDevice &&
            event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
        ) return TabletInputRoute.CONSUME
        return route
    }

    /** Called before plugins, stylus buttons, hover forwarding and touch dispatch. */
    fun consumeDuplicate(event: MotionEvent): Boolean {
        if (isDispatchingSynthetic || !vm.tabletAdapterEnabled) return false
        val route = route(event)
        if (route == TabletInputRoute.CONSUME) return true
        if (route == TabletInputRoute.PASS && (systemCursorDevice >= 0 || vm.tabletGlobalCursorVisible)) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> resetCursor()
            }
        }
        return false
    }

    /** Android resolves the pointer at the original coordinates, which can be over a different child. */
    fun hideSystemPointer(event: MotionEvent, decorView: View): Boolean = when (route(event)) {
        TabletInputRoute.CONSUME -> true
        TabletInputRoute.MAP -> prepareTransform(decorView) ||
            isCanvasCursorActiveProvider?.visibleAt(event.x, event.y) == true
        TabletInputRoute.PASS -> false
    }

    private fun prepareTransform(decorView: View): Boolean {
        val scope = TabletMappingScope.fromPref(vm.tabletMappingScope)
        val target = resolveTargetRect(decorView, scope) ?: return false
        val snap = snapshot
        return transform.configure(
            snap.motionMinX, snap.motionMaxX, snap.motionMinY, snap.motionMaxY,
            decorView.width.toFloat(), decorView.height.toFloat(),
            target.left, target.top, target.width(), target.height(), snap.aspectRatio,
            TabletRotationMode.fromPref(vm.tabletRotationMode), TabletAspectMode.fromPref(vm.tabletAspectMode),
        )
    }

    /** The caller owns the returned copy. A null result leaves the original system event untouched. */
    fun remapSystemMotionEventIfNeeded(ev: MotionEvent, decorView: View): MotionEvent? {
        if (route(ev) != TabletInputRoute.MAP) return null
        val exited = ev.actionMasked == MotionEvent.ACTION_HOVER_EXIT || ev.actionMasked == MotionEvent.ACTION_CANCEL
        systemCursorDevice = if (exited) -1 else ev.deviceId
        systemPenInRange = !exited && (ev.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS ||
            ev.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER)
        val remap = prepareTransform(decorView)
        if (!remap || exited) {
            vm.tabletGlobalCursorVisible = false
            vm.tabletGlobalCursorPressed = false
        }
        if (!remap) return null

        val copy = mappedEvent(ev)
        if (!exited) {
            showMappedCursor(copy.x, copy.y, ev.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER, ev.pressure > 0.01f)
        }
        return copy
    }

    private fun mappedEvent(ev: MotionEvent): MotionEvent {
        val history = ev.historySize
        // Android has no public actionButton setter. Keep edge events intact, and use the same
        // fast path for unbatched points without tilt.
        if (ev.actionButton != 0 || (history == 0 && ev.getAxisValue(MotionEvent.AXIS_TILT) == 0f)) {
            transform.map(ev.x, ev.y, mappedOut)
            return MotionEvent.obtain(ev).apply { setLocation(mappedOut[0], mappedOut[1]) }
        }

        // MotionEvent.transform does not reliably rotate stylus orientation on all Android builds.
        // Reuse the pointer buffers and transform each sample, retaining its pressure and timestamp.
        ev.getPointerProperties(0, ptrProps[0])
        val firstTime = mapSample(ev, 0)
        val copy = MotionEvent.obtain(
            ev.downTime, firstTime, ev.action, 1, ptrProps, ptrCoords, ev.metaState, ev.buttonState,
            ev.xPrecision, ev.yPrecision, ev.deviceId, ev.edgeFlags, ev.source, ev.flags,
        )
        for (index in 1..history) {
            val time = mapSample(ev, index)
            copy.addBatch(time, ptrCoords, ev.metaState)
        }
        return copy
    }

    private fun mapSample(ev: MotionEvent, index: Int): Long {
        val point = ptrCoords[0]
        val time = if (index < ev.historySize) {
            ev.getHistoricalPointerCoords(0, index, point)
            ev.getHistoricalEventTime(index)
        } else {
            ev.getPointerCoords(0, point)
            ev.eventTime
        }
        transform.map(point.x, point.y, mappedOut)
        point.x = mappedOut[0]
        point.y = mappedOut[1]
        if (point.getAxisValue(MotionEvent.AXIS_TILT) > 0f) {
            point.orientation = transform.rotateOrientation(point.orientation)
        }
        return time
    }

    private fun showMappedCursor(x: Float, y: Float, eraser: Boolean, pressed: Boolean) {
        val drawGlobal = isCanvasCursorActiveProvider?.visibleAt(x, y) != true
        vm.tabletGlobalCursorVisible = drawGlobal
        if (drawGlobal) {
            vm.tabletGlobalCursorX = x
            vm.tabletGlobalCursorY = y
            vm.tabletGlobalCursorEraser = eraser
            vm.tabletGlobalCursorPressed = pressed
        }
    }

    private fun handleUsbFrame(frame: MutableTabletHidFrame) {
        val activity = hostActivity ?: return
        if (!activityResumed || !vm.tabletAdapterEnabled || !activity.hasWindowFocus()) return

        // 1. 板载物理快捷键处理 (上升沿触发对应 KeyEvent 供全局快捷键系统消费)
        if (frame.padButtonIndex != prevPadButton) {
            if (frame.padButtonIndex > 0) {
                dispatchTabletPadKey(activity, frame.padButtonIndex, KeyEvent.ACTION_DOWN)
            } else if (prevPadButton > 0) {
                dispatchTabletPadKey(activity, prevPadButton, KeyEvent.ACTION_UP)
            }
            prevPadButton = frame.padButtonIndex
        }
        if (!frame.hasPenData) return

        val decorView = activity.window?.decorView ?: return
        if (decorView.width <= 0 || decorView.height <= 0) return

        val scope = TabletMappingScope.fromPref(vm.tabletMappingScope)
        val rotMode = TabletRotationMode.fromPref(vm.tabletRotationMode)
        val aspectMode = TabletAspectMode.fromPref(vm.tabletAspectMode)
        val target = resolveTargetRect(decorView, scope) ?: return

        GraphicsTabletMapper.mapNormalized(
            nx = frame.nx,
            ny = frame.ny,
            tiltXDeg = frame.tiltXDeg,
            tiltYDeg = frame.tiltYDeg,
            tabletAspectRatio = usbSession.activeAspectRatio,
            targetLeft = target.left,
            targetTop = target.top,
            targetWidth = target.width(),
            targetHeight = target.height(),
            rotationMode = rotMode,
            aspectMode = aspectMode,
            out = mappedOut,
        )
        val screenX = mappedOut[0]
        val screenY = mappedOut[1]
        val tiltMagDeg = hypot(mappedOut[2], mappedOut[3]).coerceIn(0f, 60f)
        val tiltRad = Math.toRadians(tiltMagDeg.toDouble()).toFloat()
        val orientRad = if (tiltMagDeg > 0.01f) {
            atan2(mappedOut[2].toDouble(), -mappedOut[3].toDouble()).toFloat()
        } else {
            0f
        }

        val now = SystemClock.uptimeMillis()
        var buttonState = 0
        if (frame.button1) buttonState = buttonState or MotionEvent.BUTTON_STYLUS_PRIMARY
        if (frame.button2) buttonState = buttonState or MotionEvent.BUTTON_STYLUS_SECONDARY
        if (frame.button3) buttonState = buttonState or MotionEvent.BUTTON_TERTIARY

        ptrProps[0].id = 0
        ptrProps[0].toolType = if (frame.eraser) MotionEvent.TOOL_TYPE_ERASER else MotionEvent.TOOL_TYPE_STYLUS
        ptrCoords[0].clear()
        ptrCoords[0].x = screenX
        ptrCoords[0].y = screenY
        ptrCoords[0].pressure = if (frame.tipDown) frame.pressure.coerceIn(0.01f, 1f) else 0f
        ptrCoords[0].size = 0.05f
        ptrCoords[0].setAxisValue(MotionEvent.AXIS_TILT, tiltRad)
        ptrCoords[0].setAxisValue(MotionEvent.AXIS_ORIENTATION, orientRad)

        val driver = vm.stylusDriver ?: vm.getOrCreateStylusDriver(activity)

        if (!frame.inRange && !frame.tipDown) {
            if (wasUsbDown) {
                emitSyntheticTouch(activity, usbDownTime, now, MotionEvent.ACTION_UP, buttonState)
                wasUsbDown = false
            }
            if (wasUsbInRange) {
                emitSyntheticGeneric(activity, now, now, MotionEvent.ACTION_HOVER_EXIT, buttonState)
                driver.onStylusHoverExited()
                wasUsbInRange = false
            }
            resetCursor()
            return
        }

        showMappedCursor(screenX, screenY, frame.eraser, frame.tipDown)

        if (frame.tipDown) {
            if (wasUsbInRange && !wasUsbDown) {
                emitSyntheticGeneric(activity, now, now, MotionEvent.ACTION_HOVER_EXIT, buttonState)
                wasUsbInRange = false
            }
            if (!wasUsbDown) {
                usbDownTime = now
                wasUsbDown = true
                emitSyntheticTouch(activity, usbDownTime, now, MotionEvent.ACTION_DOWN, buttonState)
            } else {
                emitSyntheticTouch(activity, usbDownTime, now, MotionEvent.ACTION_MOVE, buttonState)
            }
        } else {
            if (wasUsbDown) {
                emitSyntheticTouch(activity, usbDownTime, now, MotionEvent.ACTION_UP, buttonState)
                wasUsbDown = false
            }
            if (!wasUsbInRange) {
                wasUsbInRange = true
                emitSyntheticGeneric(activity, now, now, MotionEvent.ACTION_HOVER_ENTER, buttonState)
            } else {
                emitSyntheticGeneric(activity, now, now, MotionEvent.ACTION_HOVER_MOVE, buttonState)
            }
        }
    }

    private fun dispatchTabletPadKey(activity: Activity, padIndex: Int, action: Int) {
        val keyCode = KeyEvent.KEYCODE_BUTTON_1 + (padIndex - 1).coerceIn(0, 15)
        val now = SystemClock.uptimeMillis()
        val keyEvent = KeyEvent(
            now,
            now,
            action,
            keyCode,
            0,
            0,
            -1,
            0,
            0,
            InputDevice.SOURCE_GAMEPAD,
        )
        activity.dispatchKeyEvent(keyEvent)
    }

    private fun emitSyntheticTouch(activity: Activity, downTime: Long, eventTime: Long, action: Int, buttonState: Int) {
        val ev = MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            ptrProps,
            ptrCoords,
            0,
            buttonState,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_STYLUS,
            0,
        )
        syntheticDispatchDepth++
        try {
            val driver = vm.stylusDriver ?: vm.getOrCreateStylusDriver(activity)
            driver.onStylusMotionEvent(ev)
            activity.dispatchTouchEvent(ev)
        } finally {
            syntheticDispatchDepth--
            ev.recycle()
        }
    }

    private fun emitSyntheticGeneric(activity: Activity, downTime: Long, eventTime: Long, action: Int, buttonState: Int) {
        val ev = MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            ptrProps,
            ptrCoords,
            0,
            buttonState,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_STYLUS,
            0,
        )
        syntheticDispatchDepth++
        try {
            val driver = vm.stylusDriver ?: vm.getOrCreateStylusDriver(activity)
            driver.onStylusMotionEvent(ev)
            activity.dispatchGenericMotionEvent(ev)
        } finally {
            syntheticDispatchDepth--
            ev.recycle()
        }
    }

    private fun cancelSyntheticUsbStream() {
        val activity = hostActivity
        val now = SystemClock.uptimeMillis()
        if (activity != null) {
            if (wasUsbDown) {
                emitSyntheticTouch(activity, usbDownTime, now, MotionEvent.ACTION_CANCEL, 0)
            }
            if (wasUsbInRange) {
                emitSyntheticGeneric(activity, now, now, MotionEvent.ACTION_HOVER_EXIT, 0)
            }
        }
        if (activity != null && prevPadButton > 0) {
            dispatchTabletPadKey(activity, prevPadButton, KeyEvent.ACTION_UP)
        }
        wasUsbDown = false
        wasUsbInRange = false
        prevPadButton = 0
    }

    private val targetRect = android.graphics.RectF()

    private fun resolveTargetRect(decorView: View, scope: TabletMappingScope): android.graphics.RectF? {
        if (decorView.width <= 0 || decorView.height <= 0) return null
        val bounds = canvasBoundsOut
        if (scope == TabletMappingScope.CANVAS_ONLY && vm.currentPage == Page.PAINTING &&
            canvasBoundsProvider?.invoke(bounds) == true && bounds[2] > 0 && bounds[3] > 0
        ) {
            targetRect.set(
                bounds[0].toFloat(), bounds[1].toFloat(),
                (bounds[0] + bounds[2]).toFloat(), (bounds[1] + bounds[3]).toFloat(),
            )
        } else {
            targetRect.set(0f, 0f, decorView.width.toFloat(), decorView.height.toFloat())
        }
        return targetRect
    }
}
