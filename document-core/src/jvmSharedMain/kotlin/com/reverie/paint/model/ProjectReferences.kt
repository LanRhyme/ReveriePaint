/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import java.io.File

/** Local-only limits and path matching; no project format or binary protocol. */
object ProjectReferences {
    const val MAX_IMAGES = MAX_REFERENCE_IMAGES
    const val MAX_BYTES = 64 * 1024 * 1024

    fun validState(state: ReferenceViewState): ReferenceViewState =
        if (state.tab in 0..1 &&
            state.zoom.isFinite() && state.zoom in .02f..128f &&
            state.rotation.isFinite() && state.panX.isFinite() && state.panY.isFinite() &&
            state.canvasZoom.isFinite() && state.canvasZoom in .02f..128f &&
            state.canvasRotation.isFinite() && state.canvasPanX.isFinite() && state.canvasPanY.isFinite()
        ) state
        else ReferenceViewState()

    fun movedPath(path: String, source: String, target: String): String? = when {
        path == source -> target
        path.startsWith(source + File.separator) -> target + path.removePrefix(source)
        else -> null
    }
}
