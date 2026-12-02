/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.tablet

import android.app.Activity
import android.content.Context
import android.hardware.usb.UsbDevice
import android.os.Build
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
import com.reverie.paint.model.TabletMappingScope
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
    var isCanvasCursorActiveProvider: ((Float, Float) -> Boolean)? = null

    private var syncingSettings = false

    private val usbSession = UsbTabletHostSession(
        context = appContext,
        onStateChanged = {
            refreshSnapshot()
            vm.tabletUsbStreaming = isUsbStreaming
            vm.tabletStatusRevision++
        },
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
    private var lastMotionRemappedCursorTime = 0L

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
        activityResumed = true
        usbSession.registerReceiver()
        syncSettings()
    }

    fun onActivityPause() {
        activityResumed = false
        cancelSyntheticUsbStream()
        usbSession.stop()
        vm.tabletGlobalCursorVisible = false
        vm.tabletSystemPointerHidden = false
        vm.tabletUsbStreaming = false
        hostActivity = null
    }

    fun release() {
        cancelSyntheticUsbStream()
        usbSession.stop()
        usbSession.unregisterReceiver()
        vm.tabletGlobalCursorVisible = false
        vm.tabletSystemPointerHidden = false
        vm.tabletUsbStreaming = false
        hostActivity = null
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

            if (shouldUseUsb && usbDev != null) {
                vm.tabletSystemPointerHidden = false
                usbSession.start(usbDev)
            } else {
                if (usbSession.isStreaming) {
                    cancelSyntheticUsbStream()
                    usbSession.stop()
                }
                if (!vm.tabletAdapterEnabled) {
                    vm.tabletGlobalCursorVisible = false
                    vm.tabletSystemPointerHidden = false
                }
            }
            vm.tabletUsbStreaming = usbSession.isStreaming
            vm.tabletStatusRevision++
        } finally {
            syncingSettings = false
        }
    }

    /**
     * 系统 `MotionEvent` 模式下的外接数位板坐标与旋转重映射。
     * 返回 null 表示无需改写或当前不处于系统重映射模式; 返回非 null 时调用方需在使用完毕后 `recycle()`。
     */
    fun remapSystemMotionEventIfNeeded(ev: MotionEvent, decorView: View): MotionEvent? {
        if (syntheticDispatchDepth > 0) return null
        if (!vm.tabletAdapterEnabled || usbSession.isStreaming) {
            if (vm.tabletSystemPointerHidden) vm.tabletSystemPointerHidden = false
            return null
        }
        if (ev.pointerCount <= 0) return null
        if (!TabletDeviceDetector.isExternalTabletEvent(ev, snapshot.inputDeviceId)) return null

        val rotMode = TabletRotationMode.fromPref(vm.tabletRotationMode)
        val scope = TabletMappingScope.fromPref(vm.tabletMappingScope)
        val aspectMode = TabletAspectMode.fromPref(vm.tabletAspectMode)

        val target = resolveTargetRect(decorView, scope) ?: return null
        val snap = snapshot
        val deg = GraphicsTabletMapper.resolveRotationDegrees(rotMode, snap.aspectRatio, target.width, target.height)
        val needGeometryChange = deg != 0 ||
            aspectMode == TabletAspectMode.KEEP_RATIO ||
            (scope == TabletMappingScope.CANVAS_ONLY && vm.currentPage == Page.PAINTING)
        if (!needGeometryChange) {
            if (vm.tabletGlobalCursorVisible) vm.tabletGlobalCursorVisible = false
            if (vm.tabletSystemPointerHidden) vm.tabletSystemPointerHidden = false
            return null
        }
        val nx: Float
        val ny: Float
        if (snap.hasMotionBounds) {
            val rawAxisX = ev.getAxisValue(MotionEvent.AXIS_X, 0)
            val rawAxisY = ev.getAxisValue(MotionEvent.AXIS_Y, 0)
            if (rawAxisX in snap.motionMinX..snap.motionMaxX && rawAxisY in snap.motionMinY..snap.motionMaxY) {
                nx = (rawAxisX - snap.motionMinX) / (snap.motionMaxX - snap.motionMinX)
                ny = (rawAxisY - snap.motionMinY) / (snap.motionMaxY - snap.motionMinY)
            } else {
                nx = (ev.rawX / decorView.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                ny = (ev.rawY / decorView.height.coerceAtLeast(1)).coerceIn(0f, 1f)
            }
        } else {
            nx = (ev.rawX / decorView.width.coerceAtLeast(1)).coerceIn(0f, 1f)
            ny = (ev.rawY / decorView.height.coerceAtLeast(1)).coerceIn(0f, 1f)
        }

        val tiltRad = ev.getAxisValue(MotionEvent.AXIS_TILT, 0)
        val orientRad = ev.getAxisValue(MotionEvent.AXIS_ORIENTATION, 0)
        val tiltDeg = if (tiltRad.isFinite() && tiltRad > 0f) Math.toDegrees(tiltRad.toDouble()).toFloat() else 0f
        val origTiltX = if (tiltDeg > 0f && orientRad.isFinite()) (kotlin.math.sin(orientRad.toDouble()) * tiltDeg).toFloat() else 0f
        val origTiltY = if (tiltDeg > 0f && orientRad.isFinite()) (-kotlin.math.cos(orientRad.toDouble()) * tiltDeg).toFloat() else 0f

        GraphicsTabletMapper.mapNormalized(
            nx = nx,
            ny = ny,
            tiltXDeg = origTiltX,
            tiltYDeg = origTiltY,
            tabletAspectRatio = snap.aspectRatio,
            targetLeft = target.left,
            targetTop = target.top,
            targetWidth = target.width,
            targetHeight = target.height,
            rotationMode = rotMode,
            aspectMode = aspectMode,
            out = mappedOut,
        )

        val outX = mappedOut[0]
        val outY = mappedOut[1]
        val rotTiltX = mappedOut[2]
        val rotTiltY = mappedOut[3]

        val action = ev.actionMasked
        val isExit = action == MotionEvent.ACTION_HOVER_EXIT || action == MotionEvent.ACTION_CANCEL
        if (isExit) {
            vm.tabletGlobalCursorVisible = false
            vm.tabletSystemPointerHidden = false
        } else {
            vm.tabletSystemPointerHidden = true
            if (scope == TabletMappingScope.FULL_WINDOW) {
                val canvasHandlesCursor = isCanvasCursorActiveProvider?.invoke(outX, outY) == true
                vm.tabletGlobalCursorVisible = !canvasHandlesCursor
                vm.tabletGlobalCursorX = outX
                vm.tabletGlobalCursorY = outY
                vm.tabletGlobalCursorEraser = ev.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER
                vm.tabletGlobalCursorPressed = ev.getPressure(0) > 0.01f
                lastMotionRemappedCursorTime = SystemClock.uptimeMillis()
            } else {
                vm.tabletGlobalCursorVisible = false
            }
        }

        val copy = MotionEvent.obtain(ev)
        val dx = outX - ev.x
        val dy = outY - ev.y
        copy.offsetLocation(dx, dy)
        // 如果旋转角不为 0, 通过重构 PointerCoords 确保 tilt/orientation 对齐新方向
        if (deg != 0 && tiltDeg > 0.05f) {
            val newOrient = atan2(rotTiltX.toDouble(), -rotTiltY.toDouble()).toFloat()
            val newTiltRad = Math.toRadians(hypot(rotTiltX, rotTiltY).coerceIn(0f, 60f).toDouble()).toFloat()
            ptrProps[0].id = ev.getPointerId(0)
            ptrProps[0].toolType = ev.getToolType(0)
            ev.getPointerCoords(0, ptrCoords[0])
            ptrCoords[0].x = outX
            ptrCoords[0].y = outY
            ptrCoords[0].setAxisValue(MotionEvent.AXIS_TILT, newTiltRad)
            ptrCoords[0].setAxisValue(MotionEvent.AXIS_ORIENTATION, newOrient)
            copy.recycle()
            return MotionEvent.obtain(
                ev.downTime,
                ev.eventTime,
                ev.action,
                1,
                ptrProps,
                ptrCoords,
                ev.metaState,
                ev.buttonState,
                ev.xPrecision,
                ev.yPrecision,
                ev.deviceId,
                ev.edgeFlags,
                ev.source,
                ev.flags,
            )
        }
        return copy
    }

    private fun handleUsbFrame(frame: MutableTabletHidFrame) {
        val activity = hostActivity ?: return
        if (!activityResumed || !vm.tabletAdapterEnabled) return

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
            targetWidth = target.width,
            targetHeight = target.height,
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
            vm.tabletGlobalCursorVisible = false
            vm.tabletSystemPointerHidden = false
            vm.tabletGlobalCursorPressed = false
            return
        }

        vm.tabletSystemPointerHidden = false
        if (scope == TabletMappingScope.FULL_WINDOW) {
            val canvasHandlesCursor = isCanvasCursorActiveProvider?.invoke(screenX, screenY) == true
            vm.tabletGlobalCursorVisible = !canvasHandlesCursor
            vm.tabletGlobalCursorX = screenX
            vm.tabletGlobalCursorY = screenY
            vm.tabletGlobalCursorEraser = frame.eraser
            vm.tabletGlobalCursorPressed = frame.tipDown
        } else {
            vm.tabletGlobalCursorVisible = false
        }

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
        wasUsbDown = false
        wasUsbInRange = false
        prevPadButton = 0
    }

    private data class TargetRect(val left: Float, val top: Float, val width: Float, val height: Float)

    private fun resolveTargetRect(decorView: View, scope: TabletMappingScope): TargetRect? {
        if (scope == TabletMappingScope.CANVAS_ONLY && vm.currentPage == Page.PAINTING) {
            val provider = canvasBoundsProvider
            if (provider != null && provider(canvasBoundsOut) && canvasBoundsOut[2] > 0 && canvasBoundsOut[3] > 0) {
                return TargetRect(
                    canvasBoundsOut[0].toFloat(),
                    canvasBoundsOut[1].toFloat(),
                    canvasBoundsOut[2].toFloat(),
                    canvasBoundsOut[3].toFloat(),
                )
            }
        }
        val dw = decorView.width.toFloat()
        val dh = decorView.height.toFloat()
        return if (dw > 0f && dh > 0f) TargetRect(0f, 0f, dw, dh) else null
    }
}
