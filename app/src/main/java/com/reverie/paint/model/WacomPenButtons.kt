/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.reverie.paint.model

import com.reverie.paint.model.GenericStylusProtocol.ACTION_BUTTON_PRESS
import com.reverie.paint.model.GenericStylusProtocol.ACTION_BUTTON_RELEASE
import com.reverie.paint.model.GenericStylusProtocol.BUTTON_SECONDARY
import com.reverie.paint.model.GenericStylusProtocol.BUTTON_STYLUS_PRIMARY
import com.reverie.paint.model.GenericStylusProtocol.BUTTON_STYLUS_SECONDARY
import com.reverie.paint.model.GenericStylusProtocol.BUTTON_TERTIARY
import com.reverie.paint.model.GenericStylusProtocol.STYLUS_SPECIFIC_MASK

/** Pro Pen 3 on MovinkPad reports barrel 3 as overlapping 308 + 309 (#364). */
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

        fun motionBits(state: Int, action: Int, button: Int): Int {
            val bits = when (action) {
                ACTION_BUTTON_PRESS -> state or button
                ACTION_BUTTON_RELEASE -> state and button.inv()
                else -> state
            }
            // Some drivers mirror the stylus bits into mouse bits on the same report.
            if ((bits or button) and STYLUS_SPECIFIC_MASK != 0) return bits and STYLUS_SPECIFIC_MASK
            return (bits and (BUTTON_SECONDARY or BUTTON_TERTIARY)) shl 4
        }
    }

    private var keys = 0
    private var motion = 0
    private var pressedButtons = 0
    var active: GenericButtonKind? = null
        private set

    fun onKey(code: Int, down: Boolean) {
        val bit = when (code) {
            GenericStylusProtocol.KEYCODE_STYLUS_BUTTON_PRIMARY -> BUTTON_STYLUS_PRIMARY
            GenericStylusProtocol.KEYCODE_STYLUS_BUTTON_SECONDARY -> BUTTON_STYLUS_SECONDARY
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
        val snapshot = motionBits(state, action, button)
        val edge = if (state and STYLUS_SPECIFIC_MASK != 0) {
            button and STYLUS_SPECIFIC_MASK
        } else {
            motionBits(button, 0, 0)
        }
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
            seen == STYLUS_SPECIFIC_MASK || active == GenericButtonKind.TERTIARY -> GenericButtonKind.TERTIARY
            mask == BUTTON_STYLUS_PRIMARY -> GenericButtonKind.PRIMARY
            else -> GenericButtonKind.SECONDARY
        }
    }

    fun reset() {
        keys = 0
        motion = 0
        pressedButtons = 0
        active = null
    }
}
