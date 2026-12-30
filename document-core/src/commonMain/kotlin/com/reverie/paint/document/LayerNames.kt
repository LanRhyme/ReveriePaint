// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/** Matching aliases from existing project files. Display names always come from the host resources. */
enum class DefaultLayerName(val legacyZh: String, val legacyEn: String) {
    Paint("颜料图层", "Paint Layer"),
    Group("图层组", "Group"),
    Fill("填充图层", "Fill Layer"),
    Filter("滤镜图层", "Filter Layer"),
    Stroke("描边图层", "Stroke Layer"),
}

/** Preserve numbering across language switches. Zero requests the unnumbered first name for a node type. */
fun nextLayerNumber(
    existing: List<String>,
    base: String,
    type: DefaultLayerName = DefaultLayerName.Paint,
): Int {
    val aliases = setOf(base, type.legacyZh, type.legacyEn).joinToString("|") { Regex.escape(it) }
    val pattern = Regex("""(?:$aliases)\s*(\d*)""", RegexOption.IGNORE_CASE)
    var plain = false
    val used = mutableSetOf<Int>()
    for (name in existing) {
        val suffix = pattern.matchEntire(name.trim())?.groupValues?.get(1) ?: continue
        if (suffix.isEmpty()) plain = true
        suffix.toIntOrNull()?.takeIf { it > 0 }?.let(used::add)
    }
    if (type != DefaultLayerName.Paint && !plain && used.isEmpty()) return 0
    val largest = used.maxOrNull() ?: 0
    if (largest < Int.MAX_VALUE) return largest + 1
    // A manually entered suffix must not wrap the next default name to a negative number.
    return (1..Int.MAX_VALUE).first { it !in used }
}

/** Pre-index Android text records used these two prefixes as a last resort. */
fun isLegacyTextLayerName(name: String): Boolean = name.startsWith("文本") || name.startsWith("Text")

/** Android's generated names before REVP recorded a storyboard track binding. */
fun isLegacyStoryboardLayerName(name: String): Boolean =
    name == "SRT 分镜" || name.startsWith("SRT 分镜 ") ||
        name == "SRT storyboard" || name.startsWith("SRT storyboard ")

/** Android identifies generated decorations by name. Treat renamed artwork as user content. */
enum class PanelDecoration { Fill, Border }

fun panelDecoration(name: String): PanelDecoration? = when (name) {
    "格内填充", "格內填充", "Panel fill", "コマの塗り" -> PanelDecoration.Fill
    "格边框", "格邊框", "Panel border", "コマ枠" -> PanelDecoration.Border
    else -> null
}
