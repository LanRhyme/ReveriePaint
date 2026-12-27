// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.ui.geometry.Offset
import kotlin.test.*

class SettingsPressureCurveTest {
    @Test
    fun eachPresetAndACustomCurveSurviveReloadAndOldSnapshotsRemainStable() {
        val source = PressureCurveSettings()
        val restored = PressureCurveSettings()
        assertNull(source.mapping)
        for (preset in 0..3) {
            source.select(preset)
            restored.restore(source.encode())
            assertEquals(preset, restored.preset)
            assertEquals(source.points, restored.points)
        }
        val custom = mutableListOf(Offset(0f, .2f), Offset(.35f, .75f), Offset(1f, .91f))
        source.edit(custom)
        val frozen = source.mapping
        restored.restore(source.encode())
        assertEquals(4, restored.preset)
        assertEquals(custom, restored.points)
        custom.clear()
        source.select(1)
        assertEquals(restored.points, frozen)
    }

    @Test
    fun damagedCoordinatesNeverReachTheStrokeFilter() {
        val curve = PressureCurveSettings()
        for (bad in listOf(null, "", "7", "0,1;0,0;1,1", "0,NaN;1,1", "1,1", "1,2;3,4", "0,0;0.5,0.9")) {
            curve.select(2)
            curve.restore(bad)
            assertNull(curve.mapping)
            assertEquals(0, curve.preset)
        }
    }
}
