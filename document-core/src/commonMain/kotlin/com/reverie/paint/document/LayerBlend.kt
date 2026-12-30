// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/**
 * Canonical Krita identifiers. Ordinals are the five-bit BlendMode wire values in DesktopRaster.h.
 * Preserve the original nine portable slots. File keys are exact, never approximated by similar names.
 */
enum class LayerBlend(val id: String, internal val ora: String, val psd: String? = null) {
    Normal("normal", "svg:src-over", "norm"),
    Darken("darken", "svg:darken", "dark"),
    Multiply("multiply", "svg:multiply", "mul "),
    Lighten("lighten", "svg:lighten", "lite"),
    Screen("screen", "svg:screen", "scrn"),
    Overlay("overlay", "svg:overlay", "over"),
    HardLight("hard_light", "svg:hard-light", "hLit"),
    Difference("diff", "svg:difference", "diff"),
    Exclusion("exclusion", "krita:exclusion", "smud"),
    Erase("erase", "svg:dst-out"),
    Burn("burn", "svg:color-burn", "idiv"),
    LinearBurn("linear_burn", "krita:linear_burn", "lbrn"),
    Dodge("dodge", "svg:color-dodge", "div "),
    LinearDodge("linear_dodge", "krita:linear_dodge", "lddg"),
    Add("add", "svg:plus"),
    LuminositySai("luminosity_sai", "krita:luminosity_sai"),
    Glow("glow", "krita:glow"),
    // This is Krita's Photoshop curve. svg:soft-light is a different operation.
    SoftLight("soft_light", "krita:soft_light", "sLit"),
    VividLight("vivid_light", "krita:vivid_light", "vLit"),
    PinLight("pin_light", "krita:pin_light", "pLit"),
    LinearLight("linear light", "krita:linear light", "lLit"),
    Subtract("subtract", "krita:subtract", "fsub"),
    Divide("divide", "krita:divide", "fdiv"),
    Hue("hue", "svg:hue", "hue "),
    Saturation("saturation", "svg:saturation", "sat "),
    Color("color", "svg:color", "colr"),
    // PSD "lum " and SVG luminosity map to Krita luminize, not HSV value.
    Value("value", "krita:value");

    val menuId get() = if (this == Difference) "difference" else id

    /** PSD user masks store coverage, a default and a disabled flag, but no separate name or lock. */
    fun canWritePsd(node: LayerNode, colorLabel: Int = 0, opacity: Int = 255) =
        // Photoshop can attenuate a pass-through group. Android ignores its stored opacity and mode.
        (!node.passThrough || node.group && this == Normal && opacity == 255) &&
            psd != null && psdColorLabel(colorLabel) != null && (node.paint || node.group) &&
            node.alpha == LayerAlpha.Normal && !node.hasText && node.stroke == null && node.panelJson == null &&
            (!node.hasMask || !node.passThrough && !node.maskLocked && node.maskName.isEmpty() && node.maskOpacity == 255)

    companion object {
        val portable: List<LayerBlend> = entries
        private val byId = entries.associateBy { it.id }
        fun fromId(id: String) = byId[blendMode(id)]
    }
}

/** All portable blend IDs are native to Krita. Single-sibling clipping is app-specific.
 * Android assumes white outside a mask and Krita 5.2 ignores the mask opacity attribute. */
fun LayerBlend.canWriteKra(node: LayerNode): Boolean =
    (node.paint || node.group || node.kind == LayerKind.Clone) && !node.hasText && node.stroke == null &&
        node.panelJson == null &&
        node.alpha != LayerAlpha.Clip &&
        !node.maskDefaultBlack && node.maskOpacity == 255 &&
        (!node.hasMask || node.paint || node.group && !node.passThrough)

internal val compositeOps = LayerBlend.entries.associate { it.id to it.ora }
internal val blendModes = LayerBlend.entries.associate { it.ora to it.id } +
    ("svg:exclusion" to LayerBlend.Exclusion.id) // Older desktop projects.
/** PSD has gray at 7. ReveriePaint has brown at 7 and gray at 8. */
internal fun psdColorLabel(label: Int): Int? = when (label) {
    in 0..6 -> label
    8 -> 7
    else -> null
}

internal val psdBlends = LayerBlend.entries.mapNotNull { blend -> blend.psd?.let { it to blend.id } }.toMap()

internal fun blendMode(id: String): String = if (id == "difference") "diff" else id
