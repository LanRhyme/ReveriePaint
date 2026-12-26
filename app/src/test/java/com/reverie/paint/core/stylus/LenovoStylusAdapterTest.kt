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
            ),
        )
    }

    @Test
    fun `lenovo touchscreen is not treated as connected stylus`() {
        assertFalse(
            isConnectedLenovoStylus(
                InputDevice.SOURCE_TOUCHSCREEN,
                "Lenovo Touchscreen",
            ),
        )
    }

    @Test
    fun `ordinary stylus is detected by full source mask`() {
        assertTrue(
            isConnectedLenovoStylus(
                InputDevice.SOURCE_STYLUS,
                "Lenovo Stylus",
            ),
        )
        assertTrue(
            isConnectedLenovoStylus(
                InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN,
                "Lenovo Pen",
            ),
        )
    }

    @Test
    fun `bluetooth stylus is detected by full source mask`() {
        assertTrue(
            isConnectedLenovoStylus(
                InputDevice.SOURCE_BLUETOOTH_STYLUS,
                "Lenovo Stylus",
            ),
        )
    }
}
