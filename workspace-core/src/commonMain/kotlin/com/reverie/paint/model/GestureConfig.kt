/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * Supported configurable gesture actions.
 */
enum class GestureAction(val id: String) {
    QUICK_MENU("quick_menu"),
    UNDO("undo"),
    REDO("redo"),
    FULLSCREEN("fullscreen"),
    EYEDROPPER("eyedropper"),
    FIT_CANVAS("fit_canvas"),
    CLEAR_LAYER("clear_layer"),
    SELECT_LAYER_AT_POINT("select_layer_at_point"),
    FLIP_CANVAS_H("flip_canvas_h"),
    FLIP_CANVAS_V("flip_canvas_v"),
    RESET_ROTATION("reset_rotation"),
    TOGGLE_ERASER("toggle_eraser"),
    NEW_LAYER("new_layer"),
    LOCK_VIEW("lock_view"),
    BRUSH_SLIDE_ADJUST("brush_slide_adjust"),
    /**
     * 长按触发后进入"按住旋转"保持态: 之后笔/手指滑动即绕视口中心旋转画布, 抬笔/取消/多指介入时收尾。
     * 只在 [GestureTrigger.SINGLE_FINGER_LONG_PRESS] 上有意义 (长按触发器已在落笔后挂起判定),
     * 语义与 R 键按住旋转同源, 复用宿主的旋转保持态而非插件自绘判定。
     */
    ROTATE_HOLD("rotate_hold"),
    NONE("none");

    companion object {
        fun fromId(id: String): GestureAction = entries.firstOrNull { it.id == id } ?: NONE
    }
}

/**
 * Trigger gestures supported across different actions.
 */
enum class GestureTrigger(val id: String) {
    SINGLE_FINGER_TOUCH_SLIDE("single_finger_touch_slide"),
    SINGLE_FINGER_DOUBLE_TAP("single_finger_double_tap"),
    SINGLE_FINGER_LONG_PRESS("single_finger_long_press"),
    TWO_FINGER_TAP("two_finger_tap"),
    TWO_FINGER_DOUBLE_TAP("two_finger_double_tap"),
    TWO_FINGER_LONG_PRESS("two_finger_long_press"),
    QUICK_PINCH("quick_pinch"),
    THREE_FINGER_TAP("three_finger_tap"),
    THREE_FINGER_DOUBLE_TAP("three_finger_double_tap"),
    THREE_FINGER_LONG_PRESS("three_finger_long_press"),
    THREE_FINGER_SWIPE_DOWN("three_finger_swipe_down"),
    THREE_FINGER_SWIPE_UP("three_finger_swipe_up"),
    THREE_FINGER_SWIPE_LEFT("three_finger_swipe_left"),
    THREE_FINGER_SWIPE_RIGHT("three_finger_swipe_right"),
    THREE_FINGER_SLIDE("three_finger_slide"),
    FOUR_FINGER_TAP("four_finger_tap"),
    NONE("none");

    companion object {
        fun fromId(id: String): GestureTrigger = entries.firstOrNull { it.id == id } ?: NONE
    }
}

/**
 * User gesture configuration mapping triggers to gesture actions.
 */
data class GestureConfig(
    val triggerMappings: Map<GestureTrigger, GestureAction> = DEFAULT_TRIGGER_MAPPINGS
) {

    /**
     * Gets the trigger assigned to an action (for backward compatibility).
     */
    fun getTrigger(action: GestureAction): GestureTrigger {
        if (action == GestureAction.NONE) return GestureTrigger.NONE
        return triggerMappings.entries.firstOrNull { it.value == action }?.key ?: GestureTrigger.NONE
    }

    /**
     * Gets the configured action for a trigger.
     */
    fun getActionForTrigger(trigger: GestureTrigger): GestureAction? {
        if (trigger == GestureTrigger.NONE) return null
        val action = triggerMappings[trigger] ?: GestureAction.NONE
        return if (action == GestureAction.NONE) null else action
    }

    /** Tap takes priority over double tap and long press without clearing their saved bindings. */
    fun isTapConflict(trigger: GestureTrigger): Boolean = when (trigger) {
        GestureTrigger.TWO_FINGER_DOUBLE_TAP, GestureTrigger.TWO_FINGER_LONG_PRESS ->
            getActionForTrigger(GestureTrigger.TWO_FINGER_TAP) != null
        GestureTrigger.THREE_FINGER_DOUBLE_TAP, GestureTrigger.THREE_FINGER_LONG_PRESS ->
            getActionForTrigger(GestureTrigger.THREE_FINGER_TAP) != null
        else -> false
    }

    /**
     * Directly maps a trigger to an action.
     */
    fun withTriggerMapping(trigger: GestureTrigger, action: GestureAction): GestureConfig {
        if (trigger == GestureTrigger.NONE) return this
        val newMap = triggerMappings.toMutableMap()
        newMap[trigger] = action
        return GestureConfig(newMap)
    }

    /**
     * Assigns a trigger to an action, automatically unbinding the trigger from any previous action
     * to prevent conflicts (backward compatibility API).
     */
    fun withMapping(action: GestureAction, trigger: GestureTrigger): Pair<GestureConfig, GestureAction?> {
        val newMap = triggerMappings.toMutableMap()
        var conflictingAction: GestureAction? = null

        // Unbind any previous trigger for this action
        if (action != GestureAction.NONE) {
            val oldTrig = triggerMappings.entries.firstOrNull { it.key != trigger && it.value == action }?.key
            if (oldTrig != null) {
                newMap[oldTrig] = GestureAction.NONE
            }
        }

        if (trigger != GestureTrigger.NONE) {
            val existing = newMap[trigger]
            if (existing != null && existing != GestureAction.NONE && existing != action) {
                conflictingAction = existing
            }
            newMap[trigger] = action
        }
        return Pair(GestureConfig(newMap), conflictingAction)
    }

    val mappings: Map<GestureAction, GestureTrigger>
        get() = GestureAction.entries.filter { it != GestureAction.NONE }.associateWith { getTrigger(it) }

    fun serialize(): String {
        return triggerMappings.entries.joinToString(";") { "${it.key.id}:${it.value.id}" }
    }

    fun serializeMultiFingerBindings(): String =
        copy(triggerMappings = triggerMappings.filterKeys { it in MULTI_FINGER_TRIGGERS }).serialize()

    /** Retain an explicit legacy slide binding without adding it to the gesture picker. */
    fun serializeDesktopBindings(): String = copy(
        triggerMappings = triggerMappings.filter { (trigger, action) ->
            trigger in MULTI_FINGER_TRIGGERS ||
                trigger == GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE && action in TOUCH_SLIDE_ACTIONS
        },
    ).serialize()

    companion object {
        val PRIMARY_TRIGGERS: List<GestureTrigger> = listOf(
            GestureTrigger.TWO_FINGER_TAP,
            GestureTrigger.TWO_FINGER_DOUBLE_TAP,
            GestureTrigger.TWO_FINGER_LONG_PRESS,
            GestureTrigger.THREE_FINGER_TAP,
            GestureTrigger.THREE_FINGER_DOUBLE_TAP,
            GestureTrigger.THREE_FINGER_LONG_PRESS,
            GestureTrigger.QUICK_PINCH,
            GestureTrigger.THREE_FINGER_SWIPE_DOWN,
            GestureTrigger.FOUR_FINGER_TAP,
            GestureTrigger.SINGLE_FINGER_LONG_PRESS,
            GestureTrigger.SINGLE_FINGER_DOUBLE_TAP,
        )

        val MULTI_FINGER_TRIGGERS = PRIMARY_TRIGGERS.filterNot {
            it == GestureTrigger.SINGLE_FINGER_LONG_PRESS || it == GestureTrigger.SINGLE_FINGER_DOUBLE_TAP
        }

        val TRIGGER_SUPPORTED_ACTIONS: Map<GestureTrigger, List<GestureAction>> = mapOf(
            GestureTrigger.TWO_FINGER_TAP to listOf(
                GestureAction.UNDO,
                GestureAction.TOGGLE_ERASER,
                GestureAction.NONE,
            ),
            GestureTrigger.TWO_FINGER_DOUBLE_TAP to listOf(
                GestureAction.RESET_ROTATION,
                GestureAction.FIT_CANVAS,
                GestureAction.FLIP_CANVAS_H,
                GestureAction.FLIP_CANVAS_V,
                GestureAction.NONE,
            ),
            GestureTrigger.TWO_FINGER_LONG_PRESS to listOf(
                GestureAction.EYEDROPPER,
                GestureAction.QUICK_MENU,
                GestureAction.FIT_CANVAS,
                GestureAction.NONE,
            ),
            GestureTrigger.THREE_FINGER_TAP to listOf(
                GestureAction.REDO,
                GestureAction.NONE,
            ),
            GestureTrigger.THREE_FINGER_DOUBLE_TAP to listOf(
                GestureAction.FIT_CANVAS,
                GestureAction.RESET_ROTATION,
                GestureAction.FLIP_CANVAS_H,
                GestureAction.FLIP_CANVAS_V,
                GestureAction.NONE,
            ),
            GestureTrigger.THREE_FINGER_LONG_PRESS to listOf(
                GestureAction.CLEAR_LAYER,
                GestureAction.QUICK_MENU,
                GestureAction.FULLSCREEN,
                GestureAction.NONE,
            ),
            GestureTrigger.QUICK_PINCH to listOf(
                GestureAction.FIT_CANVAS,
                GestureAction.RESET_ROTATION,
                GestureAction.NONE,
            ),
            GestureTrigger.THREE_FINGER_SWIPE_DOWN to listOf(
                GestureAction.QUICK_MENU,
                GestureAction.CLEAR_LAYER,
                GestureAction.FLIP_CANVAS_H,
                GestureAction.FLIP_CANVAS_V,
                GestureAction.RESET_ROTATION,
                GestureAction.FIT_CANVAS,
                GestureAction.FULLSCREEN,
                GestureAction.NONE,
            ),
            GestureTrigger.FOUR_FINGER_TAP to listOf(
                GestureAction.FULLSCREEN,
                GestureAction.FLIP_CANVAS_H,
                GestureAction.FLIP_CANVAS_V,
                GestureAction.RESET_ROTATION,
                GestureAction.LOCK_VIEW,
                GestureAction.NEW_LAYER,
                GestureAction.QUICK_MENU,
                GestureAction.NONE,
            ),
            GestureTrigger.SINGLE_FINGER_LONG_PRESS to listOf(
                GestureAction.EYEDROPPER,
                GestureAction.QUICK_MENU,
                GestureAction.SELECT_LAYER_AT_POINT,
                GestureAction.ROTATE_HOLD,
                GestureAction.NONE,
            ),
            GestureTrigger.SINGLE_FINGER_DOUBLE_TAP to listOf(
                GestureAction.SELECT_LAYER_AT_POINT,
                GestureAction.EYEDROPPER,
                GestureAction.FIT_CANVAS,
                GestureAction.RESET_ROTATION,
                GestureAction.NONE,
            ),
        )

        val SELECTABLE_ACTIONS: List<GestureAction> = listOf(
            GestureAction.NONE,
            GestureAction.UNDO,
            GestureAction.REDO,
            GestureAction.QUICK_MENU,
            GestureAction.EYEDROPPER,
            GestureAction.FIT_CANVAS,
            GestureAction.FLIP_CANVAS_H,
            GestureAction.FLIP_CANVAS_V,
            GestureAction.RESET_ROTATION,
            GestureAction.TOGGLE_ERASER,
            GestureAction.NEW_LAYER,
            GestureAction.CLEAR_LAYER,
            GestureAction.SELECT_LAYER_AT_POINT,
            GestureAction.FULLSCREEN,
            GestureAction.LOCK_VIEW,
            GestureAction.ROTATE_HOLD,
        )

        val DEFAULT_TRIGGER_MAPPINGS: Map<GestureTrigger, GestureAction> = mapOf(
            GestureTrigger.TWO_FINGER_TAP to GestureAction.UNDO,
            GestureTrigger.TWO_FINGER_DOUBLE_TAP to GestureAction.NONE,
            GestureTrigger.TWO_FINGER_LONG_PRESS to GestureAction.NONE,
            GestureTrigger.THREE_FINGER_TAP to GestureAction.REDO,
            GestureTrigger.THREE_FINGER_DOUBLE_TAP to GestureAction.NONE,
            GestureTrigger.THREE_FINGER_LONG_PRESS to GestureAction.NONE,
            GestureTrigger.QUICK_PINCH to GestureAction.FIT_CANVAS,
            GestureTrigger.THREE_FINGER_SWIPE_DOWN to GestureAction.QUICK_MENU,
            GestureTrigger.FOUR_FINGER_TAP to GestureAction.FULLSCREEN,
            GestureTrigger.SINGLE_FINGER_LONG_PRESS to GestureAction.EYEDROPPER,
            GestureTrigger.SINGLE_FINGER_DOUBLE_TAP to GestureAction.SELECT_LAYER_AT_POINT,
        )

        val DEFAULT_MAPPINGS: Map<GestureAction, GestureTrigger> = mapOf(
            GestureAction.QUICK_MENU to GestureTrigger.THREE_FINGER_SWIPE_DOWN,
            GestureAction.UNDO to GestureTrigger.TWO_FINGER_TAP,
            GestureAction.REDO to GestureTrigger.THREE_FINGER_TAP,
            GestureAction.FULLSCREEN to GestureTrigger.FOUR_FINGER_TAP,
            GestureAction.EYEDROPPER to GestureTrigger.SINGLE_FINGER_LONG_PRESS,
            GestureAction.FIT_CANVAS to GestureTrigger.QUICK_PINCH,
            GestureAction.CLEAR_LAYER to GestureTrigger.NONE,
            GestureAction.SELECT_LAYER_AT_POINT to GestureTrigger.SINGLE_FINGER_DOUBLE_TAP,
            GestureAction.FLIP_CANVAS_H to GestureTrigger.NONE,
            GestureAction.FLIP_CANVAS_V to GestureTrigger.NONE,
            GestureAction.RESET_ROTATION to GestureTrigger.NONE,
            GestureAction.TOGGLE_ERASER to GestureTrigger.NONE,
            GestureAction.NEW_LAYER to GestureTrigger.NONE,
            GestureAction.LOCK_VIEW to GestureTrigger.NONE,
            GestureAction.BRUSH_SLIDE_ADJUST to GestureTrigger.THREE_FINGER_SLIDE,
            // 保持态动作默认不绑定任何触发器: 默认长按仍是吸色, 用户在手势设置里显式改绑
            GestureAction.ROTATE_HOLD to GestureTrigger.NONE,
        )

        val SUPPORTED_TRIGGERS: Map<GestureAction, List<GestureTrigger>> = mapOf(
            GestureAction.QUICK_MENU to listOf(
                GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE,
                GestureTrigger.THREE_FINGER_SWIPE_DOWN,
                GestureTrigger.THREE_FINGER_SWIPE_UP,
                GestureTrigger.FOUR_FINGER_TAP,
                GestureTrigger.THREE_FINGER_TAP,
                GestureTrigger.THREE_FINGER_DOUBLE_TAP,
                GestureTrigger.THREE_FINGER_LONG_PRESS,
                GestureTrigger.NONE,
            ),
            GestureAction.UNDO to listOf(
                GestureTrigger.TWO_FINGER_TAP,
                GestureTrigger.TWO_FINGER_DOUBLE_TAP,
                GestureTrigger.THREE_FINGER_SWIPE_LEFT,
                GestureTrigger.NONE,
            ),
            GestureAction.REDO to listOf(
                GestureTrigger.THREE_FINGER_TAP,
                GestureTrigger.FOUR_FINGER_TAP,
                GestureTrigger.THREE_FINGER_DOUBLE_TAP,
                GestureTrigger.THREE_FINGER_SWIPE_RIGHT,
                GestureTrigger.NONE,
            ),
            GestureAction.FULLSCREEN to listOf(
                GestureTrigger.FOUR_FINGER_TAP,
                GestureTrigger.THREE_FINGER_SWIPE_UP,
                GestureTrigger.TWO_FINGER_DOUBLE_TAP,
                GestureTrigger.NONE,
            ),
            GestureAction.EYEDROPPER to listOf(
                GestureTrigger.SINGLE_FINGER_LONG_PRESS,
                GestureTrigger.TWO_FINGER_LONG_PRESS,
                GestureTrigger.NONE,
            ),
            GestureAction.FIT_CANVAS to listOf(
                GestureTrigger.QUICK_PINCH,
                GestureTrigger.TWO_FINGER_DOUBLE_TAP,
                GestureTrigger.FOUR_FINGER_TAP,
                GestureTrigger.SINGLE_FINGER_DOUBLE_TAP,
                GestureTrigger.NONE,
            ),
            GestureAction.CLEAR_LAYER to listOf(
                GestureTrigger.THREE_FINGER_SWIPE_LEFT,
                GestureTrigger.THREE_FINGER_SWIPE_RIGHT,
                GestureTrigger.THREE_FINGER_LONG_PRESS,
                GestureTrigger.NONE,
            ),
            GestureAction.SELECT_LAYER_AT_POINT to listOf(
                GestureTrigger.SINGLE_FINGER_DOUBLE_TAP,
                GestureTrigger.TWO_FINGER_DOUBLE_TAP,
                GestureTrigger.THREE_FINGER_DOUBLE_TAP,
                GestureTrigger.NONE,
            ),
            // 保持态动作只在单指长按上成立 (长按触发器在落笔后挂起判定, 触发即打断在途笔画)
            GestureAction.ROTATE_HOLD to listOf(
                GestureTrigger.SINGLE_FINGER_LONG_PRESS,
                GestureTrigger.NONE,
            ),
        )

        /**
         * 保持态动作只认单指长按: 绑定到任何别的触发器上都是**静默空操作**
         * (手势层只在长按分支里认 ROTATE_HOLD, 且只有 BRUSH/ERASER/SMUDGE/LIQUIFY 会走那条分支)。
         *
         * 手改 prefs / 旧版本残留的非法绑定在这里统一回落成该触发器的默认动作, 免得用户"绑了却没反应"
         * 且无从排查。默认绑定不受影响 (默认单指长按仍是吸色, ROTATE_HOLD 默认不绑)。
         */
        private fun sanitizeHoldMappings(map: MutableMap<GestureTrigger, GestureAction>) {
            val illegal = map.entries
                .filter { it.value == GestureAction.ROTATE_HOLD && it.key != GestureTrigger.SINGLE_FINGER_LONG_PRESS }
                .map { it.key }
            for (trigger in illegal) {
                map[trigger] = DEFAULT_TRIGGER_MAPPINGS[trigger] ?: GestureAction.NONE
            }
        }

        fun fromActionMap(actionMap: Map<GestureAction, GestureTrigger>): GestureConfig {
            val map = DEFAULT_TRIGGER_MAPPINGS.toMutableMap()
            actionMap.forEach { (action, trigger) ->
                if (trigger != GestureTrigger.NONE && action != GestureAction.NONE) {
                    map[trigger] = action
                }
            }
            sanitizeHoldMappings(map)
            return GestureConfig(map)
        }

        private val TOUCH_SLIDE_ACTIONS = listOf(GestureAction.QUICK_MENU, GestureAction.NONE)

        fun multiFingerBindings(serialized: String?): Map<GestureTrigger, GestureAction> =
            readBindings(serialized, includeTouchSlide = false)

        fun desktopBindings(serialized: String?): Map<GestureTrigger, GestureAction> =
            readBindings(serialized, includeTouchSlide = true)

        /** Partial restores must leave missing, unknown and unsupported bindings untouched. */
        private fun readBindings(
            serialized: String?, includeTouchSlide: Boolean,
        ): Map<GestureTrigger, GestureAction> = buildMap {
            forEachBinding(serialized) { trigger, actionId ->
                val supported = when {
                    trigger in MULTI_FINGER_TRIGGERS -> TRIGGER_SUPPORTED_ACTIONS.getValue(trigger)
                    includeTouchSlide && trigger == GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE -> TOUCH_SLIDE_ACTIONS
                    else -> return@forEachBinding
                }
                supported.firstOrNull { it.id == actionId }?.let { put(trigger, it) }
            }
        }

        fun deserialize(serialized: String?): GestureConfig {
            if (serialized.isNullOrBlank()) return GestureConfig(DEFAULT_TRIGGER_MAPPINGS)
            val map = DEFAULT_TRIGGER_MAPPINGS.toMutableMap()
            forEachBinding(serialized) { trigger, actionId -> map[trigger] = GestureAction.fromId(actionId) }
            sanitizeHoldMappings(map)
            return GestureConfig(map)
        }

        private fun forEachBinding(serialized: String?, bind: (GestureTrigger, String) -> Unit) {
            if (serialized.isNullOrBlank()) return
            for (entry in serialized.splitToSequence(';')) {
                val parts = entry.split(':', limit = 3)
                if (parts.size != 2) continue
                val (key, value) = parts
                val trigger = GestureTrigger.fromId(key)
                if (trigger != GestureTrigger.NONE) {
                    bind(trigger, value)
                } else {
                    // Legacy action:trigger entries cannot represent disabled gestures.
                    val oldTrigger = GestureTrigger.fromId(value)
                    if (oldTrigger != GestureTrigger.NONE && GestureAction.fromId(key) != GestureAction.NONE) {
                        bind(oldTrigger, key)
                    }
                }
            }
        }
    }
}
