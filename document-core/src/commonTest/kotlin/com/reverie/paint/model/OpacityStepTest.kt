// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals

class OpacityStepTest {
    @Test fun keyboardStepsStayOnWholePercentagesAcrossFloatAndDoublePreferences() {
        for (target in OpacityTarget.entries) {
            var value = 1.0
            for (step in 9 downTo 1) {
                value = target.stepped(value.toFloat().toDouble(), increase = false)
                assertEquals(step / 10.0, value)
            }
            for (step in 2..10) {
                value = target.stepped(value, increase = true)
                assertEquals(step / 10.0, value)
            }
            assertEquals(0.01, target.stepped(0.05, increase = false))
            assertEquals(1.0, target.stepped(0.98, increase = true))
        }
    }

    @Test fun fractionalSliderValuesKeepTheirOffset() {
        for (target in OpacityTarget.entries) {
            assertEquals(0.3375, target.stepped(0.4375, increase = false), 1e-12)
            assertEquals(0.5375, target.stepped(0.4375, increase = true), 1e-12)
        }
    }
}
