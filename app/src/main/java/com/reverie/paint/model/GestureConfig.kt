/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

fun GestureAction.labelRes(): Int = when (this) {
    GestureAction.QUICK_MENU -> com.reverie.paint.R.string.gesture_action_quick_menu
    GestureAction.UNDO -> com.reverie.paint.R.string.gesture_action_undo
    GestureAction.REDO -> com.reverie.paint.R.string.gesture_action_redo
    GestureAction.FULLSCREEN -> com.reverie.paint.R.string.gesture_action_fullscreen
    GestureAction.EYEDROPPER -> com.reverie.paint.R.string.gesture_action_eyedropper
    GestureAction.FIT_CANVAS -> com.reverie.paint.R.string.gesture_action_fit_canvas
    GestureAction.CLEAR_LAYER -> com.reverie.paint.R.string.gesture_action_clear_layer
    GestureAction.SELECT_LAYER_AT_POINT -> com.reverie.paint.R.string.gesture_action_select_layer_at_point
    GestureAction.FLIP_CANVAS_H -> com.reverie.paint.R.string.gesture_action_flip_canvas_h
    GestureAction.FLIP_CANVAS_V -> com.reverie.paint.R.string.gesture_action_flip_canvas_v
    GestureAction.RESET_ROTATION -> com.reverie.paint.R.string.gesture_action_reset_rotation
    GestureAction.TOGGLE_ERASER -> com.reverie.paint.R.string.gesture_action_toggle_eraser
    GestureAction.NEW_LAYER -> com.reverie.paint.R.string.gesture_action_new_layer
    GestureAction.LOCK_VIEW -> com.reverie.paint.R.string.gesture_action_lock_view
    GestureAction.BRUSH_SLIDE_ADJUST -> com.reverie.paint.R.string.gesture_action_brush_slide_adjust
    GestureAction.ROTATE_HOLD -> com.reverie.paint.R.string.gesture_action_rotate_hold
    GestureAction.NONE -> com.reverie.paint.R.string.gesture_action_none
}

fun GestureAction.descRes(): Int = when (this) {
    GestureAction.QUICK_MENU -> com.reverie.paint.R.string.gesture_action_quick_menu_desc
    GestureAction.UNDO -> com.reverie.paint.R.string.gesture_action_undo_desc
    GestureAction.REDO -> com.reverie.paint.R.string.gesture_action_redo_desc
    GestureAction.FULLSCREEN -> com.reverie.paint.R.string.gesture_action_fullscreen_desc
    GestureAction.EYEDROPPER -> com.reverie.paint.R.string.gesture_action_eyedropper_desc
    GestureAction.FIT_CANVAS -> com.reverie.paint.R.string.gesture_action_fit_canvas_desc
    GestureAction.CLEAR_LAYER -> com.reverie.paint.R.string.gesture_action_clear_layer_desc
    GestureAction.SELECT_LAYER_AT_POINT -> com.reverie.paint.R.string.gesture_action_select_layer_at_point_desc
    GestureAction.FLIP_CANVAS_H -> com.reverie.paint.R.string.gesture_action_flip_canvas_h_desc
    GestureAction.FLIP_CANVAS_V -> com.reverie.paint.R.string.gesture_action_flip_canvas_v_desc
    GestureAction.RESET_ROTATION -> com.reverie.paint.R.string.gesture_action_reset_rotation_desc
    GestureAction.TOGGLE_ERASER -> com.reverie.paint.R.string.gesture_action_toggle_eraser_desc
    GestureAction.NEW_LAYER -> com.reverie.paint.R.string.gesture_action_new_layer_desc
    GestureAction.LOCK_VIEW -> com.reverie.paint.R.string.gesture_action_lock_view_desc
    GestureAction.BRUSH_SLIDE_ADJUST -> com.reverie.paint.R.string.gesture_action_brush_slide_adjust_desc
    GestureAction.ROTATE_HOLD -> com.reverie.paint.R.string.gesture_action_rotate_hold_desc
    GestureAction.NONE -> com.reverie.paint.R.string.gesture_action_none
}

fun GestureAction.iconRes(): Int = when (this) {
    GestureAction.QUICK_MENU -> com.reverie.paint.R.drawable.ic_brush_quick
    GestureAction.UNDO -> com.reverie.paint.R.drawable.ic_undo
    GestureAction.REDO -> com.reverie.paint.R.drawable.ic_redo
    GestureAction.FULLSCREEN -> com.reverie.paint.R.drawable.ic_focus_view
    GestureAction.EYEDROPPER -> com.reverie.paint.R.drawable.ic_picker
    GestureAction.FIT_CANVAS -> com.reverie.paint.R.drawable.ic_refresh
    GestureAction.CLEAR_LAYER -> com.reverie.paint.R.drawable.ic_clear_layer
    GestureAction.SELECT_LAYER_AT_POINT -> com.reverie.paint.R.drawable.ic_layers
    GestureAction.FLIP_CANVAS_H -> com.reverie.paint.R.drawable.ic_flip_horizontal
    GestureAction.FLIP_CANVAS_V -> com.reverie.paint.R.drawable.ic_flip_vertical
    GestureAction.RESET_ROTATION -> com.reverie.paint.R.drawable.ic_rotate_cw
    GestureAction.TOGGLE_ERASER -> com.reverie.paint.R.drawable.ic_eraser
    GestureAction.NEW_LAYER -> com.reverie.paint.R.drawable.ic_plus
    GestureAction.LOCK_VIEW -> com.reverie.paint.R.drawable.ic_lock
    GestureAction.BRUSH_SLIDE_ADJUST -> com.reverie.paint.R.drawable.ic_sliders
    GestureAction.ROTATE_HOLD -> com.reverie.paint.R.drawable.ic_rotate_cw
    GestureAction.NONE -> com.reverie.paint.R.drawable.ic_x
}

fun GestureTrigger.labelRes(): Int = when (this) {
    GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE -> com.reverie.paint.R.string.gesture_trigger_single_finger_touch_slide
    GestureTrigger.SINGLE_FINGER_DOUBLE_TAP -> com.reverie.paint.R.string.gesture_trigger_single_finger_double_tap
    GestureTrigger.SINGLE_FINGER_LONG_PRESS -> com.reverie.paint.R.string.gesture_trigger_single_finger_long_press
    GestureTrigger.TWO_FINGER_TAP -> com.reverie.paint.R.string.gesture_trigger_two_finger_tap
    GestureTrigger.TWO_FINGER_DOUBLE_TAP -> com.reverie.paint.R.string.gesture_trigger_two_finger_double_tap
    GestureTrigger.TWO_FINGER_LONG_PRESS -> com.reverie.paint.R.string.gesture_trigger_two_finger_long_press
    GestureTrigger.QUICK_PINCH -> com.reverie.paint.R.string.gesture_trigger_quick_pinch
    GestureTrigger.THREE_FINGER_TAP -> com.reverie.paint.R.string.gesture_trigger_three_finger_tap
    GestureTrigger.THREE_FINGER_DOUBLE_TAP -> com.reverie.paint.R.string.gesture_trigger_three_finger_double_tap
    GestureTrigger.THREE_FINGER_LONG_PRESS -> com.reverie.paint.R.string.gesture_trigger_three_finger_long_press
    GestureTrigger.THREE_FINGER_SWIPE_DOWN -> com.reverie.paint.R.string.gesture_trigger_three_finger_swipe_down
    GestureTrigger.THREE_FINGER_SWIPE_UP -> com.reverie.paint.R.string.gesture_trigger_three_finger_swipe_up
    GestureTrigger.THREE_FINGER_SWIPE_LEFT -> com.reverie.paint.R.string.gesture_trigger_three_finger_swipe_left
    GestureTrigger.THREE_FINGER_SWIPE_RIGHT -> com.reverie.paint.R.string.gesture_trigger_three_finger_swipe_right
    GestureTrigger.THREE_FINGER_SLIDE -> com.reverie.paint.R.string.gesture_trigger_three_finger_slide
    GestureTrigger.FOUR_FINGER_TAP -> com.reverie.paint.R.string.gesture_trigger_four_finger_tap
    GestureTrigger.NONE -> com.reverie.paint.R.string.gesture_trigger_none
}
