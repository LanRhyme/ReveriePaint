/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

import android.view.InputDevice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LenovoStylusAdapterTest {

    @Test
    fun `lenovo mouse is not treated as connected stylus`() {
        assertFalse(
            isConnectedLenovoStylus(
                InputDevice.SOURCE_MOUSE,
                "Lenovo Mouse",
                isExternal = true,
            ),
        )
    }

    @Test
    fun `lenovo touchscreen is not treated as connected stylus`() {
        assertFalse(
            isConnectedLenovoStylus(
                InputDevice.SOURCE_TOUCHSCREEN,
                "Lenovo Touchscreen",
                isExternal = true,
            ),
        )
    }

    @Test
    fun `built-in NVT capacitive pen is not treated as connected stylus`() {
        assertFalse(
            isConnectedLenovoStylus(
                InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_TOUCHSCREEN or InputDevice.SOURCE_STYLUS,
                "NVTCapacitivePen",
                isExternal = false,
            ),
        )
    }

    @Test
    fun `keyboard pack touchpad is not treated as connected stylus`() {
        assertFalse(
            isConnectedLenovoStylus(
                InputDevice.SOURCE_MOUSE or InputDevice.SOURCE_TOUCHPAD,
                "Lenovo Keyboard Pack For Yoga Tab Touchpad",
                isExternal = true,
            ),
        )
    }

    @Test
    fun `ordinary external stylus is detected by full source mask`() {
        assertTrue(
            isConnectedLenovoStylus(
                InputDevice.SOURCE_STYLUS,
                "Lenovo Stylus",
                isExternal = true,
            ),
        )
        assertTrue(
            isConnectedLenovoStylus(
                InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN,
                "Lenovo Pen",
                isExternal = true,
            ),
        )
    }

    @Test
    fun `bluetooth external stylus is detected by full source mask`() {
        assertTrue(
            isConnectedLenovoStylus(
                InputDevice.SOURCE_BLUETOOTH_STYLUS,
                "Lenovo Stylus",
                isExternal = true,
            ),
        )
    }

    @Test
    fun `system pen status is authoritative when present`() {
        assertFalse(
            resolveLenovoStylusConnected(penStatus = 0) { true },
        )
        assertTrue(
            resolveLenovoStylusConnected(penStatus = 1) { false },
        )
        assertTrue(
            resolveLenovoStylusConnected(penStatus = 4) { false },
        )
    }

    @Test
    fun `known system pen status does not evaluate fallback`() {
        var fallbackEvaluations = 0
        val fallback = {
            fallbackEvaluations++
            true
        }

        assertFalse(resolveLenovoStylusConnected(penStatus = 0, fallback))
        assertTrue(resolveLenovoStylusConnected(penStatus = 1, fallback))
        assertTrue(resolveLenovoStylusConnected(penStatus = 4, fallback))
        assertTrue(fallbackEvaluations == 0)
    }

    @Test
    fun `missing system pen status falls back to readiness or external stylus`() {
        assertTrue(
            resolveLenovoStylusConnected(penStatus = -1) { true },
        )
        assertFalse(
            resolveLenovoStylusConnected(penStatus = -1) { false },
        )
    }

    @Test
    fun `unknown future system pen status falls back to external stylus`() {
        assertTrue(
            resolveLenovoStylusConnected(penStatus = 5) { true },
        )
        assertFalse(
            resolveLenovoStylusConnected(penStatus = 5) { false },
        )
    }
}
