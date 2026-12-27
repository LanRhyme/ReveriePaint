// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.FloatingUiConfig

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

private val studioDefaults = StudioTopAction.entries.map { it.id }

/** The attached bar stays compact. Studio uses the customized bar or the default set when empty. */
fun WorkspaceMode.topBarActions(config: FloatingUiConfig): List<String> = when (this) {
    WorkspaceMode.ATTACHED -> emptyList()
    WorkspaceMode.FLOATING -> config.topBarActionIds
    WorkspaceMode.STUDIO -> config.topBarActionIds.ifEmpty { studioDefaults }
}

/** A retained lazy row may still refer to an action that was already removed. */
fun moveTopBarAction(draft: MutableList<String>, id: String, offset: Int) {
    val from = draft.indexOf(id)
    val to = from + offset
    if (from !in draft.indices || to !in draft.indices || from == to) return
    draft.add(to, draft.removeAt(from))
}
