/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

import androidx.annotation.StringRes
import com.reverie.paint.R

enum class StylusBrand {
    OPPO_ONEPLUS,
    HUAWEI_MPENCIL,
    HONOR_MAGIC_PENCIL,
    SAMSUNG_SPEN,
    XIAOMI_STYLUS,
    VIVO_PENCIL,
    LENOVO,
    GENERIC,
}

enum class StylusAction(val actionId: String) {
    TOGGLE_ERASER("toggle_eraser"),
    ERASER_MODE("eraser_mode"),
    UNDO("undo"),
    REDO("redo"),
    COLOR_PICKER("tool_picker"),
    TOGGLE_LAST_TOOL("toggle_last_tool"),
    SHOW_COLOR_PALETTE("tool_color"),
    BRUSH_SIZE_INC("brush_size_inc"),
    BRUSH_SIZE_DEC("brush_size_dec"),
    BRUSH_OPACITY_INC("brush_opacity_inc"),
    BRUSH_OPACITY_DEC("brush_opacity_dec"),
    ZOOM_IN("zoom_in"),
    ZOOM_OUT("zoom_out"),
    FLIP_CANVAS("flip_canvas"),
    ROTATE_CW("rotate_fine_cw"),
    ROTATE_CCW("rotate_fine_ccw"),
    LAYER_PREV("layer_prev"),
    LAYER_NEXT("layer_next"),
    TOGGLE_QUICK_MENU("toggle_quick_menu"),
    TOGGLE_REF_WINDOW("toggle_ref_window"),
    PAN_CANVAS("pan_canvas"),
    NONE("none");

    companion object {
        fun fromActionId(id: String): StylusAction {
            val trimmed = id.trim()
            if (trimmed.equals("none", ignoreCase = true) || trimmed.isEmpty()) {
                return NONE
            }
            return entries.firstOrNull { it.actionId.equals(trimmed, ignoreCase = true) } ?: TOGGLE_ERASER
        }
    }
}

enum class StylusAudioType {
    PENCIL,
    INK_PEN,
    SOFT_TICK;

    companion object {
        fun fromOrdinal(ordinal: Int): StylusAudioType {
            return entries.getOrElse(ordinal) { PENCIL }
        }
    }
}

data class StylusDeviceDetected(
    val brand: StylusBrand,
    val isCurrentDeviceSupported: Boolean,
    val isConnected: Boolean,
    val deviceName: String,
)

enum class OppoPencilModel(
    val maxPressure: Int,
    val hasInPenHaptics: Boolean,
    val hasSlideGesture: Boolean,
    val hasAiPrediction: Boolean,
    @param:StringRes val displayNameRes: Int,
    @param:StringRes val editionNameRes: Int,
    @param:StringRes val descRes: Int,
) {
    STANDARD(
        maxPressure = 4096,
        hasInPenHaptics = false,
        hasSlideGesture = false,
        hasAiPrediction = false,
        displayNameRes = R.string.stylus_oppo_model_standard_name,
        editionNameRes = R.string.stylus_oppo_edition_standard,
        descRes = R.string.stylus_oppo_model_standard_desc,
    ),
    PRO(
        maxPressure = 16384,
        hasInPenHaptics = true,
        hasSlideGesture = true,
        hasAiPrediction = false,
        displayNameRes = R.string.stylus_oppo_model_pro_name,
        editionNameRes = R.string.stylus_oppo_edition_pro,
        descRes = R.string.stylus_oppo_model_pro_desc,
    );

    companion object {
        fun fromKey(key: String): OppoPencilModel {
            return if (key.contains("PRO", ignoreCase = true)) PRO else STANDARD
        }
    }
}

enum class OppoSlideAction(val actionId: String) {
    ADJUST_BRUSH_SIZE("adjust_brush_size"),
    ADJUST_OPACITY("adjust_opacity"),
    ZOOM_CANVAS("zoom_canvas"),
    NONE("none");

    companion object {
        fun fromActionId(id: String): OppoSlideAction {
            return entries.firstOrNull { it.actionId.equals(id, ignoreCase = true) } ?: ADJUST_BRUSH_SIZE
        }
    }
}

enum class HuaweiPencilModel(
    val maxPressure: Int,
    val isNearLink: Boolean,
    val hasDoubleTap: Boolean,
    val hasSqueeze: Boolean = false,
    @param:StringRes val displayNameRes: Int,
    @param:StringRes val editionNameRes: Int,
    @param:StringRes val descRes: Int,
) {
    PRO(
        maxPressure = 16384,
        isNearLink = true,
        hasDoubleTap = true,
        hasSqueeze = true,
        displayNameRes = R.string.stylus_huawei_model_pro_name,
        editionNameRes = R.string.stylus_huawei_edition_pro,
        descRes = R.string.stylus_huawei_model_pro_desc,
    ),
    GEN3_NEARLINK(
        maxPressure = 16384,
        isNearLink = true,
        hasDoubleTap = true,
        hasSqueeze = false,
        displayNameRes = R.string.stylus_huawei_model_gen3,
        editionNameRes = R.string.stylus_huawei_edition_gen3,
        descRes = R.string.stylus_huawei_model_gen3_desc,
    ),
    GEN2(
        maxPressure = 4096,
        isNearLink = false,
        hasDoubleTap = true,
        hasSqueeze = false,
        displayNameRes = R.string.stylus_huawei_model_gen2,
        editionNameRes = R.string.stylus_huawei_edition_gen2,
        descRes = R.string.stylus_huawei_model_gen2_desc,
    ),
    GEN1(
        maxPressure = 4096,
        isNearLink = false,
        hasDoubleTap = false,
        hasSqueeze = false,
        displayNameRes = R.string.stylus_huawei_model_gen1,
        editionNameRes = R.string.stylus_huawei_edition_gen1,
        descRes = R.string.stylus_huawei_model_gen1_desc,
    );

    companion object {
        fun fromKey(key: String): HuaweiPencilModel {
            return when {
                key.contains("PRO", ignoreCase = true) -> PRO
                key.contains("GEN3", ignoreCase = true) || key.contains("NEARLINK", ignoreCase = true) -> GEN3_NEARLINK
                key.contains("GEN1", ignoreCase = true) -> GEN1
                else -> GEN2
            }
        }
    }
}

enum class HonorPencilModel(
    val maxPressure: Int,
    val hasPhysicalButton: Boolean,
    @param:StringRes val displayNameRes: Int,
    @param:StringRes val editionNameRes: Int,
    @param:StringRes val descRes: Int,
) {
    MAGIC_PENCIL_3(
        maxPressure = 4096,
        hasPhysicalButton = false,
        displayNameRes = R.string.stylus_honor_model_gen3,
        editionNameRes = R.string.stylus_honor_edition_gen3,
        descRes = R.string.stylus_honor_model_gen3_desc,
    ),
    MAGIC_PENCIL_2(
        maxPressure = 4096,
        hasPhysicalButton = false,
        displayNameRes = R.string.stylus_honor_model_gen2,
        editionNameRes = R.string.stylus_honor_edition_gen2,
        descRes = R.string.stylus_honor_model_gen2_desc,
    ),
    MAGIC_PEN(
        maxPressure = 4096,
        hasPhysicalButton = true,
        displayNameRes = R.string.stylus_honor_model_pen,
        editionNameRes = R.string.stylus_honor_edition_pen,
        descRes = R.string.stylus_honor_model_pen_desc,
    );

    companion object {
        fun fromKey(key: String): HonorPencilModel {
            return when {
                key.contains("MAGIC_PENCIL_2", ignoreCase = true) || key.contains("GEN2", ignoreCase = true) -> MAGIC_PENCIL_2
                key.contains("MAGIC_PENCIL_3", ignoreCase = true) || key.contains("GEN3", ignoreCase = true) -> MAGIC_PENCIL_3
                key.contains("MAGIC_PEN", ignoreCase = true) || key.contains("FOLD", ignoreCase = true) -> MAGIC_PEN
                else -> MAGIC_PENCIL_3
            }
        }
    }
}

enum class XiaomiPencilModel(
    val maxPressure: Int,
    val hasFocusKey: Boolean,
    val hasDoubleTap: Boolean,
    val hasSlideGesture: Boolean = false,
    val hasSqueezeGesture: Boolean = false,
    val hasPhysicalButtons: Boolean = true,
    @param:StringRes val displayNameRes: Int,
    @param:StringRes val editionNameRes: Int,
    @param:StringRes val descRes: Int,
) {
    FOCUS_PEN_PRO(
        maxPressure = 16384,
        hasFocusKey = false,
        hasDoubleTap = true,
        hasSlideGesture = true,
        hasSqueezeGesture = true,
        hasPhysicalButtons = false,
        displayNameRes = R.string.stylus_xiaomi_focus_pro_model,
        editionNameRes = R.string.stylus_xiaomi_edition_focus_pro,
        descRes = R.string.stylus_xiaomi_model_focus_pro_desc,
    ),
    FOCUS_PEN(
        maxPressure = 8192,
        hasFocusKey = true,
        hasDoubleTap = true,
        hasSlideGesture = false,
        hasSqueezeGesture = false,
        hasPhysicalButtons = true,
        displayNameRes = R.string.stylus_xiaomi_focus_model,
        editionNameRes = R.string.stylus_xiaomi_edition_focus,
        descRes = R.string.stylus_xiaomi_model_focus_desc,
    ),
    SMART_PEN_2(
        maxPressure = 4096,
        hasFocusKey = false,
        hasDoubleTap = true,
        hasSlideGesture = false,
        hasSqueezeGesture = false,
        hasPhysicalButtons = true,
        displayNameRes = R.string.stylus_xiaomi_smart2_model,
        editionNameRes = R.string.stylus_xiaomi_edition_smart2,
        descRes = R.string.stylus_xiaomi_model_smart2_desc,
    ),
    SMART_PEN_1(
        maxPressure = 4096,
        hasFocusKey = false,
        hasDoubleTap = false,
        hasSlideGesture = false,
        hasSqueezeGesture = false,
        hasPhysicalButtons = true,
        displayNameRes = R.string.stylus_xiaomi_smart1_model,
        editionNameRes = R.string.stylus_xiaomi_edition_smart1,
        descRes = R.string.stylus_xiaomi_model_smart1_desc,
    );

    companion object {
        fun fromKey(key: String): XiaomiPencilModel {
            return when {
                key.contains("PRO", ignoreCase = true) -> FOCUS_PEN_PRO
                key.contains("FOCUS", ignoreCase = true) -> FOCUS_PEN
                key.contains("1", ignoreCase = true) || key.contains("GEN1", ignoreCase = true) -> SMART_PEN_1
                else -> SMART_PEN_2
            }
        }
    }
}

/**
 * vivo / iQOO 手写笔能力表 (严格取自官方「手写笔SDK 2.0 接入指南」型号支持矩阵)。
 * 全系型号均支持笔迹预测; 双击切换/书写振动/按键切换按型号区分。
 */
enum class VivoPencilModel(
    val hasDoubleTap: Boolean,
    val hasWritingVibrate: Boolean,
    val hasPhysicalButtons: Boolean,
    @param:StringRes val displayNameRes: Int,
    @param:StringRes val editionNameRes: Int,
    @param:StringRes val descRes: Int,
) {
    VIVO_PENCIL2(
        hasDoubleTap = true,
        hasWritingVibrate = true,
        hasPhysicalButtons = false,
        displayNameRes = R.string.stylus_vivo_model_pencil2_name,
        editionNameRes = R.string.stylus_vivo_edition_pencil2,
        descRes = R.string.stylus_vivo_model_pencil2_desc,
    ),
    VIVO_PENCIL2_NV(
        hasDoubleTap = true,
        hasWritingVibrate = false,
        hasPhysicalButtons = false,
        displayNameRes = R.string.stylus_vivo_model_pencil2_nv_name,
        editionNameRes = R.string.stylus_vivo_edition_pencil2_nv,
        descRes = R.string.stylus_vivo_model_pencil2_nv_desc,
    ),
    VIVO_PENCIL2S(
        hasDoubleTap = true,
        hasWritingVibrate = false,
        hasPhysicalButtons = true,
        displayNameRes = R.string.stylus_vivo_model_pencil2s,
        editionNameRes = R.string.stylus_vivo_edition_pencil2s,
        descRes = R.string.stylus_vivo_model_pencil2s_desc,
    ),
    VIVO_PENCIL3(
        hasDoubleTap = true,
        hasWritingVibrate = true,
        hasPhysicalButtons = false,
        displayNameRes = R.string.stylus_vivo_model_pencil3_name,
        editionNameRes = R.string.stylus_vivo_edition_pencil3,
        descRes = R.string.stylus_vivo_model_pencil3_desc,
    ),
    VIVO_PENCIL1(
        hasDoubleTap = false,
        hasWritingVibrate = false,
        hasPhysicalButtons = true,
        displayNameRes = R.string.stylus_vivo_model_pencil1_name,
        editionNameRes = R.string.stylus_vivo_edition_pencil1,
        descRes = R.string.stylus_vivo_model_pencil1_desc,
    );

    companion object {
        fun fromKey(key: String): VivoPencilModel {
            val k = key.uppercase()
            return when {
                k.contains("NV") -> VIVO_PENCIL2_NV
                k.contains("2S") || k.contains("AIR") -> VIVO_PENCIL2S
                k.contains("PENCIL3") || k.contains("GEN3") -> VIVO_PENCIL3
                k.contains("PENCIL1") || k.contains("GEN1") -> VIVO_PENCIL1
                else -> VIVO_PENCIL2
            }
        }
    }
}
