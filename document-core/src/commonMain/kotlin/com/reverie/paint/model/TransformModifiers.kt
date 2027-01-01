// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

private const val CONTROL = 3
private const val ALT = 12
private const val SHIFT = 48

enum class TransformModifier(internal val bit: Int, internal val group: Int) {
    ControlLeft(1, CONTROL), ControlRight(2, CONTROL), AltLeft(4, ALT), AltRight(8, ALT),
    ShiftLeft(16, SHIFT), ShiftRight(32, SHIFT),
}

/** A tablet may report modifier metadata without key events, or omit it even while the keyboard is held. */
class TransformModifiers {
    private var held = 0
    private var reported = 0
    val ctrl get() = (held or reported) and CONTROL != 0
    val alt get() = (held or reported) and ALT != 0
    val shift get() = (held or reported) and SHIFT != 0

    fun report(ctrl: Boolean, alt: Boolean, shift: Boolean) {
        reported = (if (ctrl) CONTROL else 0) or (if (alt) ALT else 0) or (if (shift) SHIFT else 0)
    }

    /** Apply after [report]. Generic flags on release may describe the old chord. Preserve the other side. */
    fun change(key: TransformModifier, down: Boolean) {
        held = if (down) held or key.bit else held and key.bit.inv()
        reported = reported and key.group.inv()
    }

    fun endMotion() {
        reported = 0
    }

    fun clear() {
        held = 0
        endMotion()
    }
}
