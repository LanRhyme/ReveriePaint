/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** 备份分类使用真实偏好键；品牌设置并不使用旧的 stylus_ 前缀。 */
object BackupPreferenceKeys {
    private val stylusKeys = setOf(
        "penOnlyMode", "penModeSingleFingerPanEnabled", "penModeStylusEyedropperEnabled",
        "pressureCurvePreset", "pressureControlPoints", "pressure_curve", "pressureSmoothing",
        "speedSimulatedPressureEnabled", "speedPressureInfluence", "speedPressureFingerOnly",
        "stylusHapticsEnabled", "stylusHapticsIntensity",
        "stylusAudioEnabled", "stylusAudioVolume", "stylusAudioType",
        "stylusStrokePredictionEnabled", "stylusFrontBufferPreviewEnabled",
        // 笔尖落点校准 (设备/笔个体固定偏差); 同机备份恢复应保留, 换机恢复用户可一键复位
        "stylusTipOffsetX", "stylusTipOffsetY",
        "frontBufferPredictionEnabled", "stylusPredictionLastAlgorithm",
        "oppoPencilModelMode", "oppoDoubleTapAction", "oppoSlideAction",
        "oppoSlideSensitivity", "oppoInPenHapticsEnabled",
        "samsungSideButtonErase", "samsungSingleClickAction",
        "samsungDoubleClickAction", "samsungLongPressAction",
        "spenAirSwipeLeftAction", "spenAirSwipeRightAction",
        "spenAirSwipeUpAction", "spenAirSwipeDownAction",
        "spenAirCircleCwAction", "spenAirCircleCcwAction",
        "huaweiPencilModelMode", "huaweiDoubleTapAction", "huaweiSqueezeAction",
        "huaweiSingleClickAction", "huaweiLongPressAction", "huaweiSideButtonErase", "huaweiHapticsEnabled",
        "honorPencilModelMode", "honorDoubleTapAction", "honorSingleClickAction",
        "honorSideButtonErase", "honorHapticsEnabled",
        "xiaomiPencilModelMode", "xiaomiPrimaryButtonAction", "xiaomiSecondaryButtonAction",
        "xiaomiFocusButtonAction", "xiaomiDoubleTapAction", "xiaomiSideButtonErase",
        "xiaomiSqueezeAction", "xiaomiSlideAction", "xiaomiSlideSensitivity",
        "xiaomiInPenHapticsEnabled", // 旧版 Pro 微震选项，保留旧数据的备份分类。
        "vivoPencilModelMode", "vivoDoubleTapAction", "vivoPrimaryClickAction", "vivoSecondaryClickAction",
        "vivoSideButtonErase", "vivoWritingVibrateEnabled",
        "lenovo_zui_haptics_enabled",
        "genericStylusEnabled", "genericPrimaryButtonAction", "genericSecondaryButtonAction",
        "genericTertiaryButtonAction", "genericDoubleTapAction", "genericLongPressAction",
        "genericSideButtonErase", "genericHapticsEnabled", "physical_button_mappings",
        "tabletAdapterEnabled", "tabletDriverMode", "tabletRotationMode",
        "tabletMappingScope", "tabletAspectMode", "tabletAntiTouchBypassEnabled",
    )

    /** 仅属于单台设备物理屏幕/笔尖偏差的本地校准键，WebDAV 跨设备同步时不覆写。 */
    private val deviceLocalCalibrationKeys = setOf(
        "stylusTipOffsetX",
        "stylusTipOffsetY",
    )

    // 保留旧备份的命名；不要按整个品牌前缀匹配，免得把未来无关配置也带入此模块。
    fun isStylus(key: String): Boolean = key in stylusKeys || key.startsWith("stylus_")

    fun isShortcutOrStylus(key: String): Boolean = key == "shortcut_bindings" || isStylus(key)

    fun isDeviceLocalCalibration(key: String): Boolean = key in deviceLocalCalibrationKeys
}
