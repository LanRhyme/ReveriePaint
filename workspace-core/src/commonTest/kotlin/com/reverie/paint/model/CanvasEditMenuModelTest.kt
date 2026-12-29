// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.atan2
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CanvasEditMenuModelTest {
    @Test fun clipboardOrderAndCapabilitiesRemainIndependentOfTheFloatingToolbar() {
        val menu = CanvasEditAction.decode(null)
        assertEquals("cut,copy,paste", CanvasEditAction.encode(menu))
        assertEquals(listOf(2, 1, 4), menu.filterIsInstance<CanvasEditAction.Clipboard>().map { it.capability })
        assertEquals(menu, CanvasEditAction.decode(" ,obsolete,quick:future"))
        assertEquals(
            listOf("undo", "redo", "toggle_eraser", "pick_color", "lock_view", "flip_h", "reset_view", "new_layer"),
            QuickAction.DEFAULT_ACTIONS.map { it.id },
        )
    }

    @Test fun mixedActionsAcrossPagesSurviveRoundTripAndKeepTheFirstOccurrence() {
        val actions = CanvasEditAction.available.reversed()
        assertTrue(actions.size > 6)
        val encoded = CanvasEditAction.encode(actions)
        assertEquals(actions, CanvasEditAction.decode("future, $encoded, $encoded "))
        val custom = "paste,quick:undo,quick:alpha_lock,copy,quick:reset_view,quick:redo,cut"
        assertEquals(custom, CanvasEditAction.encode(CanvasEditAction.decode(custom)))
        for (action in QuickAction.entries) assertEquals(action, QuickAction.fromId(action.id))
    }

    @Test fun aSlideThroughEachCapsuleSelectsItsOwnSlotOnFullAndPartialPages() {
        for (count in 1..6) {
            val offsets = QuickMenuLayout.getSlotOffsets(count)
            assertEquals(count, offsets.size)
            offsets.forEachIndexed { index, slot ->
                val degrees = (atan2(slot.yRatio, slot.xRatio) * 180.0 / PI).toFloat()
                for (turn in listOf(-360f, 0f, 360f)) {
                    assertEquals(index, QuickMenuLayout.findHoverIndex(degrees + turn, count))
                }
            }
        }
        assertEquals(-1, QuickMenuLayout.findHoverIndex(0f, 0))
        assertTrue(QuickMenuLayout.getSlotOffsets(0).isEmpty())
    }

    @Test fun fallbackLayoutForAnExtendedMenuStartsAtTwelveOClock() {
        val slot = QuickMenuLayout.getSlotOffsets(7).first()
        assertEquals(0f, slot.xRatio, .00001f)
        assertEquals(-1f, slot.yRatio)
    }
}
