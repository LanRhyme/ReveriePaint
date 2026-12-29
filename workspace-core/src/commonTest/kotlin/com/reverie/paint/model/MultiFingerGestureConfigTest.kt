// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import com.reverie.paint.model.GestureTrigger.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MultiFingerGestureConfigTest {
    @Test fun defaultTapRowsFollowAndroidOrderAndDoNotDuplicateOtherGestures() {
        val config = GestureConfig()
        assertEquals(config, GestureConfig.deserialize(null))
        assertEquals(
            "two_finger_tap:undo;two_finger_double_tap:none;three_finger_tap:redo;" +
                "three_finger_double_tap:none;four_finger_tap:fullscreen",
            config.serializeMultiFingerTaps(),
        )
        assertEquals(
            GestureConfig.MULTI_FINGER_TAPS,
            GestureConfig.multiFingerBindings(config.serializeMultiFingerTaps()).keys.toList(),
        )
        for (trigger in GestureConfig.MULTI_FINGER_TAPS) {
            for (action in GestureConfig.TRIGGER_SUPPORTED_ACTIONS.getValue(trigger)) {
                val updated = config.withTriggerMapping(trigger, action)
                val bindings = GestureConfig.multiFingerBindings(updated.serializeMultiFingerTaps())
                assertEquals(action, bindings[trigger])
                assertEquals(updated, GestureConfig.deserialize(updated.serialize()))
            }
        }
    }

    @Test fun disablingATapReactivatesOnlyItsOwnSavedDoubleTapAndHold() {
        val config = GestureConfig()
            .withTriggerMapping(TWO_FINGER_DOUBLE_TAP, GestureAction.RESET_ROTATION)
            .withTriggerMapping(THREE_FINGER_DOUBLE_TAP, GestureAction.FIT_CANVAS)
        assertTrue(config.isTapConflict(TWO_FINGER_DOUBLE_TAP))
        assertTrue(config.isTapConflict(TWO_FINGER_LONG_PRESS))
        assertFalse(config.isTapConflict(FOUR_FINGER_TAP))
        val changed = config.withTriggerMapping(TWO_FINGER_TAP, GestureAction.NONE)
        assertNull(changed.getActionForTrigger(TWO_FINGER_TAP))
        assertFalse(changed.isTapConflict(TWO_FINGER_DOUBLE_TAP))
        assertFalse(changed.isTapConflict(TWO_FINGER_LONG_PRESS))
        assertTrue(changed.isTapConflict(THREE_FINGER_DOUBLE_TAP))
        assertTrue(changed.isTapConflict(THREE_FINGER_LONG_PRESS))
        assertEquals(GestureAction.RESET_ROTATION, changed.getActionForTrigger(TWO_FINGER_DOUBLE_TAP))
        assertTrue(config.withTriggerMapping(TWO_FINGER_TAP, GestureAction.TOGGLE_ERASER)
            .isTapConflict(TWO_FINGER_DOUBLE_TAP))
    }

    @Test fun sparseRestoresKeepTheLastSupportedBindingInEitherDirection() {
        val encoded = "two_finger_tap:none;toggle_eraser:two_finger_tap;two_finger_tap:future;" +
            "three_finger_tap:quick_menu;three_finger_double_tap:invalid:fit_canvas;four_finger_tap:rotate_hold;" +
            "single_finger_double_tap:none;fit_canvas:quick_pinch;two_finger_double_tap:none"
        assertEquals(
            mapOf(TWO_FINGER_TAP to GestureAction.TOGGLE_ERASER, TWO_FINGER_DOUBLE_TAP to GestureAction.NONE),
            GestureConfig.multiFingerBindings(encoded),
        )
        assertTrue(GestureConfig.multiFingerBindings(null).isEmpty())
        // Android's full restore keeps legacy actions and falls back for invalid hold mappings.
        val android = GestureConfig.deserialize("quick_menu:three_finger_tap;four_finger_tap:rotate_hold")
        assertEquals(GestureAction.QUICK_MENU, android.getActionForTrigger(THREE_FINGER_TAP))
        assertEquals(GestureAction.FULLSCREEN, android.getActionForTrigger(FOUR_FINGER_TAP))
    }
}
