/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostStylusButtons.kt - 笔键/笔身手势映射 (stylus.setButton)
 *
 * 每个品牌每个槽位都只转发到 PaintViewModel 既有 update* 入口 (与各品牌配置弹窗同一条路径),
 * 不自拼 prefs 键、不直接碰驱动。写操作统一在主线程落地 (见 applyStylusWrite)。
 *
 * 刻意不暴露:
 * - 笔型声明 (*PencilModelMode) 与通用协议总开关 (genericStylusEnabled): 会让驱动按错误硬件能力
 *   走厂商 SDK 分支 / 在绘画会话中途激活适配器
 * - 三星隔空手势 (SpenAirActions): 走独立的 updateSpenAirBinding 通道, 与笔键映射不是同一套
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.stylus.OppoSlideAction
import com.reverie.paint.core.stylus.StylusAction
import com.reverie.paint.core.updateGenericDoubleTapAction
import com.reverie.paint.core.updateGenericHapticsEnabled
import com.reverie.paint.core.updateGenericLongPressAction
import com.reverie.paint.core.updateGenericPrimaryButtonAction
import com.reverie.paint.core.updateGenericSecondaryButtonAction
import com.reverie.paint.core.updateGenericSideButtonErase
import com.reverie.paint.core.updateGenericTertiaryButtonAction
import com.reverie.paint.core.updateHonorDoubleTapAction
import com.reverie.paint.core.updateHonorHapticsEnabled
import com.reverie.paint.core.updateHonorSideButtonErase
import com.reverie.paint.core.updateHonorSingleClickAction
import com.reverie.paint.core.updateHuaweiDoubleTapAction
import com.reverie.paint.core.updateHuaweiHapticsEnabled
import com.reverie.paint.core.updateHuaweiLongPressAction
import com.reverie.paint.core.updateHuaweiSideButtonErase
import com.reverie.paint.core.updateHuaweiSingleClickAction
import com.reverie.paint.core.updateHuaweiSqueezeAction
import com.reverie.paint.core.updateOppoDoubleTapAction
import com.reverie.paint.core.updateOppoInPenHapticsEnabled
import com.reverie.paint.core.updateOppoSlideAction
import com.reverie.paint.core.updateOppoSlideSensitivity
import com.reverie.paint.core.updateSamsungDoubleClickAction
import com.reverie.paint.core.updateSamsungLongPressAction
import com.reverie.paint.core.updateSamsungSideButtonErase
import com.reverie.paint.core.updateSamsungSingleClickAction
import com.reverie.paint.core.updateVivoDoubleTapAction
import com.reverie.paint.core.updateVivoPrimaryClickAction
import com.reverie.paint.core.updateVivoSecondaryClickAction
import com.reverie.paint.core.updateVivoSideButtonErase
import com.reverie.paint.core.updateVivoWritingVibrateEnabled
import com.reverie.paint.core.updateXiaomiDoubleTapAction
import com.reverie.paint.core.updateXiaomiFocusButtonAction
import com.reverie.paint.core.updateXiaomiPrimaryButtonAction
import com.reverie.paint.core.updateXiaomiSecondaryButtonAction
import com.reverie.paint.core.updateXiaomiSideButtonErase
import com.reverie.paint.core.updateXiaomiSlideAction
import com.reverie.paint.core.updateXiaomiSlideSensitivity
import com.reverie.paint.core.updateXiaomiSqueezeAction
import org.json.JSONObject

/** 笔键动作白名单 (StylusAction 全集, 与设置页下拉一致) */
internal val STYLUS_ACTION_IDS: List<String> = StylusAction.entries.map { it.actionId }

/** 笔身滑动动作白名单 (OppoSlideAction 全集; 小米滑动复用同一套 executeStylusSlide) */
internal val STYLUS_SLIDE_ACTION_IDS: List<String> = OppoSlideAction.entries.map { it.actionId }

/** 滑动灵敏度白名单 */
internal val STYLUS_SLIDE_SENSITIVITIES: List<String> = listOf("low", "normal", "high")

private enum class ButtonSlotKind { ACTION, SLIDE_ACTION, SENSITIVITY, FLAG }

/** 单个槽位: 只带"往 VM 哪个既有入口写"的闭包, 校验按 kind 分派 */
private class ButtonSlot(val kind: ButtonSlotKind, val write: (Any) -> Unit)

private fun actionSlot(setter: (String) -> Unit) = ButtonSlot(ButtonSlotKind.ACTION) { setter(it as String) }

private fun slideSlot(setter: (String) -> Unit) = ButtonSlot(ButtonSlotKind.SLIDE_ACTION) { setter(it as String) }

private fun sensitivitySlot(setter: (String) -> Unit) = ButtonSlot(ButtonSlotKind.SENSITIVITY) { setter(it as String) }

private fun flagSlot(setter: (Boolean) -> Unit) = ButtonSlot(ButtonSlotKind.FLAG) { setter(it as Boolean) }

/** brand/slot → 既有 VM 入口; 未列出的组合一律不支持 (不猜、不回落到别的品牌) */
private fun resolveButtonSlot(vm: PaintViewModel, brand: String, slot: String): ButtonSlot? = when (brand) {
    "generic" -> when (slot) {
        "primary" -> actionSlot { vm.updateGenericPrimaryButtonAction(it) }
        "secondary" -> actionSlot { vm.updateGenericSecondaryButtonAction(it) }
        "tertiary" -> actionSlot { vm.updateGenericTertiaryButtonAction(it) }
        "doubletap" -> actionSlot { vm.updateGenericDoubleTapAction(it) }
        "longpress" -> actionSlot { vm.updateGenericLongPressAction(it) }
        "sidebuttonerase" -> flagSlot { vm.updateGenericSideButtonErase(it) }
        "haptics" -> flagSlot { vm.updateGenericHapticsEnabled(it) }
        else -> null
    }
    "oppo" -> when (slot) {
        "doubletap" -> actionSlot { vm.updateOppoDoubleTapAction(it) }
        "slide" -> slideSlot { vm.updateOppoSlideAction(it) }
        "slidesensitivity" -> sensitivitySlot { vm.updateOppoSlideSensitivity(it) }
        "inpenhaptics" -> flagSlot { vm.updateOppoInPenHapticsEnabled(it) }
        else -> null
    }
    "huawei" -> when (slot) {
        "doubletap" -> actionSlot { vm.updateHuaweiDoubleTapAction(it) }
        "squeeze" -> actionSlot { vm.updateHuaweiSqueezeAction(it) }
        "singleclick" -> actionSlot { vm.updateHuaweiSingleClickAction(it) }
        "longpress" -> actionSlot { vm.updateHuaweiLongPressAction(it) }
        "sidebuttonerase" -> flagSlot { vm.updateHuaweiSideButtonErase(it) }
        "haptics" -> flagSlot { vm.updateHuaweiHapticsEnabled(it) }
        else -> null
    }
    "honor" -> when (slot) {
        "doubletap" -> actionSlot { vm.updateHonorDoubleTapAction(it) }
        "singleclick" -> actionSlot { vm.updateHonorSingleClickAction(it) }
        "sidebuttonerase" -> flagSlot { vm.updateHonorSideButtonErase(it) }
        "haptics" -> flagSlot { vm.updateHonorHapticsEnabled(it) }
        else -> null
    }
    "samsung" -> when (slot) {
        "singleclick" -> actionSlot { vm.updateSamsungSingleClickAction(it) }
        "doubleclick" -> actionSlot { vm.updateSamsungDoubleClickAction(it) }
        "longpress" -> actionSlot { vm.updateSamsungLongPressAction(it) }
        "sidebuttonerase" -> flagSlot { vm.updateSamsungSideButtonErase(it) }
        else -> null
    }
    "xiaomi" -> when (slot) {
        "primary" -> actionSlot { vm.updateXiaomiPrimaryButtonAction(it) }
        "secondary" -> actionSlot { vm.updateXiaomiSecondaryButtonAction(it) }
        "focus" -> actionSlot { vm.updateXiaomiFocusButtonAction(it) }
        "doubletap" -> actionSlot { vm.updateXiaomiDoubleTapAction(it) }
        "squeeze" -> actionSlot { vm.updateXiaomiSqueezeAction(it) }
        "slide" -> slideSlot { vm.updateXiaomiSlideAction(it) }
        "slidesensitivity" -> sensitivitySlot { vm.updateXiaomiSlideSensitivity(it) }
        "sidebuttonerase" -> flagSlot { vm.updateXiaomiSideButtonErase(it) }
        else -> null
    }
    "vivo" -> when (slot) {
        "doubletap" -> actionSlot { vm.updateVivoDoubleTapAction(it) }
        "primaryclick" -> actionSlot { vm.updateVivoPrimaryClickAction(it) }
        "secondaryclick" -> actionSlot { vm.updateVivoSecondaryClickAction(it) }
        "sidebuttonerase" -> flagSlot { vm.updateVivoSideButtonErase(it) }
        "writingvibrate" -> flagSlot { vm.updateVivoWritingVibrateEnabled(it) }
        else -> null
    }
    else -> null
}

/** 品牌槽位清单 (错误信息与自检用), 与 resolveButtonSlot 一一对应 */
private val BUTTON_SLOTS: Map<String, List<String>> = mapOf(
    "generic" to listOf(
        "primary", "secondary", "tertiary", "doubleTap", "longPress", "sideButtonErase", "haptics",
    ),
    "oppo" to listOf("doubleTap", "slide", "slideSensitivity", "inPenHaptics"),
    "huawei" to listOf("doubleTap", "squeeze", "singleClick", "longPress", "sideButtonErase", "haptics"),
    "honor" to listOf("doubleTap", "singleClick", "sideButtonErase", "haptics"),
    "samsung" to listOf("singleClick", "doubleClick", "longPress", "sideButtonErase"),
    "xiaomi" to listOf(
        "primary", "secondary", "focus", "doubleTap", "squeeze", "slide", "slideSensitivity", "sideButtonErase",
    ),
    "vivo" to listOf("doubleTap", "primaryClick", "secondaryClick", "sideButtonErase", "writingVibrate"),
)

/** 大小写归一后比对, 命中则返回白名单里的规范 id (避免把插件传来的大小写变体直接落进 prefs) */
private fun canonical(values: List<String>, raw: String): String? {
    val trimmed = raw.trim()
    return values.firstOrNull { it.equals(trimmed, ignoreCase = true) }
}

/**
 * stylus.setButton — 某个品牌某个笔键/手势槽位的映射。
 *
 * 参数: {brand: "generic"|"oppo"|"huawei"|"honor"|"samsung"|"xiaomi"|"vivo",
 *        slot: 见 BUTTON_SLOTS (如 "primary" / "doubleTap" / "sideButtonErase" / "slideSensitivity"),
 *        value: 动作 id (slot 为动作类) | "low"|"normal"|"high" (slideSensitivity) | boolean (开关类)}
 * 返回: {brand, slot, value} (value 为规范化后的实际落值)
 * 权限: stylus_write
 */
internal fun stylusSetButton(ctx: PluginHostContext): String = withStylusWrite(ctx) {
    val brand = canonical(BUTTON_SLOTS.keys.toList(), ctx.args.opt("brand") as? String ?: "")
        ?: throw StylusArgException("brand must be one of ${BUTTON_SLOTS.keys.joinToString()}")
    val slotRaw = ctx.args.opt("slot") as? String ?: throw StylusArgException("slot must be string")
    val slot = BUTTON_SLOTS.getValue(brand).firstOrNull { it.equals(slotRaw.trim(), ignoreCase = true) }
        ?: throw StylusArgException("slot for $brand must be one of ${BUTTON_SLOTS.getValue(brand).joinToString()}")
    val target = resolveButtonSlot(ctx.vm, brand, slot.lowercase())
        ?: throw StylusArgException("slot $slot is not writable for $brand")
    if (!ctx.args.has("value")) throw StylusArgException("value required")

    val rawValue = ctx.args.opt("value")
    val applied: Any = when (target.kind) {
        ButtonSlotKind.ACTION -> {
            val id = canonical(STYLUS_ACTION_IDS, rawValue as? String ?: "")
                ?: throw StylusArgException("value must be one of ${STYLUS_ACTION_IDS.joinToString()}")
            id
        }
        ButtonSlotKind.SLIDE_ACTION -> {
            val id = canonical(STYLUS_SLIDE_ACTION_IDS, rawValue as? String ?: "")
                ?: throw StylusArgException("value must be one of ${STYLUS_SLIDE_ACTION_IDS.joinToString()}")
            id
        }
        ButtonSlotKind.SENSITIVITY -> {
            val id = canonical(STYLUS_SLIDE_SENSITIVITIES, rawValue as? String ?: "")
                ?: throw StylusArgException("value must be one of ${STYLUS_SLIDE_SENSITIVITIES.joinToString()}")
            id
        }
        ButtonSlotKind.FLAG -> rawValue as? Boolean ?: throw StylusArgException("value must be boolean")
    }

    val err = ctx.applyStylusWrite("button") { target.write(applied) }
    if (err != null) return@withStylusWrite err
    PluginHostBridge.ok(
        JSONObject()
            .put("brand", brand)
            .put("slot", slot)
            .put("value", applied),
    )
}
