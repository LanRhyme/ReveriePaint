// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/** Bottom-first, children immediately precede their parent. Clone indices only exist at the transfer boundary. */
enum class LayerKind(val code: Int) { Paint(0), Group(1), Fill(2), Clone(3) }

/** Clipping preserves one sibling's alpha. Inheritance preserves the whole lower stack's alpha. */
enum class LayerAlpha(val code: Int) { Normal(0), Clip(1), Inherit(2) }

data class LayerNode(
    val kind: LayerKind = LayerKind.Paint,
    val depth: Int = 0,
    val argument: Int = 0, // Straight ARGB for a fill, source index for a clone.
    val alpha: LayerAlpha = LayerAlpha.Normal,
) {
    val group get() = kind == LayerKind.Group
    val paint get() = kind == LayerKind.Paint
    val independent get() = paint && alpha == LayerAlpha.Normal

    companion object {
        const val MAX_DEPTH = 16
    }
}

enum class NodeAction(val code: Int) {
    Group(0), Ungroup(1), MoveInto(2), MoveOut(3), AddFill(4), SetFill(5), Clone(6), Rasterize(7),
    MoveAbove(8), MoveBelow(9), DeleteBranches(10), AddPaintAbove(11), AddFillAbove(12), SetAlpha(13);

    val targetsLayer get() = this == MoveInto || this == MoveAbove || this == MoveBelow
}
