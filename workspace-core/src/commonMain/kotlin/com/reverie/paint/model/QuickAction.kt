// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import com.reverie.paint.model.workspace.StudioTopAction

/** The top bar, floating quick actions and canvas edit menu share the persisted action IDs. */
enum class QuickAction(val id: String) {
    LOCK_VIEW(StudioTopAction.LOCK_VIEW.id),
    FLIP_H(StudioTopAction.FLIP_H.id),
    FLIP_V(StudioTopAction.FLIP_V.id),
    RESET_VIEW(StudioTopAction.RESET_VIEW.id),
    ZOOM_IN(StudioTopAction.ZOOM_IN.id),
    ZOOM_OUT(StudioTopAction.ZOOM_OUT.id),
    ROTATE_CCW(StudioTopAction.ROTATE_CCW.id),
    ROTATE_CW(StudioTopAction.ROTATE_CW.id),
    UNDO("undo"),
    REDO("redo"),
    TOGGLE_ERASER("toggle_eraser"),
    ERASER_MODE("eraser_mode"),
    LAST_TOOL("last_tool"),
    PICK_COLOR(StudioTopAction.PICK_COLOR.id),
    SWAP_COLOR(StudioTopAction.SWAP_COLOR.id),
    BRUSH_SIZE_INC("brush_size_inc"),
    BRUSH_SIZE_DEC("brush_size_dec"),
    ALPHA_LOCK("alpha_lock"),
    NEW_LAYER(StudioTopAction.NEW_LAYER.id),
    DUPLICATE_LAYER("duplicate_layer"),
    MERGE_DOWN("merge_down"),
    CLEAR_LAYER("clear_layer"),
    DISABLE_TOUCH("disable_touch"),
    TOGGLE_QUICK_COLOR("toggle_quick_color"),
    TOGGLE_QUICK_OKLCH("toggle_quick_oklch"),
    TOGGLE_QUICK_LAYER("toggle_quick_layer"),
    PAN("pan"),
    PLUGIN_WINDOW("plugin_window"),
    ;

    companion object {
        fun fromId(id: String): QuickAction? = entries.find { it.id == id }

        val DEFAULT_ACTIONS = listOf(
            UNDO,
            REDO,
            TOGGLE_ERASER,
            PICK_COLOR,
            LOCK_VIEW,
            FLIP_H,
            RESET_VIEW,
            NEW_LAYER,
        )
    }
}
