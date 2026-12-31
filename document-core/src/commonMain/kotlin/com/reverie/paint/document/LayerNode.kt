// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.TypographyConfig

/** Android stroke-layer style. The host stores original paint pixels, independent of typography outlines. */
data class LayerStroke(
    val size: Int = 6,
    val color: Int = 0xff000000.toInt(),
    /** 0 outside, 1 inside, 2 centered on the alpha contour. */
    val position: Int = 0,
    val opacity: Int = 100,
) {
    init {
        valid(size in 1..100 && position in 0..2 && opacity in 0..100)
    }
}

/** Bottom-first, children immediately precede their parent. Clone indices only exist at the transfer boundary. */
enum class LayerKind(val code: Int) {
    Paint(0), Group(1), Fill(2), Clone(3), Adjustment(4), Pattern(5),
    /** An Android paintlayer with a fill marker. Its saved pixels may differ from the last fill color. */
    PaintedFill(6),
    /** A full-resolution paint projection paired with editable Android vector ink. */
    Vector(7),
}

/** Clipping preserves one sibling's alpha. Inheritance preserves the whole lower stack's alpha. */
enum class LayerAlpha(val code: Int) { Normal(0), Clip(1), Inherit(2) }

data class LayerNode(
    val kind: LayerKind = LayerKind.Paint,
    val depth: Int = 0,
    val argument: Int = 0, // Fill ARGB, clone source index, LayerAdjustment code or packed tile width and height.
    val alpha: LayerAlpha = LayerAlpha.Normal,
    /** null means no attached transparency mask. The selected edit target is transient. */
    val maskEnabled: Boolean? = null,
    val maskSelected: Boolean = false,
    val mapping: LayerMapping? = null,
    val maskLocked: Boolean = false,
    /** Empty keeps the default mask label in the current UI language. */
    val maskName: String = "",
    /** Paint pixels remain the saved projection. Only a confirmed text edit regenerates them. */
    val textItems: List<TypographyConfig> = emptyList(),
    /** Coverage outside the saved mask bounds is white unless the mask was inverted. */
    val maskDefaultBlack: Boolean = false,
    /** The attached mask's own opacity byte, independent of the host and stored coverage. */
    val maskOpacity: Int = 255,
    /** A solid generator is a single repeating pixel. Keep its color separate from the packed tile size. */
    val generatorColor: Int? = null,
    /** Attached mask's persistent identity. Older desktop projects have no mask UUID. */
    val maskUuid: String? = null,
    /** Group children blend directly with the parent backdrop instead of an isolated surface. */
    val passThrough: Boolean = false,
    val stroke: LayerStroke? = null,
    /** Original Android group attribute, including legacy single panels and explicit style overrides. */
    val panelJson: String? = null,
) {
    val adjustment get() = kind == LayerKind.Adjustment
    val group get() = kind == LayerKind.Group
    val paint get() = kind == LayerKind.Paint
    val vector get() = kind == LayerKind.Vector
    val canHostKraSelection get() = paint || group
    /** Direct edits preserve the fill tag. Live generators and structural operations have separate rules. */
    val supportsPixelEdits get() = paint || kind == LayerKind.Fill || kind == LayerKind.PaintedFill
    /** A live generator can own an editable mask without exposing its repeated pixels to paint. */
    val supportsTransparencyMask get() = paint || fill || group || vector
    val hasClipboardTarget get() = (hasMask && maskSelected) || (!group && !adjustment)
    val fill get() = kind == LayerKind.Fill || kind == LayerKind.Pattern || kind == LayerKind.PaintedFill
    val needsPatternPng get() = kind == LayerKind.Pattern && generatorColor == null
    val patternWidth get() = if (kind == LayerKind.Pattern) argument ushr 16 else 0
    val patternHeight get() = if (kind == LayerKind.Pattern) argument and 0xffff else 0
    val hasText get() = textItems.isNotEmpty()
    val rasterizable get() = stroke != null || hasText || adjustment || kind == LayerKind.Clone || fill || vector
    val hasMask get() = maskEnabled != null
    val independent get() = paint && alpha == LayerAlpha.Normal && !hasMask && !hasText && stroke == null

    companion object {
        const val MAX_DEPTH = 16
        const val SINGLE_PIXEL_TILE = (1 shl 16) or 1
    }
}

enum class NodeAction(val code: Int) {
    Group(0), Ungroup(1), MoveInto(2), MoveOut(3), AddFill(4), SetFill(5), Clone(6), Rasterize(7),
    MoveAbove(8), MoveBelow(9), DeleteBranches(10), AddPaintAbove(11), AddFillAbove(12), SetAlpha(13),
    AddAdjustment(14), AddAdjustmentAbove(15), SetAdjustment(16), FlattenGroup(17),
    StampVisible(18), StampVisibleAbove(19),
    AddMask(20), SelectMask(21), EnableMask(22), InvertMask(23), ClearMask(24), ApplyMask(25), RemoveMask(26),
    SetBackground(27), LockMask(28), RenameMask(29), SetMaskOpacity(30), SetPassThrough(31),
    AddStroke(32), AddStrokeAbove(33), AddVector(34), AddVectorAbove(35);

    val targetsLayer get() = this == MoveInto || this == MoveAbove || this == MoveBelow
}
