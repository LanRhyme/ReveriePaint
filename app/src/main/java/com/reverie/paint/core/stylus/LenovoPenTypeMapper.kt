/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.core.canonicalBrushGroupId
import com.reverie.paint.core.brushstore.PaintOpIds

/**
 * Maps ReveriePaint brush/tool inputs to Lenovo ZUI continuous haptic pen types.
 *
 * All string inputs are matched case-insensitively after trimming. Blank or
 * unknown values are handled defensively and fall back to
 * [LenovoPenHapticType.BALL_POINT_PEN].
 *
 * Mapping order and rules:
 * 1. Eraser: `isEraser`, `eraserMode`, eraser tool/group, or an eraser-named brush.
 * 2. Calligraphy: toolbar/group/name/engine mentioning calligraphy, \u4e66\u6cd5 or \u6bdb\u7b14.
 * 3. Marker/highlighter: marker group or marker/highlighter/\u8367\u5149\u7b14/\u9a6c\u514b\u7b14 names.
 * 4. Fountain pen: fountain/\u94a2\u7b14 names, standalone `pen` preset names,
 *    `ink_pen` tool, or fountain engine.
 * 5. Pencil: pencil/sketch groups, pencil/\u94c5\u7b14/charcoal/\u70ad\u7b14/sketch/\u901f\u5199 names,
 *    or the sketch engine.
 * 6. Watercolor: watercolor group or watercolor/\u6c34\u5f69 names -> chisel marker (34).
 * 7. Ink/ballpoint: ink group or ballpoint/gel/\u4e2d\u6027\u7b14/\u5706\u73e0\u7b14/\u7b7e\u5b57\u7b14 names.
 * 8. Paint tools: paint/texture/stamp/blend groups or paint-like names -> chisel marker (34).
 * 9. Art tools: fx/pixel/shape groups, art/fx names, or effect engines -> Lenovo pen (36).
 * 10. Everything else, including basic/unknown brushes, maps to ballpoint pen.
 *
 * ZUI art pen (42) and paint pen (45) are accepted by the service but produce no
 * haptic feedback on current Lenovo firmware, so these brushes fall back to the
 * verified marker (34) and Lenovo pen (36) profiles instead.
 *
 * Legacy localized group names are normalized through [canonicalBrushGroupId]
 * before matching. Engine IDs are compared against [PaintOpIds] canonical IDs.
 */
fun mapLenovoPenHapticType(
    isEraser: Boolean,
    toolId: String,
    paintOpId: String,
    brushGroup: String,
    brushName: String,
    eraserMode: Boolean = false,
): LenovoPenHapticType {
    val tool = toolId.trim().lowercase()
    val group = canonicalBrushGroupId(brushGroup.trim()).trim().lowercase()
    val op = PaintOpIds.canonical(paintOpId).lowercase()
    val name = brushName.trim().lowercase()

    if (isEraser || eraserMode || tool == "eraser" || group == BrushGroupIds.ERASER ||
        anyFieldContains(ERASER_KEYWORDS, name, op)
    ) {
        return LenovoPenHapticType.ERASER
    }

    if (anyFieldContains(CALLIGRAPHY_KEYWORDS, group, tool, op, name)) {
        return LenovoPenHapticType.CALLIGRAPHY_PEN
    }

    if (group == BrushGroupIds.MARKER || anyFieldContains(MARKER_KEYWORDS, group, name)) {
        return LenovoPenHapticType.CHISEL_MARKER
    }

    if (tool == "ink_pen" ||
        anyFieldContains(FOUNTAIN_KEYWORDS, group, tool, op, name) ||
        isFountainPenName(group, name)
    ) {
        return LenovoPenHapticType.LENOVO_PEN
    }

    if (group == BrushGroupIds.PENCIL || group == BrushGroupIds.SKETCH ||
        anyFieldContains(PENCIL_KEYWORDS, group, tool, op, name)
    ) {
        return LenovoPenHapticType.PENCIL
    }

    if (group == BrushGroupIds.WATERCOLOR ||
        anyFieldContains(WATERCOLOR_KEYWORDS, group, op, name)
    ) {
        return LenovoPenHapticType.CHISEL_MARKER
    }

    if (group == BrushGroupIds.INK || anyFieldContains(BALLPOINT_KEYWORDS, group, op, name)) {
        return LenovoPenHapticType.BALL_POINT_PEN
    }

    if (group in PAINT_GROUPS || anyFieldContains(PAINT_NAME_KEYWORDS, name)) {
        return LenovoPenHapticType.CHISEL_MARKER
    }

    if (group in ART_GROUPS || containsWholeWord(name, "art") || containsWholeWord(name, "fx") ||
        anyFieldContains(ART_KEYWORDS, name)
    ) {
        return LenovoPenHapticType.LENOVO_PEN
    }

    if (op in PAINT_OPS) return LenovoPenHapticType.CHISEL_MARKER
    if (op in ART_OPS) return LenovoPenHapticType.LENOVO_PEN

    return LenovoPenHapticType.BALL_POINT_PEN
}

private val ERASER_KEYWORDS = arrayOf("eraser", "\u6a61\u76ae")
private val CALLIGRAPHY_KEYWORDS = arrayOf("calligraphy", "\u4e66\u6cd5", "\u6bdb\u7b14")
private val MARKER_KEYWORDS = arrayOf("marker", "highlighter", "\u8367\u5149\u7b14", "\u9a6c\u514b\u7b14")
private val FOUNTAIN_KEYWORDS = arrayOf("fountain", "\u94a2\u7b14")
private val PENCIL_KEYWORDS = arrayOf("pencil", "\u94c5\u7b14", "charcoal", "\u70ad\u7b14", "sketch", "\u901f\u5199")
private val WATERCOLOR_KEYWORDS = arrayOf("watercolor", "watercolour", "water color", "\u6c34\u5f69")
private val BALLPOINT_KEYWORDS = arrayOf(
    "ballpoint", "ball point", "gel pen", "gelpen", "rollerball",
    "\u4e2d\u6027\u7b14", "\u5706\u73e0\u7b14", "\u7b7e\u5b57\u7b14",
)
private val PAINT_NAME_KEYWORDS = arrayOf(
    "impasto", "\u539a\u6d82", "smudge", "\u6d82\u62b9", "airbrush", "\u55b7\u67aa", "spray", "\u55b7\u6e85",
    "texture", "\u7eb9\u7406", "stamp", "\u5370\u7ae0",
)
private val ART_KEYWORDS = arrayOf("art pen", "artpen", "\u827a\u672f", "\u7279\u6548")

private val PAINT_GROUPS = setOf(
    BrushGroupIds.PAINT,
    BrushGroupIds.TEXTURE,
    BrushGroupIds.STAMP,
    BrushGroupIds.BLEND,
)

private val ART_GROUPS = setOf(
    BrushGroupIds.FX,
    BrushGroupIds.PIXEL,
    BrushGroupIds.SHAPE,
)

private val PAINT_OPS = setOf(
    PaintOpIds.COLOR_SMUDGE,
    PaintOpIds.SPRAY,
    PaintOpIds.HAIRY,
    PaintOpIds.HATCHING,
    PaintOpIds.PARTICLE,
)

private val ART_OPS = setOf(
    PaintOpIds.DEFORM,
    PaintOpIds.DUPLICATE,
    PaintOpIds.FILTER,
    PaintOpIds.GRID,
    PaintOpIds.TANGENT_NORMAL,
    PaintOpIds.EXPERIMENT,
)

private fun anyFieldContains(keywords: Array<String>, vararg texts: String): Boolean =
    texts.any { text -> keywords.any { text.contains(it) } }

/**
 * Raw built-in preset names are ASCII file basenames (e.g. `d)_Ink-4_Pen_Rough`,
 * `Layout_pen`) and do not carry the localized `钢笔` suffix.
 * Match a standalone `pen` word without misclassifying `Pencil`, `Gel Pen`, `Ballpoint Pen`,
 * or art-pen names such as `Pixel Art Pen`.
 */
private fun isFountainPenName(group: String, name: String): Boolean {
    if (group == BrushGroupIds.PENCIL || group == BrushGroupIds.SKETCH) return false
    if (anyFieldContains(BALLPOINT_KEYWORDS, name)) return false
    if (anyFieldContains(ART_KEYWORDS, name) ||
        containsWholeWord(name, "art") ||
        containsWholeWord(name, "fx")
    ) {
        return false
    }
    return containsWholeWord(name, "pen")
}

private fun containsWholeWord(text: String, word: String): Boolean {
    var fromIndex = 0
    while (true) {
        val index = text.indexOf(word, fromIndex)
        if (index < 0) return false
        val beforeOk = index == 0 || !text[index - 1].isLetterOrDigit()
        val end = index + word.length
        val afterOk = end == text.length || !text[end].isLetterOrDigit()
        if (beforeOk && afterOk) return true
        fromIndex = index + 1
    }
}
