// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Android's canonical action IDs and key spellings. Each host still registers only its supported actions. */
fun toolShortcutDefaults(bindingId: String): List<String> = when (bindingId) {
    "tool_brush" -> listOf("B")
    "tool_eraser" -> listOf("E")
    "tool_smudge" -> listOf("S")
    "tool_fill" -> listOf("G")
    "tool_gradient" -> listOf("LeftShift + G")
    "tool_select_rect" -> listOf("M")
    "tool_lasso" -> listOf("L")
    "tool_magicwand" -> listOf("W")
    "tool_transform" -> listOf("V", "LeftCtrl + T")
    "tool_crop" -> listOf("C")
    "tool_picker" -> listOf("I")
    "tool_text" -> listOf("T")
    "tool_pan" -> listOf("H")
    "tool_zoom" -> listOf("Z")
    else -> emptyList()
}

const val ROTATE_CANVAS_CCW_SHORTCUT = "LeftShift + R"
const val MIRROR_CANVAS_SHORTCUT = "LeftShift + H"
const val OPACITY_INCREASE_SHORTCUT = "LeftCtrl + ]"
const val OPACITY_DECREASE_SHORTCUT = "LeftCtrl + ["
const val TOGGLE_ERASER_SHORTCUT = "PageDown"
