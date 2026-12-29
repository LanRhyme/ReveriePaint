// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.CanvasEditAction
import com.reverie.paint.model.QuickAction
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource

val CanvasEditAction.titleRes: StringResource
    get() = when (this) {
        CanvasEditAction.Clipboard.CUT -> Res.string.canvas_edit_cut
        CanvasEditAction.Clipboard.COPY -> Res.string.copy
        CanvasEditAction.Clipboard.PASTE -> Res.string.paste
        is CanvasEditAction.Shortcut -> action.titleRes
    }

val CanvasEditAction.iconRes: DrawableResource
    get() = when (this) {
        CanvasEditAction.Clipboard.CUT -> Res.drawable.ic_cut
        CanvasEditAction.Clipboard.COPY -> Res.drawable.ic_copy
        CanvasEditAction.Clipboard.PASTE -> Res.drawable.ic_paste
        is CanvasEditAction.Shortcut -> action.iconRes
    }

private val QuickAction.titleRes: StringResource
    get() = when (this) {
        QuickAction.LOCK_VIEW -> Res.string.quick_action_lock_view
        QuickAction.FLIP_H -> Res.string.quick_action_flip_h
        QuickAction.FLIP_V -> Res.string.quick_action_flip_v
        QuickAction.RESET_VIEW -> Res.string.quick_action_reset_view
        QuickAction.ZOOM_IN -> Res.string.quick_action_zoom_in
        QuickAction.ZOOM_OUT -> Res.string.quick_action_zoom_out
        QuickAction.ROTATE_CCW -> Res.string.quick_action_rotate_ccw
        QuickAction.ROTATE_CW -> Res.string.quick_action_rotate_cw
        QuickAction.UNDO -> Res.string.quick_action_undo
        QuickAction.REDO -> Res.string.quick_action_redo
        QuickAction.TOGGLE_ERASER -> Res.string.quick_action_toggle_eraser
        QuickAction.ERASER_MODE -> Res.string.quick_action_eraser_mode
        QuickAction.LAST_TOOL -> Res.string.quick_action_last_tool
        QuickAction.PICK_COLOR -> Res.string.quick_action_pick_color
        QuickAction.SWAP_COLOR -> Res.string.quick_action_swap_color
        QuickAction.BRUSH_SIZE_INC -> Res.string.quick_action_brush_size_inc
        QuickAction.BRUSH_SIZE_DEC -> Res.string.quick_action_brush_size_dec
        QuickAction.ALPHA_LOCK -> Res.string.quick_action_alpha_lock
        QuickAction.NEW_LAYER -> Res.string.quick_action_new_layer
        QuickAction.DUPLICATE_LAYER -> Res.string.quick_action_duplicate_layer
        QuickAction.MERGE_DOWN -> Res.string.quick_action_merge_down
        QuickAction.CLEAR_LAYER -> Res.string.quick_action_clear_layer
        QuickAction.DISABLE_TOUCH -> Res.string.quick_action_disable_touch
        QuickAction.TOGGLE_QUICK_COLOR -> Res.string.quick_action_toggle_quick_color
        QuickAction.TOGGLE_QUICK_OKLCH -> Res.string.quick_action_toggle_quick_oklch
        QuickAction.TOGGLE_QUICK_LAYER -> Res.string.quick_action_toggle_quick_layer
        QuickAction.PAN -> Res.string.quick_action_pan
        QuickAction.PLUGIN_WINDOW -> Res.string.quick_action_plugin_window
    }

private val QuickAction.iconRes: DrawableResource
    get() = when (this) {
        QuickAction.LOCK_VIEW -> Res.drawable.ic_lock
        QuickAction.FLIP_H -> Res.drawable.ic_flip_horizontal
        QuickAction.FLIP_V -> Res.drawable.ic_flip_vertical
        QuickAction.RESET_VIEW -> Res.drawable.ic_focus_view
        QuickAction.ZOOM_IN -> Res.drawable.ic_zoom_in
        QuickAction.ZOOM_OUT -> Res.drawable.ic_zoom_out
        QuickAction.ROTATE_CCW -> Res.drawable.ic_rotate_ccw
        QuickAction.ROTATE_CW -> Res.drawable.ic_rotate_cw
        QuickAction.UNDO -> Res.drawable.ic_undo
        QuickAction.REDO -> Res.drawable.ic_redo
        QuickAction.TOGGLE_ERASER -> Res.drawable.ic_eraser
        QuickAction.ERASER_MODE -> Res.drawable.ic_eraser_mode
        QuickAction.LAST_TOOL -> Res.drawable.ic_last_tool
        QuickAction.PICK_COLOR -> Res.drawable.ic_picker
        QuickAction.SWAP_COLOR -> Res.drawable.ic_swap_colors
        QuickAction.BRUSH_SIZE_INC -> Res.drawable.ic_plus
        QuickAction.BRUSH_SIZE_DEC -> Res.drawable.ic_minus
        QuickAction.ALPHA_LOCK -> Res.drawable.ic_alpha_lock
        QuickAction.NEW_LAYER -> Res.drawable.ic_square_plus
        QuickAction.DUPLICATE_LAYER -> Res.drawable.ic_copy
        QuickAction.MERGE_DOWN -> Res.drawable.ic_merge_down
        QuickAction.CLEAR_LAYER -> Res.drawable.ic_clear_layer
        QuickAction.DISABLE_TOUCH -> Res.drawable.ic_touch_off
        QuickAction.TOGGLE_QUICK_COLOR -> Res.drawable.ic_palette
        QuickAction.TOGGLE_QUICK_OKLCH -> Res.drawable.ic_oklch
        QuickAction.TOGGLE_QUICK_LAYER -> Res.drawable.ic_quick_layer
        QuickAction.PAN -> Res.drawable.ic_hand
        QuickAction.PLUGIN_WINDOW -> Res.drawable.ic_plugin
    }
