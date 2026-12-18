/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

internal const val BUTTON_DOUBLE_MS = 280L
internal const val BUTTON_HOLD_MS = 450L

internal data class ButtonMapping(
    val click: String = "none",
    val doubleClick: String = "none",
    val hold: String = "none",
    val hover: String = "none",
    val enabled: Boolean = true,
) {
    val temporaryTool: Tool?
        get() = when (hold) {
            "erase" -> Tool.ERASER
            "pan" -> Tool.PAN
            "picker" -> Tool.PICKER
            else -> null
        }

    companion object {
        fun volume(up: Boolean) = ButtonMapping(
            click = "inherit",
            hold = if (up) "brush_size_inc" else "brush_size_dec",
            enabled = false,
        )
    }
}

/** One instance per physical key. Android repeat events never create new presses. */
internal class VolumePress {
    var down = false
        private set
    var holding = false
        private set
    private var pending = false

    fun press(): Boolean {
        if (down) return false
        down = true
        return true
    }

    fun startHold(): Boolean {
        if (!down || holding) return false
        holding = true
        return true
    }

    fun release(mapping: ButtonMapping): String? {
        if (!down) return null
        down = false
        if (holding) {
            holding = false
            return null
        }
        if (mapping.doubleClick == "none") return mapping.click
        pending = !pending
        return if (pending) null else mapping.doubleClick
    }

    fun consumeSingle(): Boolean {
        if (!pending) return false
        pending = false
        return true
    }

    fun reset() {
        down = false
        holding = false
        pending = false
    }
}
