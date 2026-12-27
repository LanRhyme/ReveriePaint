// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

/** Default order only. Keep the persisted Android action IDs independent of enum names and key bindings. */
enum class StudioTopAction(val id: String) {
    RESET_VIEW("reset_view"),
    ZOOM_OUT("zoom_out"),
    ZOOM_IN("zoom_in"),
    ROTATE_CCW("rotate_ccw"),
    ROTATE_CW("rotate_cw"),
    FLIP_H("flip_h"),
    FLIP_V("flip_v"),
    LOCK_VIEW("lock_view"),
    PICK_COLOR("pick_color"),
    SWAP_COLOR("swap_color"),
    NEW_LAYER("new_layer"),
}
