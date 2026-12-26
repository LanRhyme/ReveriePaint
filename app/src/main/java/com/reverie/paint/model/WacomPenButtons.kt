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
        fun matches(name: String?, model: String): Boolean =
            name?.contains("Wacom HID 422", ignoreCase = true) == true ||
                name?.contains("Wacom Pro Pen 3", ignoreCase = true) == true ||
                (model.contains("MovinkPad", ignoreCase = true) &&
                    (name.isNullOrBlank() || name.equals("Virtual", true) || name.contains("Wacom", true)))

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
    var active: GenericButtonKind? = null
        private set

    fun onKey(code: Int, down: Boolean) {
        val bit = when (code) {
            GenericStylusProtocol.KEYCODE_STYLUS_BUTTON_PRIMARY -> BUTTON_STYLUS_PRIMARY
            GenericStylusProtocol.KEYCODE_STYLUS_BUTTON_SECONDARY -> BUTTON_STYLUS_SECONDARY
            else -> return
        }
        keys = if (down) keys or bit else keys and bit.inv()
        active = preview(motion)
    }

    fun onMotion(bits: Int) {
        motion = bits
        active = preview(bits)
    }

    /** Keep the chord latched through staggered releases and duplicate key/motion reports. */
    fun preview(bits: Int): GenericButtonKind? {
        val mask = keys or bits
        return when {
            mask == 0 -> null
            mask == STYLUS_SPECIFIC_MASK || active == GenericButtonKind.TERTIARY -> GenericButtonKind.TERTIARY
            mask == BUTTON_STYLUS_PRIMARY -> GenericButtonKind.PRIMARY
            else -> GenericButtonKind.SECONDARY
        }
    }

    fun reset() {
        keys = 0
        motion = 0
        active = null
    }
}
