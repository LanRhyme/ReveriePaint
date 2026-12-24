/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.model.OpacityTarget

internal val PaintViewModel.opacityTarget: OpacityTarget
    get() = OpacityTarget.forTool(currentToolId)

internal val PaintViewModel.toolOpacity: Double
    get() = when (opacityTarget) {
        OpacityTarget.FILL -> fillOpacity
        OpacityTarget.GRADIENT -> gradientState.opacity.toDouble()
        OpacityTarget.BRUSH -> brushOpacity
    }

internal fun PaintViewModel.updateToolOpacity(
    value: Double,
    commit: Boolean = true,
    toolId: String = currentToolId,
) {
    if (!value.isFinite()) return
    val target = OpacityTarget.forTool(toolId)
    // A cancelled slider can deliver its final sample after a shortcut switched tools.
    // applyTool already remembered the old brush. Only persist outstanding tool options here.
    if (toolId != currentToolId) {
        if (commit && target != OpacityTarget.BRUSH) saveToolOptions()
        return
    }
    val opacity = target.clamp(value)
    when (target) {
        OpacityTarget.FILL -> fillOpacity = opacity
        OpacityTarget.GRADIENT -> gradientState.opacity = opacity.toFloat()
        OpacityTarget.BRUSH -> return updateBrushOpacity(opacity, commit)
    }
    if (commit) saveToolOptions()
}
