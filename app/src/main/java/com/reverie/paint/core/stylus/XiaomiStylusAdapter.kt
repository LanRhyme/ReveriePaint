/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.reverie.paint.R
import com.reverie.paint.core.Page
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.BarrelRollState
import com.reverie.paint.model.XiaomiTouchFilmGesture
import com.reverie.paint.model.XiaomiTouchFilmKeys
import com.reverie.paint.core.beginStylusHoldActionId
import com.reverie.paint.core.endStylusHoldActionId
import com.reverie.paint.core.executeStylusActionId
import com.reverie.paint.core.executeXiaomiSlide
import com.reverie.paint.core.isStylusHoldActionId
import com.reverie.paint.core.applyBarrelRoll
import com.reverie.paint.core.clearBarrelRoll
import com.reverie.paint.core.xiaomiPencilModel

internal typealias PenPostureHandler = (MotionEvent) -> Boolean

/**
 * Dedicated Stylus Adapter for Xiaomi Focus Pen and Xiaomi Smart Pen (1st & 2nd Gen).
 * Supports primary (writing) key, secondary (screenshot) key, focus key (Focus Pen),
 * double-click detection, hold-to-erase, and tactile feedback.
 */
class XiaomiStylusAdapter : StylusBrandAdapter {
    override val brand: StylusBrand = StylusBrand.XIAOMI_STYLUS
    override val isSideButtonPressed: Boolean
        get() = isPrimaryCurrentlyDown || isSecondaryCurrentlyDown

    private fun hasTemporaryTool(vm: PaintViewModel, secondary: Boolean): Boolean =
        vm.physicalButtons.brandMapping(brand, secondary).temporaryTool != null

    internal val secondaryHeld: Boolean get() = isSecondaryCurrentlyDown
    private var primaryKeyDown = false
    private var secondaryKeyDown = false

    companion object {
        private const val DOUBLE_CLICK_TIMEOUT_MS = 320L
        private const val MIN_CLICK_INTERVAL_MS = 60L
        private const val LONG_PRESS_TIMEOUT_MS = 500L
        private const val KEY_FOCUS_KEYCODE_1 = 310
        private const val KEY_FOCUS_KEYCODE_2 = KeyEvent.KEYCODE_F1
        private const val KEY_FOCUS_KEYCODE_3 = KeyEvent.KEYCODE_DPAD_CENTER
        private const val KEY_FOCUS_KEYCODE_4 = KeyEvent.KEYCODE_ENTER
        private const val KEY_FOCUS_KEYCODE_5 = KeyEvent.KEYCODE_VOLUME_DOWN
        private const val KEY_FOCUS_KEYCODE_6 = KeyEvent.KEYCODE_VOLUME_UP
    }

    private var isSupportedXiaomiDevice: Boolean = run {
        val m = Build.MANUFACTURER.lowercase()
        val b = Build.BRAND.lowercase()
        m.contains("xiaomi") || b.contains("xiaomi") || b.contains("redmi") || m.contains("redmi")
    }

    private val handler = Handler(Looper.getMainLooper())
    private var currentContext: Context? = null

    // Primary button tracking
    private var lastPrimaryDownTime: Long = 0L
    private var lastPrimaryReleaseTime: Long = 0L
    private var isPrimaryCurrentlyDown: Boolean = false
    private var primaryClickCount: Int = 0
    private var strokeHappenedSincePrimaryPress: Boolean = false
    private var pendingPrimarySingleClickRunnable: Runnable? = null

    // Secondary button tracking
    private var lastSecondaryDownTime: Long = 0L
    private var lastSecondaryReleaseTime: Long = 0L
    private var isSecondaryCurrentlyDown: Boolean = false
    private var strokeHappenedSinceSecondaryPress: Boolean = false

    private var currentVm: PaintViewModel? = null
    private var activityResumed = false
    private var touchFilmService: XiaomiTouchFilmService? = null
    internal var onPostureHandlerChanged: ((PenPostureHandler?) -> Unit)? = null
    private val touchFilmKeys = XiaomiTouchFilmKeys()
    private var touchFilmEnabled = false
    private var lastPostureHoverDeviceId = Int.MIN_VALUE
    private var postureApplyScheduled = false
    private val applyPendingPosture = Runnable {
        postureApplyScheduled = false
        val vm = currentVm ?: return@Runnable
        if (vm.currentPage == Page.PAINTING) vm.barrelRoll?.let { applyLatestPosture(vm, it) }
    }

    override fun register(context: Context, vm: PaintViewModel, feedbackManager: StylusFeedbackManager) {
        currentVm = vm
        currentContext = context.applicationContext
    }

    override fun onActivityResume(activity: android.app.Activity) {
        activityResumed = true
        currentContext = activity.applicationContext
        currentVm?.let { syncTouchFilmState(it) }
    }

    override fun onActivityPause(activity: android.app.Activity) {
        resetButtons()
        activityResumed = false
        stopTouchFilm()
    }

    override fun onWindowFocusChanged(activity: android.app.Activity, hasFocus: Boolean) {
        if (!hasFocus) resetButtons()
    }

    private fun resetButtons() {
        primaryKeyDown = false
        secondaryKeyDown = false
        isPrimaryCurrentlyDown = false
        isSecondaryCurrentlyDown = false
        pendingPrimarySingleClickRunnable?.let { handler.removeCallbacks(it) }
        pendingPrimarySingleClickRunnable = null
        primaryClickCount = 0
    }

    override fun unregister(context: Context) {
        release()
        currentVm = null
        currentContext = null
    }

    override fun syncSettings(vm: PaintViewModel, feedbackManager: StylusFeedbackManager) {
        currentVm = vm
        syncTouchFilmState(vm)
    }

    override fun detect(context: Context, vm: PaintViewModel): StylusDeviceDetected? {
        val manufacturer = Build.MANUFACTURER.lowercase()
        val brandName = Build.BRAND.lowercase()
        val isXiaomiDevice = manufacturer.contains("xiaomi") || brandName.contains("xiaomi") || brandName.contains("redmi")
        isSupportedXiaomiDevice = isXiaomiDevice

        var xiaomiStylusConnected = false
        var detectedPenName = context.getString(R.string.stylus_xiaomi_pen_smart)
        try {
            val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
            if (inputManager != null) {
                for (id in inputManager.inputDeviceIds) {
                    val dev = inputManager.getInputDevice(id) ?: continue
                    val sources = dev.sources
                    val hasStylusSource = (sources and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS ||
                            (sources and InputDevice.SOURCE_BLUETOOTH_STYLUS) == InputDevice.SOURCE_BLUETOOTH_STYLUS
                    val name = dev.name.lowercase()

                    if (hasStylusSource || name.contains("pen") || name.contains("stylus")) {
                        if (name.contains("xiaomi") || name.contains("mi pen") || name.contains("smart pen") || name.contains("focus")) {
                            xiaomiStylusConnected = true
                            if (name.contains("focus pro") || name.contains("focus pen pro") || name.contains("stylus pro")) {
                                detectedPenName = context.getString(R.string.stylus_xiaomi_pen_focus_pro)
                            } else if (name.contains("focus")) {
                                detectedPenName = context.getString(R.string.stylus_xiaomi_pen_focus)
                            }
                            break
                        }
                    }
                }
            }
        } catch (_: Throwable) {}

        return StylusDeviceDetected(
            brand = StylusBrand.XIAOMI_STYLUS,
            isCurrentDeviceSupported = isXiaomiDevice,
            isConnected = xiaomiStylusConnected || isXiaomiDevice,
            deviceName = if (isXiaomiDevice) "$detectedPenName (${Build.MODEL})" else detectedPenName,
        )
    }

    fun detectModel(context: Context): XiaomiPencilModel {
        try {
            val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
            if (inputManager != null) {
                for (id in inputManager.inputDeviceIds) {
                    val dev = inputManager.getInputDevice(id) ?: continue
                    val name = dev.name.lowercase()
                    if (name.contains("focus pro") || name.contains("focus pen pro") || name.contains("stylus pro")) {
                        return XiaomiPencilModel.FOCUS_PEN_PRO
                    }
                    if (name.contains("focus")) {
                        return XiaomiPencilModel.FOCUS_PEN
                    }
                    if (name.contains("smart pen 2") || name.contains("smartpen2")) {
                        return XiaomiPencilModel.SMART_PEN_2
                    }
                    if (name.contains("smart pen 1") || name.contains("smartpen1")) {
                        return XiaomiPencilModel.SMART_PEN_1
                    }
                }
            }
        } catch (_: Throwable) {}

        val model = Build.MODEL.lowercase()
        return when {
            model.contains("pad 8") -> XiaomiPencilModel.FOCUS_PEN_PRO
            model.contains("pad 6s") || model.contains("pad 7") -> XiaomiPencilModel.FOCUS_PEN
            model.contains("pad 6") -> XiaomiPencilModel.SMART_PEN_2
            model.contains("pad 5") -> XiaomiPencilModel.SMART_PEN_1
            else -> XiaomiPencilModel.SMART_PEN_2
        }
    }

    private fun syncTouchFilmState(vm: PaintViewModel) {
        touchFilmEnabled = isSupportedXiaomiDevice && !vm.xiaomiPencilModel.hasPhysicalButtons
        if (!activityResumed || !touchFilmEnabled) {
            stopTouchFilm()
            return
        }
        val context = currentContext ?: return
        val service = touchFilmService ?: XiaomiTouchFilmService(context, ::updatePostureHandler)
            .also { touchFilmService = it }
        val enablePosture = vm.xiaomiPencilModelMode == "FOCUS_PEN_PRO" || hasIdentifiablePro(context)
        service.start(enablePosture)
    }

    private fun hasIdentifiablePro(context: Context): Boolean = runCatching {
        val inputManager = context.getSystemService(InputManager::class.java) ?: return false
        inputManager.inputDeviceIds.any { id ->
            val name = inputManager.getInputDevice(id)?.name?.lowercase() ?: return@any false
            name.contains("focus pen pro") || name.contains("focus pro") || name.contains("焦点触控笔 pro") ||
                (name.contains("stylus pro") && (name.contains("xiaomi") || name.contains("redmi")))
        }
    }.getOrDefault(false)

    private fun stopTouchFilm() {
        touchFilmService?.stop()
        touchFilmKeys.reset()
    }

    /** 在 Activity 的两个输入分发入口优先处理姿态事件，避免把它当作绘画输入。 */
    private fun onPostureEvent(event: MotionEvent): Boolean {
        val vm = currentVm ?: return false
        if (vm.currentPage != Page.PAINTING) return false
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_MOVE && event.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
            val roll = vm.barrelRoll ?: return false
            if (event.pointerCount == 0) return false
            val device = event.device
            if (event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
                device?.supportsSource(InputDevice.SOURCE_GAMEPAD) == true ||
                (device != null && !device.isVirtual && device.supportsSource(InputDevice.SOURCE_JOYSTICK) &&
                    !device.supportsSource(InputDevice.SOURCE_STYLUS))
            ) return false
            val axis = MotionEvent.AXIS_LTRIGGER
            val turns = event.getAxisValue(axis)
            if (turns < -0.5f || turns > 0.5f || !turns.isFinite()) return false
            for (h in 0 until event.historySize) {
                roll.record(event.getHistoricalAxisValue(axis, 0, h), event.getHistoricalEventTime(h))
            }
            roll.record(turns, event.eventTime)
            applyLatestPosture(vm, roll)
            return true
        }
        if (action == MotionEvent.ACTION_HOVER_EXIT) lastPostureHoverDeviceId = Int.MIN_VALUE
        val checkInput = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_HOVER_ENTER ||
            (action == MotionEvent.ACTION_HOVER_MOVE && lastPostureHoverDeviceId != event.deviceId)
        if (checkInput && event.pointerCount > 0) {
            lastPostureHoverDeviceId = event.deviceId
            val isPen = event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS
            if (!isPen || vm.barrelRoll?.inputDeviceId != event.deviceId) {
                vm.clearBarrelRoll()
                val device = if (isPen) runCatching { event.device }.getOrNull() else null
                if (device != null && device.getMotionRange(MotionEvent.AXIS_RZ) == null &&
                    !(Build.VERSION.SDK_INT >= 29 && device.isExternal)
                ) {
                    vm.barrelRoll = BarrelRollState(event.deviceId)
                }
            }
        }
        return false
    }

    private fun applyLatestPosture(vm: PaintViewModel, roll: BarrelRollState) {
        if (roll.applyPending(SystemClock.uptimeMillis())) {
            vm.applyBarrelRoll(roll.appliedDegrees)
        } else if (roll.hasPendingChange && !postureApplyScheduled) {
            postureApplyScheduled = true
            handler.postAtTime(applyPendingPosture, roll.nextApplyTime)
        }
    }

    private fun updatePostureHandler(ready: Boolean) {
        if (ready && activityResumed) {
            onPostureHandlerChanged?.invoke(::onPostureEvent)
            return
        }
        onPostureHandlerChanged?.invoke(null)
        lastPostureHoverDeviceId = Int.MIN_VALUE
        handler.removeCallbacks(applyPendingPosture)
        postureApplyScheduled = false
        currentVm?.clearBarrelRoll()
    }

    /** 在通用侧键过滤之前处理 Pro 手势键码，真实键盘与手柄仍然透传。 */
    fun onTouchFilmKeyEvent(event: KeyEvent, vm: PaintViewModel, fm: StylusFeedbackManager): Boolean {
        if (!touchFilmEnabled || !activityResumed) return false
        if (XiaomiTouchFilmGesture.fromKeyCode(event.keyCode) == null) return false
        if (event.device?.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) return false
        if (event.isFromSource(InputDevice.SOURCE_GAMEPAD) || event.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
            return false
        }
        if (event.action == KeyEvent.ACTION_UP || event.isCanceled) {
            touchFilmKeys.onUp(event.keyCode)
            return vm.currentPage == Page.PAINTING && !vm.isTextInputActive && !vm.isShortcutRecordingActive
        }
        if (vm.currentPage != Page.PAINTING || vm.isTextInputActive || vm.isShortcutRecordingActive) return false
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val gesture = touchFilmKeys.onDown(event.keyCode, event.repeatCount) ?: return true
        android.util.Log.d("ReverieXiaomiTouchFilm", "Received gesture=$gesture")
        when (gesture) {
            XiaomiTouchFilmGesture.SLIDE_UP -> vm.executeXiaomiSlide(up = true)
            XiaomiTouchFilmGesture.SLIDE_DOWN -> vm.executeXiaomiSlide(up = false)
            else -> {
                val actionId = if (gesture == XiaomiTouchFilmGesture.SQUEEZE) {
                    vm.xiaomiSqueezeAction
                } else {
                    vm.xiaomiDoubleTapAction
                }
                if (vm.executeStylusActionId(actionId, source = "xiaomi_touch_film")) {
                    fm.triggerActionConfirmation()
                }
            }
        }
        return true
    }

    override fun onStylusKeyEvent(
        event: KeyEvent,
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ): Boolean {
        if (!isSupportedXiaomiDevice) return false

        // Pro 的触控事件在通用侧键过滤之前独立处理，不参与实体按键点击计数。
        if (!vm.xiaomiPencilModel.hasPhysicalButtons) return false

        val keyCode = event.keyCode
        val now = SystemClock.uptimeMillis()

        // 1. Focus button (Focus Pen only)
        if (keyCode == KeyEvent.KEYCODE_STYLUS_BUTTON_TERTIARY ||
            keyCode == KeyEvent.KEYCODE_BUTTON_3 ||
            keyCode == KEY_FOCUS_KEYCODE_1 ||
            keyCode == KEY_FOCUS_KEYCODE_2 ||
            keyCode == KEY_FOCUS_KEYCODE_3 ||
            keyCode == KEY_FOCUS_KEYCODE_4 ||
            keyCode == KEY_FOCUS_KEYCODE_5 ||
            keyCode == KEY_FOCUS_KEYCODE_6 ||
            keyCode == KeyEvent.KEYCODE_CAMERA ||
            keyCode == KeyEvent.KEYCODE_BUTTON_C ||
            keyCode == KeyEvent.KEYCODE_BUTTON_Z ||
            keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        ) {
            val actionId = vm.xiaomiFocusButtonAction
            if (actionId.equals("none", ignoreCase = true)) {
                return false
            }
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0 && vm.isStylusHoldActionId(actionId)) {
                    vm.beginStylusHoldActionId(actionId, "stylus:xiaomi_focus")
                }
                return true
            } else if (event.action == KeyEvent.ACTION_UP) {
                if (vm.endStylusHoldActionId("stylus:xiaomi_focus")) {
                    return true
                }
                if (vm.executeStylusActionId(actionId, source = "xiaomi_focus")) {
                    feedbackManager.triggerActionConfirmation()
                    return true
                }
                return false
            }
            return true
        }

        // 2. Primary button (Writing key / 主键 / 书写键 / 靠近笔尖下侧键: KEYCODE_PAGE_DOWN / 309)
        if (keyCode == KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY ||
            keyCode == KeyEvent.KEYCODE_BUTTON_1 ||
            keyCode == 309 ||
            keyCode == KeyEvent.KEYCODE_PAGE_DOWN ||
            keyCode == KeyEvent.KEYCODE_DPAD_DOWN
        ) {
            val singleActionId = vm.xiaomiPrimaryButtonAction
            val doubleActionId = vm.xiaomiDoubleTapAction
            val hasDoubleTap = vm.xiaomiPencilModel.hasDoubleTap && !doubleActionId.equals("none", ignoreCase = true)
            val hasHold = hasTemporaryTool(vm, secondary = false)

            // 若既不需要按住擦除，也未配置主键单击和双击，且当前不在擦除状态，不拦截事件，透传至应用快捷键系统
            if (!hasHold && !hasDoubleTap && !isPrimaryCurrentlyDown &&
                singleActionId.equals("none", ignoreCase = true)
            ) {
                return false
            }

            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) {
                    if (now - lastPrimaryReleaseTime < MIN_CLICK_INTERVAL_MS) {
                        return true
                    }
                    primaryKeyDown = true
                    isPrimaryCurrentlyDown = true
                    lastPrimaryDownTime = now
                    strokeHappenedSincePrimaryPress = false
                    if (vm.isStylusHoldActionId(singleActionId)) {
                        vm.beginStylusHoldActionId(singleActionId, "stylus:xiaomi_primary")
                    }
                }
                return true
            } else if (event.action == KeyEvent.ACTION_UP) {
                primaryKeyDown = false
                val pressDuration = now - lastPrimaryDownTime
                if (vm.endStylusHoldActionId("stylus:xiaomi_primary")) {
                    isPrimaryCurrentlyDown = false
                    lastPrimaryReleaseTime = now
                    strokeHappenedSincePrimaryPress = false
                    return true
                }
                if (now - lastPrimaryReleaseTime < MIN_CLICK_INTERVAL_MS) {
                    isPrimaryCurrentlyDown = false
                    return true
                }
                isPrimaryCurrentlyDown = false
                lastPrimaryReleaseTime = now

                // 按住书写键画过笔画或长按超过阈值: 抑制单击动作
                if (pressDuration > LONG_PRESS_TIMEOUT_MS ||
                    (strokeHappenedSincePrimaryPress && hasTemporaryTool(vm, secondary = false))
                ) {
                    strokeHappenedSincePrimaryPress = false
                    pendingPrimarySingleClickRunnable?.let { handler.removeCallbacks(it) }
                    pendingPrimarySingleClickRunnable = null
                    primaryClickCount = 0
                    return true
                }
                strokeHappenedSincePrimaryPress = false

                return dispatchPrimaryClick(now, vm, feedbackManager)
            }
            return true
        }

        // 3. Secondary button (Screenshot key / 副键 / 截图键 / 靠上侧键: KEYCODE_PAGE_UP / 308)
        if (keyCode == KeyEvent.KEYCODE_STYLUS_BUTTON_SECONDARY ||
            keyCode == KeyEvent.KEYCODE_BUTTON_2 ||
            keyCode == 308 ||
            keyCode == KeyEvent.KEYCODE_PAGE_UP ||
            keyCode == KeyEvent.KEYCODE_DPAD_UP
        ) {
            val actionId = vm.xiaomiSecondaryButtonAction
            val hasHold = hasTemporaryTool(vm, secondary = true)

            // 若既不需要按住擦除，也未配置副键动作，且当前不在擦除状态，不拦截事件，透传至应用快捷键系统
            if (!hasHold && actionId.equals("none", ignoreCase = true) && !isSecondaryCurrentlyDown) {
                return false
            }

            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) {
                    if (now - lastSecondaryReleaseTime < MIN_CLICK_INTERVAL_MS) {
                        return true
                    }
                    secondaryKeyDown = true
                    isSecondaryCurrentlyDown = true
                    lastSecondaryDownTime = now
                    strokeHappenedSinceSecondaryPress = false
                    if (vm.isStylusHoldActionId(actionId)) {
                        vm.beginStylusHoldActionId(actionId, "stylus:xiaomi_secondary")
                    }
                }
                return true
            } else if (event.action == KeyEvent.ACTION_UP) {
                secondaryKeyDown = false
                val pressDuration = now - lastSecondaryDownTime
                if (vm.endStylusHoldActionId("stylus:xiaomi_secondary")) {
                    isSecondaryCurrentlyDown = false
                    lastSecondaryReleaseTime = now
                    strokeHappenedSinceSecondaryPress = false
                    return true
                }
                if (now - lastSecondaryReleaseTime < MIN_CLICK_INTERVAL_MS) {
                    isSecondaryCurrentlyDown = false
                    return true
                }
                isSecondaryCurrentlyDown = false
                lastSecondaryReleaseTime = now

                // 按住副键画过笔画或长按超过阈值: 抑制单击动作
                if (pressDuration > LONG_PRESS_TIMEOUT_MS ||
                    (strokeHappenedSinceSecondaryPress && hasTemporaryTool(vm, secondary = true))
                ) {
                    strokeHappenedSinceSecondaryPress = false
                    return true
                }
                strokeHappenedSinceSecondaryPress = false

                if (!actionId.equals("none", ignoreCase = true)) {
                    if (vm.executeStylusActionId(actionId, source = "xiaomi_secondary")) {
                        feedbackManager.triggerActionConfirmation()
                        return true
                    }
                }
                return false
            }
            return true
        }

        return false
    }

    override fun onStylusMotionEvent(
        event: MotionEvent,
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ): Boolean {
        if (!isSupportedXiaomiDevice) return false
        val buttonState = event.buttonState
        val isPrimaryBtnDown = primaryKeyDown || (buttonState and MotionEvent.BUTTON_PRIMARY) != 0 ||
                (buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        val isSecondaryBtnDown = secondaryKeyDown || (buttonState and MotionEvent.BUTTON_SECONDARY) != 0 ||
                (buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0

        val now = SystemClock.uptimeMillis()

        // 1. Primary button tracking (Writing key)
        if (isPrimaryBtnDown && !isPrimaryCurrentlyDown) {
            if (now - lastPrimaryReleaseTime >= MIN_CLICK_INTERVAL_MS) {
                isPrimaryCurrentlyDown = true
                lastPrimaryDownTime = now
                strokeHappenedSincePrimaryPress = false
                if (vm.isStylusHoldActionId(vm.xiaomiPrimaryButtonAction)) {
                    vm.beginStylusHoldActionId(vm.xiaomiPrimaryButtonAction, "stylus:xiaomi_primary")
                }
            }
        } else if (isPrimaryBtnDown && isPrimaryCurrentlyDown) {
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                strokeHappenedSincePrimaryPress = true
            }
        } else if (!isPrimaryBtnDown && isPrimaryCurrentlyDown) {
            val pressDuration = now - lastPrimaryDownTime
            isPrimaryCurrentlyDown = false
            if (vm.endStylusHoldActionId("stylus:xiaomi_primary")) {
                lastPrimaryReleaseTime = now
                strokeHappenedSincePrimaryPress = false
            } else if (now - lastPrimaryReleaseTime >= MIN_CLICK_INTERVAL_MS) {
                lastPrimaryReleaseTime = now
                if (pressDuration > LONG_PRESS_TIMEOUT_MS ||
                    (strokeHappenedSincePrimaryPress && hasTemporaryTool(vm, secondary = false))
                ) {
                    strokeHappenedSincePrimaryPress = false
                    pendingPrimarySingleClickRunnable?.let { handler.removeCallbacks(it) }
                    pendingPrimarySingleClickRunnable = null
                    primaryClickCount = 0
                } else {
                    strokeHappenedSincePrimaryPress = false
                    dispatchPrimaryClick(now, vm, feedbackManager)
                }
            }
        }

        // 2. Secondary button tracking (Screenshot key)
        if (isSecondaryBtnDown && !isSecondaryCurrentlyDown) {
            if (now - lastSecondaryReleaseTime >= MIN_CLICK_INTERVAL_MS) {
                isSecondaryCurrentlyDown = true
                lastSecondaryDownTime = now
                strokeHappenedSinceSecondaryPress = false
                if (vm.isStylusHoldActionId(vm.xiaomiSecondaryButtonAction)) {
                    vm.beginStylusHoldActionId(vm.xiaomiSecondaryButtonAction, "stylus:xiaomi_secondary")
                }
            }
        } else if (isSecondaryBtnDown && isSecondaryCurrentlyDown) {
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                strokeHappenedSinceSecondaryPress = true
            }
        } else if (!isSecondaryBtnDown && isSecondaryCurrentlyDown) {
            val pressDuration = now - lastSecondaryDownTime
            isSecondaryCurrentlyDown = false
            if (vm.endStylusHoldActionId("stylus:xiaomi_secondary")) {
                lastSecondaryReleaseTime = now
                strokeHappenedSinceSecondaryPress = false
            } else if (now - lastSecondaryReleaseTime >= MIN_CLICK_INTERVAL_MS) {
                lastSecondaryReleaseTime = now
                if (pressDuration > LONG_PRESS_TIMEOUT_MS ||
                    (strokeHappenedSinceSecondaryPress && hasTemporaryTool(vm, secondary = true))
                ) {
                    strokeHappenedSinceSecondaryPress = false
                } else {
                    strokeHappenedSinceSecondaryPress = false
                    val actionId = vm.xiaomiSecondaryButtonAction
                    if (!actionId.equals("none", ignoreCase = true)) {
                        if (vm.executeStylusActionId(actionId, source = "xiaomi_secondary")) {
                            feedbackManager.triggerActionConfirmation()
                        }
                    }
                }
            }
        }

        // 3. Mark stroke happened if button is down while drawing
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            if (isPrimaryCurrentlyDown) strokeHappenedSincePrimaryPress = true
            if (isSecondaryCurrentlyDown) strokeHappenedSinceSecondaryPress = true
        }

        return false
    }

    private fun dispatchPrimaryClick(
        now: Long,
        vm: PaintViewModel,
        feedbackManager: StylusFeedbackManager,
    ): Boolean {
        val singleActionId = vm.xiaomiPrimaryButtonAction
        val doubleActionId = vm.xiaomiDoubleTapAction
        val hasDoubleTap = vm.xiaomiPencilModel.hasDoubleTap && !doubleActionId.equals("none", ignoreCase = true)

        if (!hasDoubleTap) {
            if (!singleActionId.equals("none", ignoreCase = true)) {
                if (vm.executeStylusActionId(singleActionId, source = "xiaomi_primary")) {
                    feedbackManager.triggerActionConfirmation()
                    return true
                }
            }
            return false
        }

        primaryClickCount++
        if (primaryClickCount == 1) {
            val singleRunnable = Runnable {
                primaryClickCount = 0
                if (!singleActionId.equals("none", ignoreCase = true)) {
                    if (vm.executeStylusActionId(singleActionId, source = "xiaomi_primary")) {
                        feedbackManager.triggerActionConfirmation()
                    }
                }
            }
            pendingPrimarySingleClickRunnable = singleRunnable
            handler.postDelayed(singleRunnable, DOUBLE_CLICK_TIMEOUT_MS)
            return true
        } else if (primaryClickCount >= 2) {
            pendingPrimarySingleClickRunnable?.let { handler.removeCallbacks(it) }
            pendingPrimarySingleClickRunnable = null
            primaryClickCount = 0
            if (vm.executeStylusActionId(doubleActionId, source = "xiaomi_double_tap")) {
                feedbackManager.triggerActionConfirmation()
                return true
            }
        }
        return false
    }

    override fun onStylusHoverExited(vm: PaintViewModel, feedbackManager: StylusFeedbackManager) {
        // 离开悬停区域时仅冲销按键状态与挂起的双击任务，绝不派发单击动作，避免悬停移出时误触发动作
        if (isPrimaryCurrentlyDown && !primaryKeyDown) {
            isPrimaryCurrentlyDown = false
            vm.endStylusHoldActionId("stylus:xiaomi_primary")
            pendingPrimarySingleClickRunnable?.let { handler.removeCallbacks(it) }
            pendingPrimarySingleClickRunnable = null
            primaryClickCount = 0
        }
        if (isSecondaryCurrentlyDown && !secondaryKeyDown) {
            isSecondaryCurrentlyDown = false
            vm.endStylusHoldActionId("stylus:xiaomi_secondary")
        }
        strokeHappenedSincePrimaryPress = false
        strokeHappenedSinceSecondaryPress = false
    }

    override fun release() {
        resetButtons()
        activityResumed = false
        stopTouchFilm()
        onPostureHandlerChanged = null
        touchFilmService = null
    }
}
