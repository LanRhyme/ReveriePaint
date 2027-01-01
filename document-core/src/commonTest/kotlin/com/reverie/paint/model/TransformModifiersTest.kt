// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class TransformModifiersTest {
    @Test fun pointerOnlyModifiersExpireButKeyDownSurvivesUntilTheOtherSideIsReleased() {
        val pairs = listOf(
            TransformModifier.ControlLeft to TransformModifier.ControlRight,
            TransformModifier.AltLeft to TransformModifier.AltRight,
            TransformModifier.ShiftLeft to TransformModifier.ShiftRight,
        )
        for ((i, pair) in pairs.withIndex()) for (first in listOf(pair.first, pair.second)) {
            val keys = TransformModifiers()
            val second = if (first == pair.first) pair.second else pair.first
            fun active() = listOf(keys.ctrl, keys.alt, keys.shift)
            keys.report(true, true, true)
            assertTrue(active().all { it })
            keys.change(first, true)
            keys.change(second, true)
            keys.endMotion()
            assertEquals(List(3) { it == i }, active())
            keys.change(first, false)
            keys.report(false, false, false)
            assertTrue(active()[i])
            keys.report(true, true, true)
            keys.change(second, false)
            assertEquals(List(3) { it != i }, active())
            keys.change(first, true)
            keys.clear()
            assertTrue(active().none { it })
        }
    }
}
