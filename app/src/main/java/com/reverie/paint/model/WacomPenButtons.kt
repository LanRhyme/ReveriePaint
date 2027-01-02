/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.reverie.paint.model

import com.reverie.paint.model.GenericStylusProtocol.ACTION_BUTTON_PRESS
import com.reverie.paint.model.GenericStylusProtocol.ACTION_BUTTON_RELEASE
import com.reverie.paint.model.GenericStylusProtocol.BUTTON_SECONDARY
import com.reverie.paint.model.GenericStylusProtocol.BUTTON_STYLUS_PRIMARY
import com.reverie.paint.model.GenericStylusProtocol.BUTTON_STYLUS_SECONDARY
import com.reverie.paint.model.GenericStylusProtocol.BUTTON_TERTIARY
import com.reverie.paint.model.GenericStylusProtocol.STYLUS_SPECIFIC_MASK

/** Pro Pen 3 can report barrel 3 as a chord (#364, #377) or directly as BUTTON_TERTIARY (#400). */
internal class WacomPenButtons {
    companion object {
        fun isProPen(name: String?): Boolean =
            name?.contains("Wacom HID 422", ignoreCase = true) == true ||
                name?.contains("Wacom Pro Pen 3", ignoreCase = true) == true

        fun matches(name: String?, model: String, detectedPen: String? = null): Boolean {
            if (isProPen(name)) return true
            val movink = model.contains("MovinkPad", ignoreCase = true) ||
                model.startsWith("DTHA140", ignoreCase = true)
            if (name.isNullOrBlank() || name.equals("Virtual", true)) return movink || isProPen(detectedPen)
            return movink && name.contains("Wacom", ignoreCase = true)
        }

        private fun motionBits(bits: Int, stylusReport: Boolean): Int {
            // Stylus reports take precedence over their mouse mirrors (0x22 and 0x44).
            if (stylusReport) return bits and STYLUS_SPECIFIC_MASK
            // Preserve 0x04 as a separate bit, even on the very first event from this pen.
            val primary = if (bits and BUTTON_SECONDARY != 0) BUTTON_STYLUS_PRIMARY else 0
            return primary or (bits and BUTTON_TERTIARY)
        }
    }

    private var keys = 0
    private var motion = 0
    private var pressedButtons = 0
    private var secondaryMirror = false
    var active: GenericButtonKind? = null
        private set

    fun onKey(code: Int, down: Boolean) {
        val bit = when (code) {
            GenericStylusProtocol.KEYCODE_STYLUS_BUTTON_PRIMARY -> BUTTON_STYLUS_PRIMARY
            GenericStylusProtocol.KEYCODE_STYLUS_BUTTON_SECONDARY -> BUTTON_STYLUS_SECONDARY
            GenericStylusProtocol.KEYCODE_STYLUS_BUTTON_TERTIARY -> BUTTON_TERTIARY
            else -> return
        }
        keys = if (down) keys or bit else keys and bit.inv()
        active = classify(motion)
    }

    fun onMotion(state: Int, action: Int = 0, button: Int = 0) {
        decode(state, action, button, commit = true)
    }

    /** A tip-down may query the held tool before the same event reaches the button handler. */
    fun preview(state: Int, action: Int = 0, button: Int = 0): GenericButtonKind? =
        decode(state, action, button, commit = false)

    private fun decode(state: Int, action: Int, button: Int, commit: Boolean): GenericButtonKind? {
        val raw = when (action) {
            ACTION_BUTTON_PRESS -> state or button
            ACTION_BUTTON_RELEASE -> state and button.inv()
            else -> state
        }
        // A mirrored 0x44 can lose its 0x40 before the mouse bit clears. Keep it on side 2.
        val mirror = raw and BUTTON_TERTIARY != 0 &&
            (secondaryMirror || (state or button) and BUTTON_STYLUS_SECONDARY != 0)
        val stylusReport = (state or button) and STYLUS_SPECIFIC_MASK != 0 || secondaryMirror
        val snapshot = motionBits(if (mirror) raw or BUTTON_STYLUS_SECONDARY else raw, stylusReport)
        val edge = motionBits(button, stylusReport)
        // Some reports carry only the changed button. Preserve explicit downs until their matching ups.
        val pressed = when {
            action == ACTION_BUTTON_PRESS && edge != 0 -> pressedButtons or edge
            action == ACTION_BUTTON_RELEASE && edge != 0 -> pressedButtons and edge.inv()
            else -> pressedButtons and snapshot
        }
        val bits = snapshot or pressed
        // A release reporting the other button still down also proves that the two overlapped.
        val released = if (action == ACTION_BUTTON_RELEASE) edge else 0
        val next = classify(bits, released)
        if (commit) {
            secondaryMirror = mirror
            pressedButtons = pressed
            motion = bits
            active = next
        }
        return next
    }

    private fun classify(bits: Int, released: Int = 0): GenericButtonKind? {
        val mask = keys or bits
        // Wacom can split a single continuous press across two nonzero samples (#377).
        // A neutral sample ends the interval immediately, even between two rapid clicks.
        val seen = if (bits == 0) mask else mask or motion or released
        return when {
            mask == 0 -> null
            seen and BUTTON_TERTIARY != 0 || seen == STYLUS_SPECIFIC_MASK ||
                active == GenericButtonKind.TERTIARY -> GenericButtonKind.TERTIARY
            mask == BUTTON_STYLUS_PRIMARY -> GenericButtonKind.PRIMARY
            else -> GenericButtonKind.SECONDARY
        }
    }

    fun reset() {
        keys = 0
        motion = 0
        pressedButtons = 0
        secondaryMirror = false
        active = null
    }
}
